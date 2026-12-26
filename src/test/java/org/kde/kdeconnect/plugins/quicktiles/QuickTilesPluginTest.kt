/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.quicktiles

import android.app.Application
import android.os.Looper
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.kde.kdeconnect.Device
import org.kde.kdeconnect.NetworkPacket
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class QuickTilesPluginTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val sent = mutableListOf<NetworkPacket>()
    private val commands = mutableListOf<String>()
    private var isAllowed = true
    private var works = true

    private val plugin = QuickTilesPlugin().apply {
        val device = mockk<Device> { every { sendPacket(any()) } answers { sent += firstArg<NetworkPacket>() } }
        setContext(app, device)
        inBackground = { it() }
        runner = { if (isAllowed) ::run else null }
    }

    private fun run(command: String): Int {
        commands += command
        if (!works) return 1
        rotate(command.endsWith("1"))
        return 0
    }

    private fun rotate(isOn: Boolean) {
        Settings.System.putInt(app.contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (isOn) 1 else 0)
    }

    private fun ask(tile: String? = null, isOn: Boolean = true): NetworkPacket {
        val np = NetworkPacket(QuickTilesPlugin.PACKET_TYPE_TILES_REQUEST)
        if (tile != null) {
            np["tile"] = tile
            np["isOn"] = isOn
        }
        assertTrue(plugin.onPacketReceived(np))
        shadowOf(Looper.getMainLooper()).idle()
        return sent.last()
    }

    private val NetworkPacket.rotates get() = getJsonObject("states")!!["rotate"].toString().toBoolean()

    private fun settle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))

    @Test
    fun tellsChangesOnceAsked() {
        rotate(true)
        settle()
        assertEquals(0, sent.size)
        assertTrue(ask().rotates)

        rotate(false)
        settle()
        assertEquals(2, sent.size)
        assertFalse(sent.last().rotates)

        plugin.onDestroy()
        rotate(true)
        settle()
        assertEquals(2, sent.size)
    }

    @Test
    fun switchesOnlyWhatIsAllowed() {
        rotate(false)
        assertTrue(ask("rotate").rotates)
        assertFalse("failed" in sent.last())
        assertEquals(listOf("settings put system accelerometer_rotation 1"), commands)

        isAllowed = false
        assertEquals("rotate", ask("rotate", isOn = false).getString("failed"))
        assertTrue(sent.last().rotates)
        assertEquals(1, commands.size)
    }

    @Test
    fun tellsWhatFailed() {
        rotate(false)
        works = false
        assertEquals("rotate", ask("rotate").getString("failed"))
        commands.clear()
        assertEquals("reboot; id", ask("reboot; id").getString("failed"))
        assertEquals(emptyList<String>(), commands)
    }

    @Test
    fun takesTheQuickWayFirst() {
        assertEquals(listOf("cmd wifi set-wifi-enabled enabled", "svc wifi enable"), PhoneTiles.commands("wifi", true, 34))
        assertEquals(listOf("cmd wifi set-wifi-enabled disabled", "svc wifi disable"), PhoneTiles.commands("wifi", false, 34))
        assertEquals(listOf("settings put secure location_mode 0"), PhoneTiles.commands("location", false, 30))
        assertEquals(listOf("cmd location set-location-enabled false"), PhoneTiles.commands("location", false, 34))
    }
}
