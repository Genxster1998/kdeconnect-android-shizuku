/*
 * SPDX-FileCopyrightText: 2018 Nicolas Fella <nicolas.fella@gmx.de>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.mprisreceiver

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.support.v4.media.session.MediaControllerCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import android.util.Pair
import androidx.core.net.toUri
import java.io.ByteArrayOutputStream

internal class MprisReceiverPlayer(
    context: Context,
    private val controller: MediaController,
    val name: String,
    private val onChanged: (MprisReceiverPlayer) -> Unit,
) {
    /**
     * Immutable snapshot of the current album art. Updated on the main thread but read from
     * other threads, so it is swapped as a whole to keep the url and bitmap consistent.
     */
    class AlbumArt(
        val hash: Long,
        val bitmap: Bitmap,
        val url: String,
        val album: String?,
        val artist: String?,
    ) {
        /**
         * Get the art as a JPG image serialized into a bytearray.
         */
        fun toJpeg(): ByteArray {
            val stream = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, stream)
            return stream.toByteArray()
        }
    }

    @Volatile
    var art: AlbumArt? = null
        private set

    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            onChanged(this@MprisReceiverPlayer)
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            updateArt(metadata)
            onChanged(this@MprisReceiverPlayer)
        }

        override fun onAudioInfoChanged(info: MediaController.PlaybackInfo) {
            // Note: not called by all media players
            onChanged(this@MprisReceiverPlayer)
        }
    }

    /**
     * Android's own controllers know nothing about shuffle and repeat. Players that are built
     * on the media library do, and tell a controller of that library.
     */
    private val modes: MediaControllerCompat? = try {
        MediaControllerCompat(context, MediaSessionCompat.Token.fromToken(controller.sessionToken))
    } catch (e: Exception) {
        Log.w("MprisReceiver", "No shuffle and repeat for $name", e)
        null
    }

    @Volatile
    private var shuffleMode = PlaybackStateCompat.SHUFFLE_MODE_INVALID

    @Volatile
    private var repeatMode = PlaybackStateCompat.REPEAT_MODE_INVALID

    private val modesCallback = object : MediaControllerCompat.Callback() {
        override fun onSessionReady() {
            shuffleMode = modes?.shuffleMode ?: return
            repeatMode = modes.repeatMode
            onChanged(this@MprisReceiverPlayer)
        }

        override fun onShuffleModeChanged(mode: Int) {
            shuffleMode = mode
            onChanged(this@MprisReceiverPlayer)
        }

        override fun onRepeatModeChanged(mode: Int) {
            repeatMode = mode
            onChanged(this@MprisReceiverPlayer)
        }
    }

    init {
        val artAndUri: Pair<Bitmap, String>? = getArtAndUri(metadata)
        if (artAndUri != null) {
            val hash = hashBitmap(artAndUri.first)
            art = AlbumArt(hash, artAndUri.first, makeArtUrl(hash, artAndUri.second), album, artist)
        }
        controller.registerCallback(callback, Handler(Looper.getMainLooper()))
        modes?.registerCallback(modesCallback, Handler(Looper.getMainLooper()))
    }

    fun release() {
        controller.unregisterCallback(callback)
        modes?.unregisterCallback(modesCallback)
    }

    private fun updateArt(metadata: MediaMetadata?) {
        if (metadata == null) {
            art = null
            return
        }
        // We could check hasRequestedAlbumArt to avoid hashing art for clients that don't support it
        //  But upon running the profiler, looks like hashBitmap is a minuscule (<1%) part so no
        //  need to optimize prematurely.
        val artAndUri: Pair<Bitmap, String>? = getArtAndUri(metadata)
        val newAlbum = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM)
        val newArtist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)
        val currentArt = art
        if (artAndUri == null) {
            // Check if the album+artist is still the same. some players don't send art every time
            if (newAlbum != currentArt?.album || newArtist != currentArt?.artist) {
                // there really is no new art
                art = null
            }
        } else {
            val newHash: Long = hashBitmap(artAndUri.first)
            // In case the hashes are equal, we do a full comparison to protect against collisions
            if (newHash != currentArt?.hash || !artAndUri.first.sameAs(currentArt.bitmap)) {
                art = AlbumArt(newHash, artAndUri.first, makeArtUrl(newHash, artAndUri.second), newAlbum, newArtist)
            }
        }
    }

    fun isPlaying(): Boolean {
        val state = controller.playbackState ?: return false
        return state.state == PlaybackState.STATE_PLAYING
    }

    fun canPlay(): Boolean {
        val state = controller.playbackState ?: return false
        if (state.state == PlaybackState.STATE_PLAYING) return true
        return (state.actions and (PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE)) != 0L
    }

    fun canPause(): Boolean {
        val state = controller.playbackState ?: return false
        if (state.state == PlaybackState.STATE_PAUSED) return true
        return (state.actions and (PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE)) != 0L
    }

    fun canGoPrevious(): Boolean {
        val state = controller.playbackState ?: return false
        return (state.actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0L
    }

    fun canGoNext(): Boolean {
        val state = controller.playbackState ?: return false
        return (state.actions and PlaybackState.ACTION_SKIP_TO_NEXT) != 0L
    }

    fun canSeek(): Boolean {
        val state = controller.playbackState ?: return false
        return (state.actions and PlaybackState.ACTION_SEEK_TO) != 0L
    }

    private fun allows(action: Long): Boolean = ((controller.playbackState?.actions ?: 0L) and action) != 0L

    /** Null when the player can't shuffle. */
    var shuffle: Boolean?
        get() = if (allows(PlaybackStateCompat.ACTION_SET_SHUFFLE_MODE)) shuffles(shuffleMode) else null
        set(value) {
            val mode = if (value == true) PlaybackStateCompat.SHUFFLE_MODE_ALL else PlaybackStateCompat.SHUFFLE_MODE_NONE
            if (shuffle != null) modes?.transportControls?.setShuffleMode(mode)
        }

    /** "None", "Track" or "Playlist", as MPRIS calls them. Null when the player can't repeat. */
    var loopStatus: String?
        get() = if (allows(PlaybackStateCompat.ACTION_SET_REPEAT_MODE)) loopStatus(repeatMode) else null
        set(value) {
            val mode = value?.let(::repeatMode) ?: return
            if (loopStatus != null) modes?.transportControls?.setRepeatMode(mode)
        }

    fun playPause() {
        if (this.isPlaying()) {
            controller.transportControls.pause()
        } else {
            controller.transportControls.play()
        }
    }

    val album: String
        get() {
            val metadata = controller.metadata ?: return ""
            return metadata.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""
        }

    val artist: String
        get() {
            val metadata = controller.metadata ?: return ""
            return listOf(
                metadata.getString(MediaMetadata.METADATA_KEY_ARTIST),
                metadata.getString(MediaMetadata.METADATA_KEY_AUTHOR),
                metadata.getString(MediaMetadata.METADATA_KEY_WRITER)
            ).firstOrNull { !it.isNullOrEmpty() } ?: ""
        }

    val title: String
        get() {
            val metadata = controller.metadata ?: return ""
            return listOf(
                metadata.getString(MediaMetadata.METADATA_KEY_TITLE),
                metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ).firstOrNull { !it.isNullOrEmpty() } ?: ""
        }

    fun previous() {
        controller.transportControls.skipToPrevious()
    }

    fun next() {
        controller.transportControls.skipToNext()
    }

    fun play() {
        controller.transportControls.play()
    }

    fun pause() {
        controller.transportControls.pause()
    }

    fun stop() {
        controller.transportControls.stop()
    }

    var volume: Int
        get() {
            val info = controller.playbackInfo
            if (info.maxVolume == 0) return 0
            return 100 * info.currentVolume / info.maxVolume
        }
        set(volume) {
            val info = controller.playbackInfo
            // Use rounding for the volume, since most devices don't have a very large range
            val unroundedVolume = info.maxVolume * volume / 100.0 + 0.5
            controller.setVolumeTo(unroundedVolume.toInt(), 0)
        }

    var position: Long
        get() {
            val state = controller.playbackState ?: return 0
            return state.position
        }
        set(position) {
            controller.transportControls.seekTo(position)
        }

    val length: Long
        get() {
            val metadata = controller.metadata ?: return 0
            return metadata.getLong(MediaMetadata.METADATA_KEY_DURATION)
        }

    val metadata: MediaMetadata?
        get() = controller.metadata

    companion object {
        fun shuffles(mode: Int): Boolean? = when (mode) {
            PlaybackStateCompat.SHUFFLE_MODE_NONE -> false
            PlaybackStateCompat.SHUFFLE_MODE_ALL, PlaybackStateCompat.SHUFFLE_MODE_GROUP -> true
            else -> null
        }

        fun loopStatus(mode: Int): String? = when (mode) {
            PlaybackStateCompat.REPEAT_MODE_NONE -> "None"
            PlaybackStateCompat.REPEAT_MODE_ONE -> "Track"
            PlaybackStateCompat.REPEAT_MODE_ALL, PlaybackStateCompat.REPEAT_MODE_GROUP -> "Playlist"
            else -> null
        }

        fun repeatMode(loopStatus: String): Int? = when (loopStatus) {
            "None" -> PlaybackStateCompat.REPEAT_MODE_NONE
            "Track" -> PlaybackStateCompat.REPEAT_MODE_ONE
            "Playlist" -> PlaybackStateCompat.REPEAT_MODE_ALL
            else -> null
        }

        private val PREFERRED_BITMAP_ORDER = arrayOf(MediaMetadata.METADATA_KEY_DISPLAY_ICON, MediaMetadata.METADATA_KEY_ART, MediaMetadata.METADATA_KEY_ALBUM_ART)

        private val PREFERRED_URI_ORDER = arrayOf(
            MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI,
            MediaMetadata.METADATA_KEY_ART_URI,
            MediaMetadata.METADATA_KEY_ALBUM_ART_URI,  // Fall back to album name if none of the above is set
            MediaMetadata.METADATA_KEY_ALBUM,  // YouTube doesn't normally provide album info
            MediaMetadata.METADATA_KEY_TITLE,  // Last option, use artist
            MediaMetadata.METADATA_KEY_ALBUM_ARTIST,
            MediaMetadata.METADATA_KEY_ARTIST,
        )

        private fun encodeAsUri(kind: String?, data: String?): String {
            // there's probably a better way to do this, but meh
            // TODO: do we want to include the player name?
            return Uri.Builder()
                .scheme("kdeconnect")
                .path("/artUri")
                .appendQueryParameter(kind, data)
                .build().toString()
        }

        /**
         * Extract the art bitmap and corresponding uri from the media metadata.
         *
         * @return Pair of art,artUrl. May be null if either was not found.
         */
        private fun getArtAndUri(metadata: MediaMetadata?): Pair<Bitmap, String>? {
            if (metadata == null) return null
            var art: Bitmap? = null
            for (s in PREFERRED_BITMAP_ORDER) {
                val next = metadata.getBitmap(s)
                if (next != null) {
                    art = next
                    break
                }
            }
            var uri: String? = null
            for (s in PREFERRED_URI_ORDER) {
                val next = metadata.getString(s)
                if (!next.isNullOrEmpty()) {
                    val kind = when (s) {
                        MediaMetadata.METADATA_KEY_ALBUM -> "album"
                        MediaMetadata.METADATA_KEY_TITLE -> "title"
                        MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST -> "artist"
                        else -> "orig"
                    }
                    uri = encodeAsUri(kind, next)
                    break
                }
            }

            if (art == null || uri == null) return null
            return Pair(art, uri)
        }

        private fun hashBitmap(bitmap: Bitmap): Long {
            val buffer = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(buffer, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            return buffer.contentHashCode().toLong()
        }

        private fun makeArtUrl(artHash: Long, artUrl: String): String {
            // we include the hash in the URL to handle the case when the player changes the bitmap
            // without changing the url- the PC side won't know the art was modified if we don't do this
            // also useful when the input url contains only the artist name (eg: YouTube)
            return artUrl.toUri()
                .buildUpon()
                .appendQueryParameter("kdeArtHash", artHash.toString())
                .build()
                .toString()
        }
    }
}
