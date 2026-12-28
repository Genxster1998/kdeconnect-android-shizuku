/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.control

import android.annotation.SuppressLint
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.KeyEvent
import org.kde.kdeconnect.plugins.hotspot.HotspotSwitch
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

    override fun lock(): Boolean = try {
        // Like the phone's power button, but it never turns the screen on.
        input.press(KeyEvent.KEYCODE_SLEEP)
        lockNow()
        true
    } catch (e: Exception) {
        Log.w("ControlService", "Couldn't lock", e)
        false
    }

    /** The phone may be set to stay unlocked for a while after its screen has turned off. */
    @SuppressLint("PrivateApi")
    private fun lockNow() {
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java).invoke(null, "window")
        val windowManager = Class.forName("android.view.IWindowManager\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, binder)
        Class.forName("android.view.IWindowManager")
            .getMethod("lockNow", Bundle::class.java).invoke(windowManager, null)
    }

    /** Null before Android 11. */
    private val hotspot by lazy { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HotspotSwitch() else null }

    override fun setHotspot(isOn: Boolean): Boolean = hotspot?.set(isOn) ?: false

    override fun hotspotAccess(): Array<String>? = hotspot?.access()

    override fun destroy() {
        exitProcess(0)
    }
}
