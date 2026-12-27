/*
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.photos

import android.app.Application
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
import java.io.ByteArrayInputStream
import java.io.DataInputStream

@RunWith(AndroidJUnit4::class)
class PhotosPluginTest {

    private val sent = mutableListOf<NetworkPacket>()
    private lateinit var plugin: PhotosPlugin

    @Before
    fun setup() {
        val device = mockk<Device> { every { sendPacket(any()) } answers { sent += firstArg<NetworkPacket>() } }
        plugin = PhotosPlugin()
        plugin.setContext(ApplicationProvider.getApplicationContext<Application>(), device)
        plugin.inBackground = { it() }
    }

    private fun ask(fill: (NetworkPacket) -> Unit = {}): NetworkPacket {
        assertTrue(plugin.onPacketReceived(NetworkPacket(PhotosPlugin.PACKET_TYPE_PHOTOS_REQUEST).also(fill)))
        return sent.last()
    }

    @Test
    fun aListHasEveryField() {
        val item = PhotoLibrary.Item("v7", 5_000, 6_000, 1920, 1080, 123_456, 2_500, "Späti.mp4", "Camera")
        val data = DataInputStream(ByteArrayInputStream(PhotoLibrary.packed(listOf(item))))
        assertEquals("v7", data.readUTF())
        assertEquals(5_000, data.readLong())
        assertEquals(6_000, data.readLong())
        assertEquals(listOf(1920, 1080), listOf(data.readInt(), data.readInt()))
        assertEquals(123_456, data.readLong())
        assertEquals(2_500, data.readInt())
        assertEquals("Späti.mp4", data.readUTF())
        assertEquals("Camera", data.readUTF())
        assertEquals(-1, data.read())
    }

    @Test
    fun onlyIdsLeadAnywhere() {
        assertEquals("content://media/external/images/media/12", PhotoLibrary.uri("i12").toString())
        assertEquals("content://media/external/video/media/12", PhotoLibrary.uri("v12").toString())
        for (id in listOf("i", "x12", "i-1", "i../12", "12")) assertNull(id, PhotoLibrary.uri(id))
    }

    @Test
    fun answersWithoutAnyPhotos() {
        val list = ask()
        assertEquals(0, list.getInt("count"))
        assertNull(list.payload)
        assertTrue(list.has("list"))

        val file = ask { it["file"] = "x1" }
        assertEquals("x1", file.getString("file"))
        assertFalse(file.has("name"))
        assertNull(file.payload)

        // Nothing for those that are gone, so nobody waits for them.
        val small = ask { it["thumbnails"] = listOf("x1", "x2") }
        val data = DataInputStream(small.payload!!.inputStream!!)
        assertEquals("x1", data.readUTF())
        assertEquals(0, data.readInt())
        assertEquals("x2", data.readUTF())
        assertEquals(0, data.readInt())
        assertEquals(-1, data.read())
    }
}
