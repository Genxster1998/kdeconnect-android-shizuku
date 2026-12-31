/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.bluetoothdoor

import android.util.Log
import androidx.annotation.VisibleForTesting
import org.kde.kdeconnect.extensions.closeSafe
import org.kde.kdeconnect.plugins.control.ControlServer
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Timer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.schedule
import kotlin.concurrent.thread

/**
 * The channel that somebody nearby has opened. It leads to this app's own ports, and nowhere else.
 *
 * macOS opens only one at a time, so it carries several connections. A message is its kind, the connection's number and
 * the length, 5 bytes in all, and then its content. Each side sends only as much of a connection as the other has room
 * for, so that a large file holds up nothing else.
 */
internal class BluetoothVisit(
    input: InputStream,
    private val output: OutputStream,
    private val channel: Closeable,
    /** Of the computers that may come in. */
    private val codes: () -> Collection<BluetoothCode>,
    /** The port for packets, once there is one. */
    private val ownPort: () -> Int?,
) {
    private val input = DataInputStream(input)
    private val streams = ConcurrentHashMap<Int, Stream>()

    /** Until it's over. */
    fun run() {
        try {
            val nonce = ByteArray(BluetoothCode.NONCE_LENGTH).also(SecureRandom()::nextBytes)
            val proof = ByteArray(BluetoothCode.PROOF_LENGTH)
            within(PATIENCE_MILLIS) {
                output.write(nonce)
                output.flush()
                input.readFully(proof)
            }
            if (codes().none { it.accepts(proof, nonce) }) throw IOException("a stranger")
            output.write(1)
            output.flush()
            while (true) receive()
        } catch (e: IOException) {
            Log.i(TAG, "The channel ended: ${e.message}")
        } finally {
            channel.closeSafe()
            streams.values.forEach(Stream::end)
        }
    }

    private fun receive() {
        val kind = input.readByte()
        val number = input.readUnsignedShort()
        val content = ByteArray(input.readUnsignedShort()).also(input::readFully)
        when (kind) {
            DIAL, LISTEN -> {
                if (content.size != 2) throw IOException("an odd message")
                if (streams.size >= MOST) return answer(number, 0)
                val stream = Stream(number)
                streams[number] = stream
                val port = ByteBuffer.wrap(content).short.toInt() and 0xffff
                thread(name = "BluetoothVisit") { if (kind == DIAL) dial(stream, port) else listen(stream) }
            }
            DATA -> streams[number]?.arrived?.put(content)
            END -> streams[number]?.end()
            ROOM -> if (content.size == 4) streams[number]?.allow(ByteBuffer.wrap(content).int)
        }
    }

    private fun send(kind: Byte, number: Int, content: ByteArray = ByteArray(0)) {
        val message = ByteBuffer.allocate(5 + content.size).put(kind).putShort(number.toShort()).putShort(content.size.toShort()).put(content).array()
        synchronized(output) {
            output.write(message)
            output.flush()
        }
    }

    private fun answer(number: Int, port: Int) = send(ANSWER, number, byteArrayOf((port shr 8).toByte(), port.toByte()))

    private fun dial(stream: Stream, asked: Int) {
        val port = if (asked == 0) ownPort() else asked.takeIf { it in PAYLOAD_PORTS || it in ControlServer.ports }
        connect(stream) {
            if (port == null) throw IOException("nothing there")
            Socket().apply {
                try {
                    connect(InetSocketAddress(home, port), PATIENCE_MILLIS.toInt())
                    answer(stream.number, port)
                } catch (e: IOException) {
                    closeSafe()
                    throw e
                }
            }
        }
    }

    private fun listen(stream: Stream) = connect(stream) {
        ServerSocket(0, 1, home).use { server ->
            server.soTimeout = PICKUP_MILLIS
            answer(stream.number, server.localPort)
            server.accept()
        }
    }

    private fun connect(stream: Stream, open: () -> Socket) {
        try {
            open().use(stream::join)
        } catch (e: IOException) {
            Log.i(TAG, "No connection: ${e.message}")
            streams.remove(stream.number)
            try {
                // One or the other, depending on how far it came.
                answer(stream.number, 0)
                send(END, stream.number)
            } catch (_: IOException) {
                // The channel is gone as well.
            }
        }
    }

    private inner class Stream(val number: Int) {
        val arrived = LinkedBlockingQueue<ByteArray>()

        /** What the computer has room for. */
        private var room = WINDOW
        private var hasEnded = false

        @Synchronized
        fun allow(more: Int) {
            room += more
            (this as Object).notifyAll()
        }

        /** What came before still arrives. */
        @Synchronized
        fun end() {
            hasEnded = true
            (this as Object).notifyAll()
            arrived.put(NOTHING_MORE)
        }

        @Synchronized
        private fun take(count: Int): Boolean {
            while (room < count && !hasEnded) (this as Object).wait()
            room -= count
            return !hasEnded
        }

        /** Passes everything on in both directions, until either side is done. */
        fun join(socket: Socket) {
            val back = thread(name = "BluetoothVisit") {
                try {
                    val buffer = ByteArray(PIECE)
                    while (true) {
                        val count = socket.getInputStream().read(buffer)
                        if (count < 0 || !take(count)) break
                        send(DATA, number, buffer.copyOf(count))
                    }
                } catch (_: IOException) {
                    // That's how it ends.
                }
                streams.remove(number)
                end()
            }
            try {
                var taken = 0
                while (true) {
                    val data = arrived.take()
                    if (data === NOTHING_MORE) break
                    socket.getOutputStream().write(data)
                    taken += data.size
                    if (taken >= WINDOW / 4) {
                        send(ROOM, number, ByteBuffer.allocate(4).putInt(taken).array())
                        taken = 0
                    }
                }
            } catch (_: IOException) {
                // Or like this.
            }
            socket.closeSafe()
            back.join()
            try {
                send(END, number)
            } catch (_: IOException) {
                // The channel is gone as well.
            }
        }
    }

    /** Bluetooth's sockets have no time limit of their own. */
    private fun within(millis: Long, work: () -> Unit) {
        val timer = Timer(true)
        timer.schedule(millis) { channel.closeSafe() }
        try {
            work()
        } finally {
            timer.cancel()
        }
    }

    companion object {
        private const val TAG = "BluetoothVisit"
        private const val PATIENCE_MILLIS = 10_000L
        private const val PICKUP_MILLIS = 20_000
        private const val MOST = 64
        private const val PIECE = 2048

        @VisibleForTesting
        internal const val WINDOW = 32768

        /** Leads to one of this phone's ports. 0 is the one for packets. */
        private const val DIAL: Byte = 1

        /** Opens a port here that leads to the computer. */
        private const val LISTEN: Byte = 2

        /** The port, or 0 if there's none. */
        private const val ANSWER: Byte = 3
        private const val DATA: Byte = 4
        private const val END: Byte = 5

        /** There's room for that many more bytes. */
        private const val ROOM: Byte = 6

        private val NOTHING_MORE = ByteArray(0)

        /** Where the app offers files, and its storage. */
        @VisibleForTesting
        internal val PAYLOAD_PORTS = 1739..1764

        private val home: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    }
}
