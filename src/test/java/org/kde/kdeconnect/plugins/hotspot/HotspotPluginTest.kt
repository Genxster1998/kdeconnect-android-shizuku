/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.hotspot

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.kde.kdeconnect.Device
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect.plugins.control.ControlPlugin
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class HotspotPluginTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val sent = mutableListOf<NetworkPacket>()
    private val connected = mutableSetOf<String>()
    private val listened = mutableListOf<Set<UUID>>()
    private val switched = mutableListOf<Boolean>()
    private val told = mutableListOf<String>()
    private val one = UUID.randomUUID()
    private val two = UUID.randomUUID()

    private val hotspot = object : Hotspot {
        override fun set(isOn: Boolean) = switched.add(isOn)
        override fun access() = arrayOf("A phone", "secret words")
    }

    private val calls = HotspotCalls(app).apply {
        isConnected = { it in connected }
        listen = { listened.add(it) }
    }

    @Before
    fun prepare() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE, true)
    }

    private fun allow(deviceId: String) = ControlPlugin.answer(
        app.getSharedPreferences("${deviceId}_${Plugin.getPluginKey(ControlPlugin::class.java)}_preferences", Context.MODE_PRIVATE), ControlPlugin.ACTION_ALLOW
    )

    private fun hear(call: UUID) = HotspotReceiver.hear(app, call, calls, hotspot, { true }, { computer, isOn -> told += "$computer $isOn" }, { "Mac" })

    @Test
    fun listensOnlyWhileTheComputerIsAway() {
        connected += "mac"
        calls.set("mac", setOf("$one", "$two", "nonsense"))
        assertTrue(listened.isEmpty())
        connected.clear()
        calls.update()
        calls.update()
        assertEquals(listOf(setOf(one, two)), listened)
        connected += "mac"
        calls.update()
        assertEquals(emptySet<UUID>(), listened.last())
    }

    @Test
    fun aCallCountsOnce() {
        allow("mac")
        calls.set("mac", setOf("$one", "$two"))
        hear(one)
        hear(one)
        hear(UUID.randomUUID())
        assertEquals(listOf(true), switched)
        assertEquals(listOf("Mac true"), told)
        assertEquals(setOf(two), listened.last())
        assertNull(calls.take(one))
    }

    @Test
    fun nobodyElseMay() {
        calls.set("mac", setOf("$one"))
        hear(one)
        assertTrue(switched.isEmpty())
    }

    private fun ask(isAllowed: Boolean, vararg body: Pair<String, Any>): NetworkPacket {
        val plugin = HotspotPlugin()
        val device = mockk<Device> {
            every { deviceId } returns "mac"
            every { sendPacket(any()) } answers { sent += firstArg<NetworkPacket>() }
        }
        plugin.setContext(app, device)
        plugin.inBackground = { it() }
        plugin.hotspot = { if (isAllowed) hotspot else null }
        val np = NetworkPacket(HotspotPlugin.PACKET_TYPE_HOTSPOT_REQUEST)
        body.forEach { (key, value) -> if (value is Boolean) np[key] = value else @Suppress("UNCHECKED_CAST") np.set(key, value as Set<String>) }
        assertTrue(plugin.onPacketReceived(np))
        return sent.last()
    }

    @Test
    fun tellsThePasswordOnlyIfAllowed() {
        val answer = ask(isAllowed = true, "isOn" to true)
        assertEquals("secret words", answer.getString("password"))
        assertTrue(answer.getBoolean("isDone"))
        assertEquals(listOf(true), switched)

        val refused = ask(isAllowed = false, "isOn" to true)
        assertFalse(refused.has("password") || refused.has("name") || refused.getBoolean("isDone") || refused.getBoolean("isPossible"))
        assertEquals(1, switched.size)
    }
}
