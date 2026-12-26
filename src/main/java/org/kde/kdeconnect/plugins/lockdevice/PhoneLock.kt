/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.lockdevice

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.RemoteException
import android.util.Log
import androidx.core.content.getSystemService
import org.kde.kdeconnect.KdeConnectAccessibilityService
import org.kde.kdeconnect.helpers.ThreadHelper
import org.kde.kdeconnect_tp.BuildConfig
import rikka.shizuku.Shizuku
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Locks this device. Apps may only do that with the accessibility service, which exists for remote
 * input and may be off, or through Shizuku.
 */
internal class PhoneLock(private val context: Context) {

    val isLocked: Boolean
        get() = context.getSystemService<KeyguardManager>()?.isKeyguardLocked == true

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

    private fun lockThroughShizuku(onResult: (Boolean) -> Unit) {
        val hasAnswered = AtomicBoolean()
        fun answer(isDone: Boolean) {
            if (!hasAnswered.getAndSet(true)) onResult(isDone)
        }

        val args = Shizuku.UserServiceArgs(ComponentName(context, LockService::class.java))
            .daemon(false)
            .tag("lock")
            .processNameSuffix("lock")
            .version(1)
            .debuggable(BuildConfig.DEBUG)

        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                ThreadHelper.runOnNewThread {
                    answer(
                        try {
                            ILockService.Stub.asInterface(service).lock()
                        } catch (e: RemoteException) {
                            Log.w(TAG, "Shizuku's service is gone", e)
                            false
                        }
                    )
                    try {
                        Shizuku.unbindUserService(args, this, true)
                    } catch (e: RuntimeException) {
                        Log.w(TAG, "Couldn't end Shizuku's service", e)
                    }
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) = answer(false)
        }

        Handler(Looper.getMainLooper()).postDelayed({ answer(false) }, SERVICE_TIMEOUT_MILLIS)
        try {
            Shizuku.bindUserService(args, connection)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Couldn't start Shizuku's service", e)
            answer(false)
        }
    }

    companion object {
        private const val TAG = "PhoneLock"
        private const val SERVICE_TIMEOUT_MILLIS = 8000L
    }
}
