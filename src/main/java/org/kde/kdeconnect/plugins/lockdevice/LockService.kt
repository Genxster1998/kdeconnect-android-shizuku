/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.lockdevice

import android.annotation.SuppressLint
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import kotlin.system.exitProcess

/** Shizuku runs this in a process of its own, with the rights that adb has. */
class LockService : ILockService.Stub() {

    override fun lock(): Boolean = try {
        // Like the phone's power button, but it never turns the screen on.
        val isAsleep = ProcessBuilder("input", "keyevent", "KEYCODE_SLEEP").start().waitFor() == 0
        lockNow()
        isAsleep
    } catch (e: Exception) {
        Log.w("LockService", "Couldn't lock", e)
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

    override fun destroy() {
        exitProcess(0)
    }
}
