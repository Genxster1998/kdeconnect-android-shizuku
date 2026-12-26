/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.clipboard

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.VisibleForTesting
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import org.kde.kdeconnect.helpers.NotificationHelper
import org.kde.kdeconnect_tp.R
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuProvider

/**
 * Says so when Shizuku has stopped.
 *
 * Shizuku reads what other apps copy, and it can stop at any time. Started over adb, for example, it
 * ends when the phone's USB mode changes. Nobody would notice that copied text isn't sent anymore.
 */
internal class ShizukuWatch @VisibleForTesting constructor(
    private val context: Context,
    private val isRunning: () -> Boolean = Shizuku::pingBinder,
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    /** How many connected devices get this one's clipboard. */
    private var users = 0

    /** It's told once each time, as somebody may have swiped it away. */
    private var hasTold = false

    private val check = Runnable {
        if (!hasTold && isMissing()) {
            hasTold = true
            showNotification()
        }
    }

    private val shizukuCame = Shizuku.OnBinderReceivedListener {
        mainHandler.removeCallbacks(check)
        hasTold = false
        hideNotification()
    }

    private val shizukuWent = Shizuku.OnBinderDeadListener { checkIn(GRACE_AFTER_STOP_MILLIS) }

    fun start() {
        mainHandler.post {
            users += 1
            if (users > 1) return@post
            Shizuku.addBinderReceivedListenerSticky(shizukuCame)
            Shizuku.addBinderDeadListener(shizukuWent)
            // After the phone has started, Shizuku takes a while, too.
            checkIn(maxOf(GRACE_AFTER_STOP_MILLIS, GRACE_AFTER_BOOT_MILLIS - SystemClock.elapsedRealtime()))
        }
    }

    fun stop() {
        mainHandler.post {
            // A plugin that couldn't start is stopped, too.
            if (users == 0) return@post
            users -= 1
            if (users > 0) return@post
            Shizuku.removeBinderReceivedListener(shizukuCame)
            Shizuku.removeBinderDeadListener(shizukuWent)
            mainHandler.removeCallbacks(check)
            hideNotification()
        }
    }

    private fun checkIn(delayMillis: Long) {
        mainHandler.removeCallbacks(check)
        mainHandler.postDelayed(check, delayMillis)
    }

    /** Whether Shizuku has been allowed to help, but isn't there. Android remembers the permission. */
    private fun isMissing(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            isGranted(ShizukuProvider.PERMISSION) &&
            !canReadLogs() &&
            !isRunning()

    /** The other way to notice a copy. Since Android 13, only an app on the screen gets to read the log. */
    private fun canReadLogs(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && isGranted(Manifest.permission.READ_LOGS)

    private fun isGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun showNotification() {
        val text = context.getString(R.string.shizuku_stopped_text)
        val openShizuku = context.packageManager.getLaunchIntentForPackage(ShizukuProvider.MANAGER_APPLICATION_ID)?.let { intent ->
            PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val notification = NotificationCompat.Builder(context, NotificationHelper.Channels.DEFAULT)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.shizuku_stopped_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openShizuku)
            .setAutoCancel(true)
            .setSilent(true)
            .build()
        context.getSystemService<NotificationManager>()?.notify(NOTIFICATION_ID, notification)
    }

    private fun hideNotification() {
        context.getSystemService<NotificationManager>()?.cancel(NOTIFICATION_ID)
    }

    companion object {
        @VisibleForTesting
        const val NOTIFICATION_ID = 0x5512

        /** Long enough for whatever may start it again by itself. */
        @VisibleForTesting
        const val GRACE_AFTER_STOP_MILLIS = 45_000L
        private const val GRACE_AFTER_BOOT_MILLIS = 300_000L

        @SuppressLint("StaticFieldLeak") // The application's context lives as long as the app
        private var instance: ShizukuWatch? = null

        @Synchronized
        fun instance(context: Context): ShizukuWatch =
            instance ?: ShizukuWatch(context.applicationContext).also { instance = it }
    }
}
