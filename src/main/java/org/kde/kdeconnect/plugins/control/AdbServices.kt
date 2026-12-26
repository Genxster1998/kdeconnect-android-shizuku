/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.control

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Process.is64Bit
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

/**
 * What the phone's own adb offers to a computer, as far as Domo uses it, and in adb's words. So Domo
 * need not care which of the two it speaks to.
 *
 * This runs with the rights that adb has, in the process that Shizuku started.
 */
internal class AdbServices(private val shell: String = "/system/bin/sh") {

    fun interface Session {
        /** Returns once either side is done, and has closed [output] by then. */
        fun run(input: InputStream, output: OutputStream)
    }

    /** Throws an [IOException] that says why it can't be. */
    fun open(service: String): Session = when {
        service.startsWith(SHELL) -> ShellSession(start(service.removePrefix(SHELL)))
        service.startsWith(ABSTRACT_SOCKET) -> SocketSession(connect(service.removePrefix(ABSTRACT_SOCKET)))
        service == FILES -> FileSession()
        service == KEYS -> KeySession()
        else -> throw IOException("unknown service")
    }

    private fun start(command: String): Process {
        val builder = ProcessBuilder(shell, "-c", command).directory(File("/"))
        builder.environment().apply {
            // These are for the program that this is, and would confuse others.
            remove("CLASSPATH")
            remove("LD_PRELOAD")
            put("HOME", "/")
            put("SHELL", shell)
            put("TMPDIR", "/data/local/tmp")
        }
        return builder.start()
    }

    private fun connect(name: String): LocalSocket {
        val socket = LocalSocket()
        try {
            socket.connect(LocalSocketAddress(name, LocalSocketAddress.Namespace.ABSTRACT))
        } catch (e: IOException) {
            socket.closeQuietly()
            throw e
        }
        return socket
    }

    companion object {
        const val SHELL = "shell,v2,raw:"
        const val ABSTRACT_SOCKET = "localabstract:"
        const val FILES = "sync:"

        /** Not one of adb's: the phone's volume and camera buttons, a line for each time one is pressed. */
        const val KEYS = "domo:keys"
    }
}

internal fun Closeable.closeQuietly() {
    try {
        close()
    } catch (_: IOException) {
        // It's of no use anymore either way.
    }
}

/** adb's "shell protocol": what it is in one byte, the length in four, and the data. */
internal class ShellPackets(private val output: OutputStream) {
    @Synchronized
    fun write(id: Int, data: ByteArray, length: Int = data.size) {
        // In one piece, as each write is sent by itself.
        val packet = ByteBuffer.allocate(HEADER + length).order(ByteOrder.LITTLE_ENDIAN)
        packet.put(id.toByte()).putInt(length).put(data, 0, length)
        output.write(packet.array())
        output.flush()
    }

    companion object {
        const val HEADER = 5
        const val INPUT = 0
        const val OUTPUT = 1
        const val ERRORS = 2
        const val EXIT = 3
        const val END_OF_INPUT = 4
        const val MOST = 1 shl 20
    }
}

private class ShellSession(private val process: Process) : AdbServices.Session {
    private var isOver = false

    override fun run(input: InputStream, output: OutputStream) {
        val packets = ShellPackets(output)
        thread(name = "shell input") { feed(input) }
        val errors = thread(name = "shell errors") { forward(process.errorStream, ShellPackets.ERRORS, packets) }
        forward(process.inputStream, ShellPackets.OUTPUT, packets)
        errors.join()
        val status = process.waitFor()
        synchronized(this) { isOver = true }
        try {
            packets.write(ShellPackets.EXIT, byteArrayOf(status.toByte()))
        } catch (_: IOException) {
            // Nobody wants to know anymore.
        }
        output.closeQuietly()
    }

    private fun forward(from: InputStream, id: Int, packets: ShellPackets) {
        val buffer = ByteArray(BUFFER)
        try {
            while (true) {
                val length = from.read(buffer)
                if (length < 0) return
                packets.write(id, buffer, length)
            }
        } catch (_: IOException) {
            hangUp()
        }
    }

    private fun feed(input: InputStream) {
        val from = DataInputStream(input)
        val header = ByteArray(ShellPackets.HEADER)
        var isOpen = true
        try {
            while (true) {
                from.readFully(header)
                val length = ByteBuffer.wrap(header, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int
                if (length !in 0..ShellPackets.MOST) break
                val data = ByteArray(length).also(from::readFully)
                if (!isOpen) continue
                try {
                    when (header[0].toInt()) {
                        ShellPackets.INPUT -> process.outputStream.apply { write(data) }.flush()
                        ShellPackets.END_OF_INPUT -> {
                            isOpen = false
                            process.outputStream.close()
                        }
                    }
                } catch (_: IOException) {
                    // The command doesn't read it, which isn't the end of the command.
                    isOpen = false
                }
            }
        } catch (_: IOException) {
            // The computer is gone, or has heard enough.
        }
        hangUp()
        input.closeQuietly()
    }

    /** Like a terminal that's closed. */
    private fun hangUp() {
        synchronized(this) {
            if (!isOver) signal()
        }
        process.outputStream.closeQuietly()
    }

    private fun signal() {
        try {
            val field = process.javaClass.getDeclaredField("pid").apply { isAccessible = true }
            Os.kill(field.getInt(process), OsConstants.SIGHUP)
        } catch (_: Exception) {
            process.destroy()
        }
    }

    companion object {
        private const val BUFFER = 32 * 1024
    }
}

private class SocketSession(private val socket: LocalSocket) : AdbServices.Session {
    override fun run(input: InputStream, output: OutputStream) {
        thread(name = "socket input") {
            copy(input, socket.outputStream)
            end()
            input.closeQuietly()
        }
        copy(socket.inputStream, output)
        output.closeQuietly()
        end()
        socket.closeQuietly()
    }

    /** Wakes the other thread, which closing alone doesn't. */
    private fun end() {
        try {
            socket.shutdownInput()
            socket.shutdownOutput()
        } catch (_: IOException) {
            // It has ended already.
        }
    }
}

/** Ends without a word when either side does. */
internal fun copy(from: InputStream, to: OutputStream) {
    val buffer = ByteArray(64 * 1024)
    try {
        while (true) {
            val length = from.read(buffer)
            if (length < 0) return
            to.write(buffer, 0, length)
            to.flush()
        }
    } catch (_: IOException) {
        // One of them is closed.
    }
}

/** The part of adb's file transfer that writes files. */
private class FileSession : AdbServices.Session {
    override fun run(input: InputStream, output: OutputStream) {
        val from = DataInputStream(input.buffered())
        try {
            while (true) {
                val (id, length) = header(from)
                if (id != "SEND" || length !in 1..LONGEST_PATH) {
                    if (id != "QUIT") answer(output, "unknown request")
                    break
                }
                answer(output, receive(String(ByteArray(length).also(from::readFully)), from))
            }
        } catch (_: IOException) {
            // The computer is gone.
        }
        output.closeQuietly()
        input.closeQuietly()
    }

    private fun header(from: DataInputStream): Pair<String, Int> {
        val bytes = ByteArray(8).also(from::readFully)
        return String(bytes, 0, 4, Charsets.US_ASCII) to ByteBuffer.wrap(bytes, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
    }

    private fun answer(output: OutputStream, problem: String?) {
        val text = problem.orEmpty().toByteArray()
        val answer = ByteBuffer.allocate(8 + text.size).order(ByteOrder.LITTLE_ENDIAN)
        answer.put((if (problem == null) "OKAY" else "FAIL").toByteArray()).putInt(text.size).put(text)
        output.write(answer.array())
        output.flush()
    }

    /** Returns what went wrong. [target] is "path,mode". */
    private fun receive(target: String, from: DataInputStream): String? {
        val file = File(target.substringBeforeLast(','))
        val mode = target.substringAfterLast(',').toIntOrNull() ?: 420
        var problem: String? = null
        var sink: OutputStream? = null
        var isComplete = false
        fun attempt(work: () -> Unit) {
            if (problem != null) return
            try {
                work()
            } catch (e: IOException) {
                problem = e.message ?: "couldn't write the file"
            }
        }
        try {
            attempt {
                file.parentFile?.mkdirs()
                // Whoever reads the old one goes on doing so.
                if (file.isFile) file.delete()
                sink = FileOutputStream(file)
            }
            val buffer = ByteArray(BIGGEST_CHUNK)
            while (true) {
                // Also after a problem, or the rest would pass for the next request.
                val (id, value) = header(from)
                if (id == "DONE") {
                    attempt { sink?.close() }
                    if (problem == null) {
                        file.setReadable(true, mode and 4 == 0)
                        file.setExecutable(mode and 64 != 0, mode and 1 == 0)
                        file.setLastModified(value * 1000L)
                        isComplete = true
                    }
                    return problem
                }
                if (id != "DATA" || value !in 0..BIGGEST_CHUNK) throw EOFException()
                from.readFully(buffer, 0, value)
                attempt { sink?.write(buffer, 0, value) }
            }
        } finally {
            sink?.closeQuietly()
            if (!isComplete && sink != null) file.delete()
        }
    }

    companion object {
        private const val LONGEST_PATH = 4096
        private const val BIGGEST_CHUNK = 64 * 1024
    }
}

/** Tells of the buttons as "getevent" does, which keeps them to itself for a while without a terminal. */
private class KeySession : AdbServices.Session {
    @Volatile
    private var isOver = false

    override fun run(input: InputStream, output: OutputStream) {
        thread(name = "keys input") {
            copy(input, NowhereStream)
            isOver = true
            input.closeQuietly()
        }
        val packets = ShellPackets(output)
        val sources = File("/dev/input").listFiles().orEmpty().filter { it.name.startsWith("event") }.mapNotNull { file ->
            try {
                file to FileInputStream(file)
            } catch (_: IOException) {
                null
            }
        }
        try {
            follow(sources, packets)
        } catch (_: Exception) {
            // The computer is gone, or a source is.
        }
        sources.forEach { it.second.closeQuietly() }
        output.closeQuietly()
    }

    private fun follow(sources: List<Pair<File, FileInputStream>>, packets: ShellPackets) {
        val waiting = sources.map { (_, stream) ->
            StructPollfd().apply {
                fd = stream.fd
                events = OsConstants.POLLIN.toShort()
            }
        }.toTypedArray()
        val events = ByteArray(eventSize(is64Bit()) * 64)
        while (!isOver && waiting.isNotEmpty()) {
            if (Os.poll(waiting, 1000) == 0) continue
            for ((index, source) in sources.withIndex()) {
                val happened = waiting[index].revents.toInt()
                if (happened == 0) continue
                if (happened and OsConstants.POLLIN == 0) return
                val length = source.second.read(events)
                for (line in describe(events, length, is64Bit())) {
                    packets.write(ShellPackets.OUTPUT, "${source.first}: $line\n".toByteArray())
                }
            }
        }
    }

    private object NowhereStream : OutputStream() {
        override fun write(b: Int) = Unit
        override fun write(b: ByteArray, off: Int, len: Int) = Unit
    }
}

/** The kernel's struct input_event starts with the time, in two numbers. */
private fun eventSize(is64Bit: Boolean) = if (is64Bit) 24 else 16

private val keyNames = mapOf(114 to "KEY_VOLUMEDOWN", 115 to "KEY_VOLUMEUP", 212 to "KEY_CAMERA")

/** The presses of the buttons that take pictures. Nothing else that's typed or touched is told. */
internal fun describe(events: ByteArray, length: Int, is64Bit: Boolean): List<String> {
    val size = eventSize(is64Bit)
    val data = ByteBuffer.wrap(events).order(ByteOrder.LITTLE_ENDIAN)
    return (0 until length / size).mapNotNull { index ->
        val start = index * size + size - 8
        val isKey = data.getShort(start).toInt() == 1
        val name = keyNames[data.getShort(start + 2).toInt()]
        val isPress = data.getInt(start + 4) == 1
        if (isKey && isPress && name != null) "EV_KEY $name DOWN" else null
    }
}
