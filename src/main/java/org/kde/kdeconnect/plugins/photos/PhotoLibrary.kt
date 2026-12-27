/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.photos

import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.MediaStore.Files.FileColumns
import android.util.Log
import android.util.Size
import androidx.annotation.RequiresApi
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.util.concurrent.Executors

/** The photos and videos that Android knows of. Nothing here reads a whole one, except [open]. */
internal class PhotoLibrary(private val context: Context) {

    /** An id has the kind in front, "i" or "v", as Android keeps them apart. */
    class Item(
        val id: String,
        val taken: Long,
        val changed: Long,
        val width: Int,
        val height: Int,
        val size: Long,
        val duration: Int,
        val name: String,
        val album: String,
    )

    class Original(val stream: InputStream, val size: Long, val name: String)

    /** The newest first. */
    fun items(): List<Item> {
        val kinds = "${FileColumns.MEDIA_TYPE} IN (${FileColumns.MEDIA_TYPE_IMAGE}, ${FileColumns.MEDIA_TYPE_VIDEO})"
        val items = ArrayList<Item>()
        context.contentResolver.query(MediaStore.Files.getContentUri("external"), COLUMNS, kinds, null, null)?.use { rows ->
            val places = COLUMNS.map(rows::getColumnIndexOrThrow)
            while (rows.moveToNext()) items += item(rows, places)
        }
        items.sortWith(ORDER)
        return items
    }

    private fun item(rows: Cursor, places: List<Int>): Item {
        fun number(column: Int) = if (rows.isNull(places[column])) 0 else rows.getLong(places[column])
        fun text(column: Int) = rows.getString(places[column]).orEmpty()
        val kind = if (number(1) == FileColumns.MEDIA_TYPE_VIDEO.toLong()) "v" else "i"
        val changed = number(3) * 1000
        return Item(
            id = kind + number(0),
            taken = number(2).takeIf { it > 0 } ?: changed,
            changed = changed,
            width = number(4).toInt(),
            height = number(5).toInt(),
            size = number(6),
            duration = number(7).toInt(),
            name = text(8),
            album = text(9),
        )
    }

    /**
     * Thumbnails for [ids], each as its id, its length in four bytes, and a JPEG. The length is 0 where
     * there is none. Android keeps small pictures of its own, so this is quick for all but new ones.
     */
    fun thumbnails(ids: List<String>): ByteArray {
        val pictures = ids.onSomeThreads { it to thumbnail(it) }
        val data = ByteArrayOutputStream()
        val answer = DataOutputStream(data)
        for ((id, picture) in pictures) {
            answer.text(id)
            answer.writeInt(picture.size)
            answer.write(picture)
        }
        return data.toByteArray()
    }

    private fun thumbnail(id: String): ByteArray = try {
        val picture = uri(id)?.let { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) context.contentResolver.loadThumbnail(it, Size(SIDE, SIDE), null) else old(id) }
        val file = ByteArrayOutputStream()
        picture?.compress(Bitmap.CompressFormat.JPEG, 80, file)
        picture?.recycle()
        file.toByteArray()
    } catch (e: Exception) {
        // It may be gone, or broken. The others are fine.
        Log.i("PhotoLibrary", "No thumbnail: ${e.javaClass.simpleName}")
        ByteArray(0)
    }

    @Suppress("DEPRECATION")
    private fun old(id: String): Bitmap? {
        val number = id.drop(1).toLong()
        val resolver = context.contentResolver
        if (id.startsWith("v")) return MediaStore.Video.Thumbnails.getThumbnail(resolver, number, MediaStore.Video.Thumbnails.MINI_KIND, null)
        val picture = MediaStore.Images.Thumbnails.getThumbnail(resolver, number, MediaStore.Images.Thumbnails.MINI_KIND, null) ?: return null
        return turned(picture, uri(id)!!)
    }

    /** Before Android 10, a photo lies as the camera held it. */
    @Suppress("DEPRECATION")
    private fun turned(picture: Bitmap, uri: Uri): Bitmap {
        val turn = context.contentResolver.query(uri, arrayOf(MediaStore.Images.ImageColumns.ORIENTATION), null, null, null)?.use { if (it.moveToFirst()) it.getInt(0) else 0 } ?: 0
        if (turn == 0) return picture
        return Bitmap.createBitmap(picture, 0, 0, picture.width, picture.height, Matrix().apply { postRotate(turn.toFloat()) }, true)
    }

    /**
     * A photo no larger than [side], the right way up, as a JPEG. The decoder makes it small while it
     * reads, so this takes far less memory than the photo would. Null if there's none.
     */
    fun preview(id: String, side: Int): ByteArray? = try {
        val picture = uri(id)?.takeIf { id.startsWith("i") }?.let { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) decoded(it, side) else sampled(it, side) }
        picture?.let {
            val file = ByteArrayOutputStream()
            it.compress(Bitmap.CompressFormat.JPEG, 82, file)
            it.recycle()
            file.toByteArray()
        }
    } catch (e: Exception) {
        Log.i("PhotoLibrary", "No preview: ${e.javaClass.simpleName}")
        null
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun decoded(uri: Uri, side: Int): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = maxOf(info.size.width, info.size.height)
            if (longest > side) {
                decoder.setTargetSize(maxOf(1, info.size.width * side / longest), maxOf(1, info.size.height * side / longest))
            }
        }

    private fun sampled(uri: Uri, side: Int): Bitmap? {
        val resolver = context.contentResolver
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, size) }
        val options = BitmapFactory.Options().apply { inSampleSize = maxOf(1, Integer.highestOneBit(maxOf(size.outWidth, size.outHeight) / side)) }
        val picture = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        return turned(picture, uri)
    }

    /**
     * What's new for a computer whose [count] photos were changed at [since] or before: which of them
     * are left, if some aren't, and then the new ones as in [packed].
     */
    fun changes(items: List<Item>, since: Long, count: Int): ByteArray {
        val (new, old) = items.partition { it.changed > since }
        val data = ByteArrayOutputStream()
        val answer = DataOutputStream(data)
        if (old.size == count) {
            answer.writeInt(-1)
        } else {
            answer.writeInt(old.size)
            for (item in old) answer.writeLong(item.id.drop(1).toLong() * 2 + if (item.id.startsWith("v")) 1 else 0)
        }
        answer.write(packed(new))
        return data.toByteArray()
    }

    /** Null if it's gone. */
    fun open(id: String): Original? = try {
        val uri = uri(id)
        val file = uri?.let { context.contentResolver.openAssetFileDescriptor(it, "r") }
        if (file == null || file.length < 0) {
            file?.close()
            null
        } else {
            val name = context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
            Original(file.createInputStream(), file.length, name ?: id)
        }
    } catch (e: Exception) {
        Log.i("PhotoLibrary", "Couldn't open one: ${e.javaClass.simpleName}")
        null
    }

    companion object {
        /** The newest first. The computer sorts the same way, and checks that it has the same list. */
        internal val ORDER = compareByDescending<Item> { it.taken }.thenBy { it.id }

        /** Enough for a cell on a sharp screen. */
        private const val SIDE = 320

        @Suppress("InlinedApi")
        private val COLUMNS = arrayOf(
            FileColumns._ID, FileColumns.MEDIA_TYPE, "datetaken", FileColumns.DATE_MODIFIED, "width", "height",
            FileColumns.SIZE, "duration", FileColumns.DISPLAY_NAME, "bucket_display_name",
        )

        /** Null for anything but an id from [items]. */
        internal fun uri(id: String): Uri? {
            val number = id.drop(1).toLongOrNull()?.takeIf { it >= 0 } ?: return null
            return when (id.first()) {
                'i' -> ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, number)
                'v' -> ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, number)
                else -> null
            }
        }

        /** The whole list, field by field. It's some 80 bytes for each. */
        internal fun packed(items: List<Item>): ByteArray {
            val data = ByteArrayOutputStream(items.size * 80)
            val answer = DataOutputStream(data)
            for (item in items) with(answer) {
                text(item.id)
                writeLong(item.taken)
                writeLong(item.changed)
                writeInt(item.width)
                writeInt(item.height)
                writeLong(item.size)
                writeInt(item.duration)
                text(item.name.take(255))
                text(item.album.take(255))
            }
            return data.toByteArray()
        }
    }
}

/** [length] bytes of a file, from [start]. */
internal class Piece(file: InputStream, start: Long, private var length: Long) : FilterInputStream(file) {
    init {
        var left = start
        while (left > 0) {
            val skipped = file.skip(left)
            if (skipped <= 0) break
            left -= skipped
        }
    }

    override fun read(): Int = if (length <= 0) -1 else super.read().also { if (it >= 0) length-- }

    override fun read(buffer: ByteArray, offset: Int, count: Int): Int {
        if (length <= 0) return -1
        return super.read(buffer, offset, minOf(count.toLong(), length).toInt()).also { if (it > 0) length -= it }
    }
}

/** After its length in two bytes. Java's own way of writing one is no proper UTF-8. */
private fun DataOutputStream.text(text: String) {
    val bytes = text.toByteArray()
    writeShort(bytes.size)
    write(bytes)
}

/** On a few threads, as one waits for storage most of the time. The order stays. */
private fun <T, R> List<T>.onSomeThreads(work: (T) -> R): List<R> {
    if (size < 2) return map(work)
    val threads = Executors.newFixedThreadPool(minOf(4, size))
    return try {
        map { threads.submit<R> { work(it) } }.map { it.get() }
    } finally {
        threads.shutdown()
    }
}
