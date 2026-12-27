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

    private fun item(id: String, changed: Long) = PhotoLibrary.Item(id, changed, changed, 1, 1, 1, 0, "a", "b")

    @Test
    fun changesNameThoseLeftOnlyIfSomeAreGone() {
        val library = PhotoLibrary(ApplicationProvider.getApplicationContext<Application>())
        val items = listOf(item("i9", 900), item("v4", 400), item("i3", 300))
        val added = DataInputStream(ByteArrayInputStream(library.changes(items, 400, 2)))
        assertEquals(-1, added.readInt())
        assertEquals("i9", added.readUTF())

        val removed = DataInputStream(ByteArrayInputStream(library.changes(items, 900, 5)))
        assertEquals(3, removed.readInt())
        assertEquals(listOf(18L, 9L, 6L), List(3) { removed.readLong() })
        assertEquals(-1, removed.read())
    }

    @Test
    fun aPieceEndsWhereItShould() {
        val file = ByteArray(100) { it.toByte() }
        assertEquals((10..29).toList(), Piece(ByteArrayInputStream(file), 10, 20).readBytes().map { it.toInt() })
        assertEquals((95..99).toList(), Piece(ByteArrayInputStream(file), 95, 20).readBytes().map { it.toInt() })
        assertEquals(0, Piece(ByteArrayInputStream(file), 200, 20).readBytes().size)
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

        for (np in listOf(ask { it["preview"] = "x1" }, ask { it["file"] = "x1"; it["from"] = 0L; it["length"] = 5L })) assertNull(np.payload)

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
