/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.bluetoothdoor

import android.app.Application
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import androidx.core.content.getSystemService
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.kde.kdeconnect.plugins.control.ControlServer
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class BluetoothDoorTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val home = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    private val key = ByteArray(32) { it.toByte() }
    private val code = BluetoothCode(key)

    /** What the Mac does. */
    private fun proof(key: ByteArray, nonce: ByteArray): ByteArray = byteArrayOf(1) + Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, algorithm))
        doFinal("Domo Bluetooth door 1\n".toByteArray() + nonce)
    }

    @Test
    fun bothSidesWorkOutTheSame() {
        assertEquals(UUID.fromString("58b56890-3681-abed-409b-6d3db2fcb415"), code.beacon(482_591))
        val nonce = ByteArray(16) { (100 + it).toByte() }
        val proof = "01fadc9ea371340fb30fe9b2f04cf8f1bb117e79cc89180cccdb75508856881780".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertArrayEquals(proof, proof(key, nonce))
        assertTrue(code.accepts(proof, nonce))
        assertFalse(code.accepts(proof, ByteArray(16)))
        assertFalse(BluetoothCode(ByteArray(32)).accepts(proof, nonce))
        assertFalse(code.accepts(proof.copyOf(20), nonce))
        assertEquals(482_591L, BluetoothCode.hour(482_591L * 3_600_000 + 5))
    }

    /** A channel, from the computer's side. */
    private fun visit(ownPort: Int?): Socket = ServerSocket(0, 1, home).use { server ->
        val mac = Socket(home, server.localPort).apply { soTimeout = 10_000 }
        val phone = server.accept()
        thread { BluetoothVisit(phone.getInputStream(), phone.getOutputStream(), Closeable { phone.close() }, { listOf(BluetoothCode(ByteArray(32)), code) }, { ownPort }).run() }
        mac
    }

    private fun Socket.enter(key: ByteArray = this@BluetoothDoorTest.key) {
        val nonce = ByteArray(16).also(DataInputStream(getInputStream())::readFully)
        getOutputStream().write(proof(key, nonce))
        assertEquals(1, DataInputStream(getInputStream()).readUnsignedByte())
    }

    private fun Socket.say(kind: Int, number: Int, content: ByteArray = ByteArray(0)) =
        getOutputStream().write(ByteBuffer.allocate(5 + content.size).put(kind.toByte()).putShort(number.toShort()).putShort(content.size.toShort()).put(content).array())

    private fun Socket.say(kind: Int, number: Int, port: Int) = say(kind, number, byteArrayOf((port shr 8).toByte(), port.toByte()))

    private fun Socket.hear(): Triple<Int, Int, ByteArray> = DataInputStream(getInputStream()).run {
        Triple(readUnsignedByte(), readUnsignedShort(), ByteArray(readUnsignedShort()).also(::readFully))
    }

    private fun Socket.ask(kind: Int, number: Int, port: Int): Int {
        say(kind, number, port)
        val (answer, of, content) = hear()
        assertEquals(3 to number, answer to of)
        return ByteBuffer.wrap(content).short.toInt() and 0xffff
    }

    @Test
    fun leadsToKdeConnect() {
        ServerSocket(0, 1, home).use { server ->
            visit(server.localPort).use { mac ->
                mac.enter()
                assertEquals(server.localPort, mac.ask(1, 7, 0))
                val app = server.accept()
                val large = ByteArray(BluetoothVisit.WINDOW) { (it * 7).toByte() }
                thread { large.toList().chunked(2000).forEach { mac.say(4, 7, it.toByteArray()) } }
                assertArrayEquals(large, ByteArray(large.size).also { DataInputStream(app.getInputStream()).readFully(it) })
                app.getOutputStream().write("hello".toByteArray())
                app.close()
                // It says when it has room again, and what was sent before the end still arrives.
                val heard = generateSequence { mac.hear() }.takeWhile { it.first != 5 }.toList()
                assertTrue(heard.filter { it.first == 6 }.sumOf { ByteBuffer.wrap(it.third).int } > large.size / 2)
                assertEquals("hello", String(heard.filter { it.first == 4 }.flatMap { it.third.toList() }.toByteArray()))
            }
        }
    }

    @Test
    fun aLargeFileHoldsUpNothingElse() {
        ServerSocket(0, 2, home).use { server ->
            visit(server.localPort).use { mac ->
                mac.enter()
                mac.ask(1, 1, 0)
                val file = server.accept()
                thread {
                    try {
                        file.getOutputStream().write(ByteArray(5_000_000))
                    } catch (_: IOException) {
                        // The test is over before that.
                    }
                }
                var count = 0
                while (count < BluetoothVisit.WINDOW - 2048) count += mac.hear().third.size
                // It waits for room now, and something else gets through.
                mac.say(1, 2, 0)
                val text = server.accept()
                text.getOutputStream().write(5)
                var heard = mac.hear()
                while (heard.second != 2 || heard.first != 4) {
                    count += if (heard.second == 1) heard.third.size else 0
                    heard = mac.hear()
                }
                assertArrayEquals(byteArrayOf(5), heard.third)
                assertTrue(count <= BluetoothVisit.WINDOW)
                mac.say(6, 1, ByteBuffer.allocate(4).putInt(10_000).array())
                assertEquals(4 to 1, mac.hear().let { it.first to it.second })
            }
        }
    }

    @Test
    fun takesFilesFromTheComputer() {
        visit(null).use { mac ->
            mac.enter()
            val port = mac.ask(2, 3, 1739)
            Socket(home, port).use { app ->
                app.soTimeout = 10_000
                app.getOutputStream().write(5)
                assertArrayEquals(byteArrayOf(5), mac.hear().third)
                mac.say(4, 3, byteArrayOf(6))
                mac.say(5, 3)
                assertEquals(6, app.getInputStream().read())
                assertEquals(-1, app.getInputStream().read())
            }
        }
    }

    @Test(expected = EOFException::class)
    fun strangersStayOutside() {
        visit(1716).use { it.enter(key = ByteArray(32) { 9 }) }
    }

    @Test
    fun leadsNowhereElse() {
        visit(1716).use {
            it.enter()
            assertEquals(0, it.ask(1, 1, 5555))
            assertEquals(5 to 1, it.hear().let { (kind, number) -> kind to number })
            // Unless the owner has allowed full control.
            val control = ControlServer({ socket -> socket }, { throw IOException() }, {})
            assertEquals(control.port, it.ask(1, 2, control.port))
            control.close()
        }
        visit(null).use {
            it.enter()
            assertEquals(0, it.ask(1, 1, 0))
        }
    }

    // When it sends

    private val sent = mutableListOf<Set<UUID>>()
    private val urgent = mutableListOf<Boolean>()
    private var isOpen = false
    private val away = mutableSetOf("mac")
    private var time = 482_591L * 3_600_000

    private fun door() = BluetoothDoor(app).apply {
        isWanted = { it in away }
        now = { time }
        radio = object : BluetoothDoor.Radio {
            override fun open(): Int = 130.also { isOpen = true }
            override fun send(beacons: Set<UUID>, channel: Int, isUrgent: Boolean) {
                assertTrue(isOpen && channel == 130)
                sent += beacons
                urgent += isUrgent
            }
            override fun close() {
                isOpen = false
            }
        }
    }

    @Before
    fun prepare() {
        shadowOf(app).grantPermissions(*BluetoothDoor.permissions)
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE, true)
        shadowOf(app.getSystemService<BluetoothManager>()!!.adapter).setEnabled(true)
    }

    @Test
    fun sendsOnlyWhileTheComputerIsAway() {
        val door = door()
        assertNull(door.obstacle)
        door.set("mac", key)
        door.update()
        assertEquals(listOf(setOf(code.beacon(482_591))), sent)
        time += 3_600_000
        door.update()
        assertEquals(setOf(code.beacon(482_592)), sent.last())
        away.clear()
        door.update()
        assertEquals(emptySet<UUID>(), sent.last())
        assertTrue(!isOpen)
        away += "mac"
        door.set("mac", null)
        assertEquals(3, sent.size)
        // Often only when the computer was just lost, not each hour.
        assertEquals(listOf(true, false), urgent.take(2))
        assertTrue(door.codes.isEmpty())
    }

    @Test
    fun saysWhatIsMissing() {
        shadowOf(app).denyPermissions(*BluetoothDoor.permissions)
        val door = door()
        assertEquals("permission", door.obstacle)
        door.set("mac", key)
        assertTrue(sent.isEmpty())
        shadowOf(app).grantPermissions(*BluetoothDoor.permissions)
        shadowOf(app.getSystemService<BluetoothManager>()!!.adapter).setEnabled(false)
        assertEquals("off", door.obstacle)
    }
}
