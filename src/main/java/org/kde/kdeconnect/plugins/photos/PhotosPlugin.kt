/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.photos

import android.Manifest
import android.database.ContentObserver
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.VisibleForTesting
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect.plugins.PluginFactory.LoadablePlugin
import org.kde.kdeconnect_tp.R
import java.security.MessageDigest
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Lets a computer look through the photos and videos. It gets the list, then small pictures of what it
 * shows, and a whole file only when somebody opens it.
 */
@LoadablePlugin
class PhotosPlugin : Plugin() {

    /** One thing after the other: the computer asks for what it shows right now, and no more. */
    private var worker: ExecutorService? = null

    /** Files may be large, and small pictures shouldn't wait for them. */
    private var files: ExecutorService? = null

    @VisibleForTesting
    internal var inBackground: ((() -> Unit) -> Unit)? = null

    private val library by lazy { PhotoLibrary(context) }
    private val handler = Handler(Looper.getMainLooper())

    /** Nobody is told of changes who never asked. */
    @Volatile
    private var wasAsked = false

    private val changes = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            if (!wasAsked) return
            // Many come at once, while a camera saves.
            handler.removeCallbacksAndMessages(null)
            handler.postDelayed({
                wasAsked = false
                device.sendPacket(NetworkPacket(PACKET_TYPE_PHOTOS).also { it["changed"] = true })
            }, SETTLING_MILLIS)
        }
    }

    override val displayName: String
        get() = context.getString(R.string.pref_plugin_photos)

    override val description: String
        get() = context.getString(R.string.pref_plugin_photos_desc)

    override val requiredPermissions: Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }

    /** Whoever may see all files may see these. */
    override fun checkRequiredPermissions(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager() || super.checkRequiredPermissions()

    override fun onCreate() {
        worker = Executors.newSingleThreadExecutor()
        files = Executors.newFixedThreadPool(2)
        context.contentResolver.registerContentObserver(MediaStore.Files.getContentUri("external"), true, changes)
    }

    override fun onDestroy() {
        wasAsked = false
        context.contentResolver.unregisterContentObserver(changes)
        handler.removeCallbacksAndMessages(null)
        worker?.shutdownNow()
        files?.shutdownNow()
        worker = null
        files = null
    }

    private fun run(threads: ExecutorService?, work: () -> Unit) {
        inBackground?.let { return it(work) }
        threads?.execute {
            try {
                work()
            } catch (e: Exception) {
                Log.w("PhotosPlugin", "Couldn't answer", e)
            }
        }
    }

    override fun onPacketReceived(np: NetworkPacket): Boolean {
        if (np.type != PACKET_TYPE_PHOTOS_REQUEST) return false
        val thumbnails = np.getStringList("thumbnails")
        val file = np.getStringOrNull("file")
        val preview = np.getStringOrNull("preview")
        when {
            thumbnails != null -> run(worker) { sendThumbnails(thumbnails.take(MOST_THUMBNAILS)) }
            preview != null -> run(files) { sendPreview(preview, np.getInt("side", 2048).coerceIn(256, 4096)) }
            file != null && np.has("from") -> run(files) { sendPiece(file, np.getLong("from"), np.getLong("length")) }
            file != null -> run(files) { sendFile(file) }
            else -> {
                wasAsked = true
                val known = np.getStringOrNull("list")
                val since = if (np.has("since")) np.getLong("since") else null
                run(worker) { sendList(known, since, np.getInt("have", 0)) }
            }
        }
        return true
    }

    private fun sendList(known: String?, since: Long?, have: Int) {
        val items = library.items()
        val data = PhotoLibrary.packed(items)
        val version = MessageDigest.getInstance("SHA-256").digest(data).take(12).joinToString("") { "%02x".format(it) }
        val np = NetworkPacket(PACKET_TYPE_PHOTOS)
        np["list"] = version
        np["count"] = items.size
        np["previews"] = true
        // The computer keeps the list. Most of the time nothing is new, or little is.
        if (version != known && data.isNotEmpty()) {
            val changes = since?.takeIf { known != null }?.let { library.changes(items, it, have) }
            if (changes != null && changes.size < data.size) np["changes"] = true
            np.payload = NetworkPacket.Payload(changes?.takeIf { it.size < data.size } ?: data)
        }
        device.sendPacket(np)
    }

    private fun sendThumbnails(ids: List<String>) {
        val data = library.thumbnails(ids)
        val np = NetworkPacket(PACKET_TYPE_PHOTOS)
        np["thumbnails"] = ids
        if (data.isNotEmpty()) np.payload = NetworkPacket.Payload(data)
        device.sendPacket(np)
    }

    private fun sendPreview(id: String, side: Int) {
        val np = NetworkPacket(PACKET_TYPE_PHOTOS)
        np["preview"] = id
        library.preview(id, side)?.let { np.payload = NetworkPacket.Payload(it) }
        device.sendPacket(np)
    }

    /** For a video that plays from here, or a photo that isn't to be saved. */
    private fun sendPiece(id: String, from: Long, length: Long) {
        val np = NetworkPacket(PACKET_TYPE_PHOTOS)
        np["file"] = id
        np["from"] = from
        np["length"] = length
        library.open(id)?.let {
            val count = minOf(length, it.size - from)
            if (from >= 0 && count > 0) np.payload = NetworkPacket.Payload(Piece(it.stream, from, count), count) else it.stream.close()
        }
        device.sendPacket(np)
    }

    private fun sendFile(id: String) {
        val np = NetworkPacket(PACKET_TYPE_PHOTOS)
        np["file"] = id
        library.open(id)?.let {
            np["name"] = it.name
            np.payload = NetworkPacket.Payload(it.stream, it.size)
        }
        device.sendPacket(np)
    }

    override val supportedPacketTypes: Array<String> = arrayOf(PACKET_TYPE_PHOTOS_REQUEST)

    override val outgoingPacketTypes: Array<String> = arrayOf(PACKET_TYPE_PHOTOS)

    companion object {
        private const val SETTLING_MILLIS = 1500L

        /** Each has some 15 kB, and all of them are in memory for a moment. */
        private const val MOST_THUMBNAILS = 60

        /**
         * { "list": the version that the computer has, if any, "since": when the last of them changed,
         * "have": how many }, { "thumbnails": [id] }, { "preview": id, "side" }, { "file": id }, or
         * { "file": id, "from", "length" } for a piece of it.
         */
        const val PACKET_TYPE_PHOTOS_REQUEST = "kdeconnect.domo.photos.request"

        /**
         * { "list": version, "count" } with a payload if that's a new one, { "thumbnails": [id] } with them,
         * { "preview": id } and { "file": id, "name" } with it, or without if it's gone, a piece with what was
         * asked for, or { "changed": true }, once after a list. A list with "changes" has only those.
         */
        const val PACKET_TYPE_PHOTOS = "kdeconnect.domo.photos"
    }
}
