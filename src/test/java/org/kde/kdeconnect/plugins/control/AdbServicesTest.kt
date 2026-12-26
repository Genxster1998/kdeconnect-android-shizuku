/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.control

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.rules.Timeout
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

class AdbServicesTest {

    @get:Rule
    val folder = TemporaryFolder()

    @get:Rule
    val timeout: Timeout = Timeout.seconds(30)

    private val services = AdbServices("/bin/sh")

    private fun packet(id: Int, data: ByteArray = ByteArray(0)): ByteArray =
        ByteBuffer.allocate(5 + data.size).order(ByteOrder.LITTLE_ENDIAN).put(id.toByte()).putInt(data.size).put(data).array()

    /** What each kind of packet carried, put together. */
    private fun read(bytes: ByteArray): Map<Int, String> {
        val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val found = mutableMapOf<Int, String>()
        while (data.hasRemaining()) {
            val id = data.get().toInt()
            val part = ByteArray(data.getInt()).also { data.get(it) }
            found[id] = found[id].orEmpty() + if (id == ShellPackets.EXIT) (part[0].toInt() and 0xFF).toString() else String(part)
        }
        return found
    }

    /** The computer stays on the line until the command is over. */
    private fun shell(command: String, vararg input: ByteArray): Map<Int, String> {
        val output = ByteArrayOutputStream()
        val computer = PipedOutputStream()
        val from = PipedInputStream(computer, 1 shl 16)
        input.forEach(computer::write)
        computer.flush()
        services.open("shell,v2,raw:$command").run(from, output)
        computer.close()
        return read(output.toByteArray())
    }

    @Test
    fun runsCommands() {
        assertEquals(mapOf(1 to "hello\n", 2 to "oh\n", 3 to "7"), shell("echo hello; echo oh >&2; exit 7"))
    }

    @Test
    fun handsOnInput() {
        val said = shell("cat", packet(0, "one ".toByteArray()), packet(0, "two".toByteArray()), packet(4))
        assertEquals(mapOf(1 to "one two", 3 to "0"), said)
    }

    @Test
    fun endsCommandsWhenTheComputerIsGone() {
        val output = ByteArrayOutputStream()
        services.open("shell,v2,raw:exec sleep 1000").run(ByteArrayInputStream(ByteArray(0)), output)
        assertTrue(read(output.toByteArray())[3] != "0")
    }

    private fun request(id: String, value: Int, data: ByteArray = ByteArray(0)): ByteArray =
        ByteBuffer.allocate(8 + data.size).order(ByteOrder.LITTLE_ENDIAN).put(id.toByteArray()).putInt(value).put(data).array()

    private fun push(file: File, vararg chunks: ByteArray, end: ByteArray = request("DONE", 1_700_000_000)): String {
        val target = "${file.path},${"755".toInt(8)}".toByteArray()
        val input = request("SEND", target.size, target) + chunks.fold(ByteArray(0)) { all, chunk -> all + request("DATA", chunk.size, chunk) } + end
        val output = ByteArrayOutputStream()
        services.open("sync:").run(ByteArrayInputStream(input), output)
        return output.toString().take(4)
    }

    @Test
    fun takesFiles() {
        val file = File(folder.root, "new/program")
        assertEquals("OKAY", push(file, ByteArray(65536) { 1 }, ByteArray(10) { 2 }))
        assertArrayEquals(ByteArray(65536) { 1 } + ByteArray(10) { 2 }, file.readBytes())
        assertTrue(file.canExecute())
        assertEquals(1_700_000_000_000, file.lastModified())
        assertEquals("OKAY", push(file, ByteArray(3)))
        assertEquals(3, file.length())
    }

    @Test
    fun leavesNoHalfFiles() {
        val file = File(folder.root, "half")
        assertEquals("", push(file, ByteArray(100), end = ByteArray(0)))
        assertFalse(file.exists())
        assertEquals("FAIL", push(folder.root, ByteArray(100)))
        assertTrue(folder.root.isDirectory)
    }

    @Test
    fun offersNothingElse() {
        for (service in listOf("reboot:", "root:", "tcp:80", "shell:id", "")) {
            assertThrows(service, IOException::class.java) { services.open(service) }
        }
    }

    @Test
    fun tellsOnlyOfButtonsForPictures() {
        fun event(type: Int, code: Int, value: Int, is64Bit: Boolean): ByteArray {
            val time = if (is64Bit) 16 else 8
            return ByteBuffer.allocate(time + 8).order(ByteOrder.LITTLE_ENDIAN).putShort(time, type.toShort())
                .putShort(time + 2, code.toShort()).putInt(time + 4, value).array()
        }
        for (is64Bit in listOf(true, false)) {
            val events = event(1, 115, 1, is64Bit) + event(0, 0, 0, is64Bit) + event(1, 115, 0, is64Bit) +
                event(1, 30, 1, is64Bit) + event(3, 53, 500, is64Bit) + event(1, 114, 1, is64Bit)
            assertEquals(listOf("EV_KEY KEY_VOLUMEUP DOWN", "EV_KEY KEY_VOLUMEDOWN DOWN"), describe(events, events.size, is64Bit))
        }
    }

    @Test
    fun answersLikeAdb() {
        val uses = mutableListOf<Boolean>()
        val server = ControlServer({ it }, { request ->
            val session = services.open(request)
            val input = PipedInputStream(1 shl 16)
            val output = PipedInputStream(1 shl 16)
            val toService = PipedOutputStream(input)
            val fromService = PipedOutputStream(output)
            thread { session.run(input, fromService) }
            output to toService
        }, { synchronized(uses) { uses += it } })

        fun ask(request: String): ByteArray = java.net.Socket("127.0.0.1", server.port).use { socket ->
            socket.getOutputStream().write("%04x$request".format(request.length).toByteArray())
            socket.getInputStream().readBytes()
        }
        val answer = ask("shell,v2,raw:echo hello")
        assertEquals("OKAY", String(answer, 0, 4))
        assertEquals(mapOf(1 to "hello\n", 3 to "0"), read(answer.copyOfRange(4, answer.size)))
        assertEquals("FAIL000funknown service", String(ask("root:")))
        assertEquals(listOf(true, false), synchronized(uses) { uses.toList() })

        val waiting = java.net.Socket("127.0.0.1", server.port)
        waiting.getOutputStream().write("0010shell,v2,raw:cat".toByteArray())
        assertEquals('O'.code, waiting.getInputStream().read())
        server.close()
        // Not a word more, and no waiting.
        waiting.getInputStream().readBytes()
        assertThrows(IOException::class.java) { java.net.Socket("127.0.0.1", server.port).getInputStream().read().also { if (it < 0) throw IOException() } }
    }
}
