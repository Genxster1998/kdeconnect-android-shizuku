/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.lockdevice

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.content.getSystemService
import org.kde.kdeconnect.KdeConnectAccessibilityService
import org.kde.kdeconnect.helpers.ThreadHelper
import org.kde.kdeconnect.plugins.control.ControlHelper
import rikka.shizuku.Shizuku

/**
 * Locks this device. Apps may only do that with the accessibility service, which exists for remote
 * input and may be off, or through Shizuku.
 */
internal class PhoneLock(private val context: Context) {

    val isLocked: Boolean
        get() = context.getSystemService<KeyguardManager>()?.isKeyguardLocked == true

    val isAwake: Boolean
        get() = context.getSystemService<PowerManager>()?.isInteractive != false

    val isPossible: Boolean
        get() = isAccessibilityOn || isShizukuReady

    private val isAccessibilityOn: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && KdeConnectAccessibilityService.instance != null

    private val isShizukuReady: Boolean
        get() = try {
            Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: RuntimeException) {
            false
        }

    /** Tells [onResult] whether it worked, exactly once and on any thread. */
    fun lock(onResult: (Boolean) -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val service = KdeConnectAccessibilityService.instance
            if (service != null && service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)) {
                onResult(true)
                return
            }
        }
        if (isShizukuReady) lockThroughShizuku(onResult) else onResult(false)
    }

    /** The helper stays for the next time, so only the first one takes a moment. */
    private fun lockThroughShizuku(onResult: (Boolean) -> Unit) = ThreadHelper.runOnNewThread {
        onResult(
            try {
                ControlHelper.instance(context).service().lock()
            } catch (e: Exception) {
                Log.w(TAG, "Shizuku's helper couldn't lock", e)
                false
            }
        )
    }

    companion object {
        private const val TAG = "PhoneLock"
    }
}
