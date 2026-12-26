/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.control

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.kde.kdeconnect.Device
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.WithTexts
import org.kde.kdeconnect.helpers.NotificationHelper
import org.robolectric.Shadows.shadowOf
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class ControlPluginTest {

    private val sent = mutableListOf<NetworkPacket>()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private var shizuku = ControlHelper.State.READY
    private lateinit var plugin: ControlPlugin

    @Before
    fun setup() {
        val context = WithTexts(app)
        NotificationHelper.initializeChannels(context)
        val device = mockk<Device> {
            every { sendPacket(any()) } answers { sent += firstArg<NetworkPacket>() }
            every { deviceId } returns "computer"
            every { name } returns "MacBook"
            justRun { launchBackgroundReloadPluginsFromSettings() }
        }
        plugin = ControlPlugin()
        plugin.setContext(context, device)
        plugin.inBackground = { it() }
        plugin.shizukuState = { shizuku }
        plugin.secure = { it }
        plugin.open = { throw IOException("nothing here") }
        plugin.onCreate()
    }

    @After
    fun tearDown() = plugin.onDestroy()

    private fun ask(isQuestion: Boolean = false): NetworkPacket {
        val np = NetworkPacket(ControlPlugin.PACKET_TYPE_CONTROL_REQUEST)
        if (isQuestion) np["ask"] = true
        plugin.onPacketReceived(np)
        return sent.last()
    }

    private val shown get() = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications

    private fun press(button: Int) {
        // Nothing receives broadcasts here, as unit tests don't come with the app's manifest either.
        val intent = shadowOf(shown.single().actions[button].actionIntent).savedIntent
        assertEquals(ControlReceiver::class.java.name, intent.component?.className)
        ControlReceiver().onReceive(app, intent)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun givesNothingUnlessAllowed() {
        val state = ask()
        assertFalse(state.getBoolean("isAllowed"))
        assertFalse(state.has("port"))
        assertEquals("ready", state.getString("shizuku"))
        assertTrue(shown.isEmpty())
    }

    @Test
    fun asksWhoeverHasThePhone() {
        assertFalse(ask(true).getBoolean("isAllowed"))
        press(0)
        assertTrue(sent.last().getBoolean("isAllowed"))
        assertTrue(sent.last().getInt("port") > 0)
        assertTrue(shown.isEmpty())

        // Its other half is needed all the time.
        shizuku = ControlHelper.State.STOPPED
        assertFalse(ask().has("port"))
        assertEquals("stopped", sent.last().getString("shizuku"))
    }

    @Test
    fun asksOnlyOnce() {
        ask(true)
        press(1)
        assertTrue(sent.last().getBoolean("isRefused"))
        assertFalse(sent.last().getBoolean("canAsk"))
        ask(true)
        assertTrue(shown.isEmpty())
        assertFalse(sent.last().has("port"))
    }

    @Test
    fun forgetsWithThePairing() {
        ask(true)
        press(0)
        plugin.onDeviceUnpaired(app, "computer")
        assertTrue(app.getSharedPreferences("computer_ControlPlugin_preferences", Context.MODE_PRIVATE).all.isEmpty())
        assertFalse(ask().has("port"))
    }
}
