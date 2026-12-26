package org.kde.kdeconnect.plugins.mprisreceiver

import android.app.Application
import android.media.session.MediaController
import android.os.Looper
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class MprisReceiverPlayerTest {
    @Test
    fun namesAsInMpris() {
        for (status in listOf("None", "Track", "Playlist")) {
            assertEquals(status, MprisReceiverPlayer.loopStatus(MprisReceiverPlayer.repeatMode(status)!!))
        }
        assertNull(MprisReceiverPlayer.repeatMode("Sideways"))
        assertNull(MprisReceiverPlayer.loopStatus(PlaybackStateCompat.REPEAT_MODE_INVALID))
        assertEquals(false, MprisReceiverPlayer.shuffles(PlaybackStateCompat.SHUFFLE_MODE_NONE))
        assertEquals(true, MprisReceiverPlayer.shuffles(PlaybackStateCompat.SHUFFLE_MODE_ALL))
        assertNull(MprisReceiverPlayer.shuffles(PlaybackStateCompat.SHUFFLE_MODE_INVALID))
    }

    @Test
    fun aPlayerWithoutThem() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val session = MediaSessionCompat(context, "test")
        val controller = MediaController(context, session.sessionToken.token as android.media.session.MediaSession.Token)
        val player = MprisReceiverPlayer(context, controller, "Test") {}
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(player.shuffle)
        assertNull(player.loopStatus)
        player.shuffle = true
        player.loopStatus = "Track"
        player.release()
        session.release()
    }
}
