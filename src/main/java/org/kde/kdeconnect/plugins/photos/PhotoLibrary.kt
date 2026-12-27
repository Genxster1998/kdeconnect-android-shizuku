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
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.MediaStore.Files.FileColumns
import android.util.Log
import android.util.Size
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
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
        items.sortByDescending { it.taken }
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
        // Before Android 10, it lies as the camera held it.
        val turn = resolver.query(uri(id)!!, arrayOf(MediaStore.Images.ImageColumns.ORIENTATION), null, null, null)?.use { if (it.moveToFirst()) it.getInt(0) else 0 } ?: 0
        if (turn == 0) return picture
        return Bitmap.createBitmap(picture, 0, 0, picture.width, picture.height, Matrix().apply { postRotate(turn.toFloat()) }, true)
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
