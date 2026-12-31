/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.control

import android.util.Log
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * Where a computer connects to for each service that it wants. It asks like it would ask adb: the
 * length of the request in four hex digits, then the request. The answer is "OKAY", after which the
 * connection belongs to the service, or "FAIL" and a reason of the same form.
 *
 * [secure] returns the connection encrypted, once it's certain that the other side is that computer.
 */
internal class ControlServer(
    private val secure: (Socket) -> Socket,
    private val open: (String) -> Pair<InputStream, OutputStream>,
    private val onUse: (Boolean) -> Unit,
) {
    private val server = ServerSocket(0)
    private val sockets = mutableSetOf<Socket>()
    private var inUse = 0
    private var isClosed = false

    val port: Int get() = server.localPort

    init {
        ports += port
        thread(name = "control server") {
            while (true) {
                val socket = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                if (!add(socket)) {
                    socket.closeQuietly()
                    continue
                }
                thread(name = "control stream") { serve(socket) }
            }
        }
    }

    @Synchronized
    private fun add(socket: Socket): Boolean {
        // Whoever has come this far may still be a stranger.
        if (isClosed || sockets.size >= MOST_STREAMS) return false
        return sockets.add(socket)
    }

    fun close() {
        val open = synchronized(this) {
            isClosed = true
            sockets.toList()
        }
        ports -= port
        server.closeQuietly()
        open.forEach { it.closeQuietly() }
    }

    private fun use(change: Int) {
        val isInUse = synchronized(this) {
            val before = inUse > 0
            inUse += change
            (inUse > 0).takeIf { it != before }
        }
        isInUse?.let(onUse)
    }

    private fun serve(plain: Socket) {
        try {
            // Pictures and touches can't wait for more to send.
            plain.tcpNoDelay = true
            plain.keepAlive = true
            plain.soTimeout = PATIENCE_MILLIS
            secure(plain).use(::serveSecured)
        } catch (e: IOException) {
            Log.i(TAG, "A stream ended: ${e.message}")
        } finally {
            plain.closeQuietly()
            synchronized(this) { sockets.remove(plain) }
        }
    }

    private fun serveSecured(socket: Socket) {
        val from = DataInputStream(socket.getInputStream())
        val to = socket.getOutputStream()
        val length = String(ByteArray(4).also(from::readFully), Charsets.US_ASCII).toIntOrNull(16) ?: throw IOException("not a request")
        val request = String(ByteArray(length).also(from::readFully))
        val (output, input) = try {
            open(request)
        } catch (e: IOException) {
            val reason = (e.message ?: "refused").toByteArray()
            to.write("FAIL%04x".format(reason.size).toByteArray() + reason)
            to.flush()
            return
        }
        use(+1)
        try {
            to.write("OKAY".toByteArray())
            to.flush()
            socket.soTimeout = 0
            thread(name = "control input") {
                copy(from, input)
                input.closeQuietly()
            }
            copy(output, to)
        } finally {
            output.closeQuietly()
            input.closeQuietly()
            use(-1)
        }
    }

    companion object {
        private const val TAG = "ControlServer"

        /** Of those that are open. */
        internal val ports: MutableSet<Int> = ConcurrentHashMap.newKeySet()
        private const val PATIENCE_MILLIS = 10_000
        private const val MOST_STREAMS = 48
    }
}
