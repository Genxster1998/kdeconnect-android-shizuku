/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.applist

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.kde.kdeconnect.Device
import org.kde.kdeconnect.NetworkPacket
import org.robolectric.Shadows.shadowOf
import java.io.DataInputStream
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class AppListPluginTest {

    private val sent = mutableListOf<NetworkPacket>()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var plugin: AppListPlugin

    @Before
    fun setup() {
        install("org.example.notes", "org.example.notes.Main")
        val device = mockk<Device> { every { sendPacket(any()) } answers { sent += firstArg<NetworkPacket>() } }
        plugin = AppListPlugin()
        plugin.setContext(app, device)
        plugin.inBackground = { it() }
        plugin.onCreate()
    }

    private fun install(packageName: String, activity: String) {
        val component = ComponentName(packageName, activity)
        val packages = shadowOf(app.packageManager)
        packages.addActivityIfNotPresent(component)
        packages.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
    }

    private fun components(np: NetworkPacket) = np.getJsonArray("apps")!!.map { it.jsonObject.getValue("component").jsonPrimitive.content }

    private fun announce(packageName: String) {
        app.sendBroadcast(Intent(Intent.ACTION_PACKAGE_ADDED, Uri.parse("package:$packageName")))
        shadowOf(Looper.getMainLooper()).idleFor(5, TimeUnit.SECONDS)
    }

    @Test
    fun listsWhatTheHomeScreenHas() {
        assertTrue(plugin.onPacketReceived(NetworkPacket(AppListPlugin.PACKET_TYPE_APPS_REQUEST)))
        assertEquals(1, sent.size)
        assertTrue("org.example.notes/org.example.notes.Main" in components(sent[0]))
        assertNull(sent[0].payload)
    }

    @Test
    fun sendsIconsOfThoseAskedFor() {
        install("org.example.other", "org.example.other.Main")
        val request = NetworkPacket(AppListPlugin.PACKET_TYPE_APPS_REQUEST)
        request["icons"] = listOf("org.example.notes/org.example.notes.Main", "org.example.gone/.Main")
        plugin.onPacketReceived(request)
        val data = DataInputStream(sent.single().payload!!.inputStream!!)
        fun next() = ByteArray(data.readInt()).also(data::readFully)
        assertEquals("org.example.notes/org.example.notes.Main", String(next()))
        next()
        next()
        assertEquals(-1, data.read())
    }

    @Test
    fun tellsOfChangesToWhoeverAsked() {
        announce("org.example.notes")
        assertEquals(0, sent.size)

        plugin.onPacketReceived(NetworkPacket(AppListPlugin.PACKET_TYPE_APPS_REQUEST))
        install("org.example.fresh", "org.example.fresh.Main")
        announce("org.example.fresh")
        assertEquals(2, sent.size)
        assertTrue("org.example.fresh/org.example.fresh.Main" in components(sent[1]))

        plugin.onDestroy()
        announce("org.example.fresh")
        assertEquals(2, sent.size)
    }
}
