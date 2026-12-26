/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.control

import android.os.ParcelFileDescriptor
import java.io.IOException
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Shizuku runs this in a process of its own, with the rights that adb has.
 *
 * Android lets the app and this process share pipes, if they are made here, but no sockets.
 */
class ControlService : IControlService.Stub() {
    private val services = AdbServices()

    override fun open(service: String): Array<ParcelFileDescriptor> {
        try {
            val session = services.open(service)
            val (input, fromApp) = ParcelFileDescriptor.createPipe()
            val (toApp, output) = ParcelFileDescriptor.createPipe()
            thread(name = "service") {
                session.run(ParcelFileDescriptor.AutoCloseInputStream(input), ParcelFileDescriptor.AutoCloseOutputStream(output))
            }
            // Binder closes these here once they're with the app.
            return arrayOf(toApp, fromApp)
        } catch (e: IOException) {
            throw IllegalStateException(e.message ?: "couldn't open it")
        }
    }

    private val input by lazy { InputInjector() }

    override fun touch(action: Int, x: Float, y: Float) = input.touch(action, x, y)

    override fun scroll(x: Float, y: Float, steps: Float) = input.scroll(x, y, steps)

    override fun press(key: Int) = input.press(key)

    override fun destroy() {
        exitProcess(0)
    }
}
