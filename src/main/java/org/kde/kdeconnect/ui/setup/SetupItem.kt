/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.ui.setup

import android.Manifest
import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import org.kde.kdeconnect.plugins.notifications.NotificationReceiver
import org.kde.kdeconnect_tp.R

/** Something that Android wants its user to allow. */
internal enum class SetupItem(@StringRes val title: Int, @StringRes val reason: Int, private val since: Int = 0) {
    NOTIFICATIONS(R.string.setup_notifications, R.string.setup_notifications_reason) {
        override fun isDone(context: Context) = context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

        override fun commands(context: Context): List<String> {
            val receiver = ComponentName(context, NotificationReceiver::class.java).flattenToString()
            return listOf("cmd notification allow_listener $receiver")
        }

        override fun page(context: Context) = Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
    },

    /** Android 15 hides the texts that have login codes from apps like this one. */
    CODES(R.string.setup_codes, R.string.setup_codes_reason, Build.VERSION_CODES.VANILLA_ICE_CREAM) {
        @SuppressLint("NewApi")
        override fun isDone(context: Context) = try {
            context.getSystemService<AppOpsManager>()!!
                .unsafeCheckOpNoThrow(SENSITIVE_NOTIFICATIONS, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
        } catch (_: IllegalArgumentException) {
            // Not a thing on this phone.
            true
        }

        override fun commands(context: Context) = listOf("cmd appops set ${context.packageName} RECEIVE_SENSITIVE_NOTIFICATIONS allow")

        override fun page(context: Context): Intent? = null
    },

    SHOWING(R.string.setup_showing, R.string.setup_showing_reason, Build.VERSION_CODES.TIRAMISU) {
        override val permissions = listOf("android.permission.POST_NOTIFICATIONS")
    },

    CALLS(R.string.setup_calls, R.string.setup_calls_reason) {
        override val permissions = listOfNotNull(
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_CONTACTS,
            "android.permission.ANSWER_PHONE_CALLS".takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.O },
        )
    },

    MESSAGES(R.string.setup_messages, R.string.setup_messages_reason) {
        override val permissions = listOf(Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS, Manifest.permission.RECEIVE_SMS)
    },

    FILES(R.string.setup_files, R.string.setup_files_reason, Build.VERSION_CODES.R) {
        @SuppressLint("NewApi")
        override fun isDone(context: Context) = Environment.isExternalStorageManager()

        override fun commands(context: Context) = listOf("cmd appops set ${context.packageName} MANAGE_EXTERNAL_STORAGE allow")

        override fun page(context: Context) = Intent("android.settings.MANAGE_APP_ALL_FILES_ACCESS_PERMISSION", appUri(context))
    },

    POINTER(R.string.setup_pointer, R.string.setup_pointer_reason, Build.VERSION_CODES.O) {
        override fun isDone(context: Context) = Settings.canDrawOverlays(context)

        override fun commands(context: Context) = listOf("cmd appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")

        override fun page(context: Context) = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, appUri(context))
    },

    BATTERY(R.string.setup_battery, R.string.setup_battery_reason) {
        override fun isDone(context: Context) =
            context.getSystemService<PowerManager>()?.isIgnoringBatteryOptimizations(context.packageName) == true

        override fun commands(context: Context) = listOf("cmd deviceidle whitelist +${context.packageName}")

        override fun page(context: Context) = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
    };

    /** Those that Android asks for in a dialog. */
    open val permissions: List<String> = emptyList()

    open fun isDone(context: Context): Boolean = missing(context).isEmpty()

    fun missing(context: Context): List<String> =
        permissions.filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }

    /** What adb, and so Shizuku, would do about it. */
    open fun commands(context: Context): List<String> = missing(context).map { "pm grant ${context.packageName} $it" }

    /** Where it's done by hand. Null when it can't be. */
    open fun page(context: Context): Intent? = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, appUri(context))

    companion object {
        private const val SENSITIVE_NOTIFICATIONS = "android:receive_sensitive_notifications"

        private fun appUri(context: Context): Uri = Uri.fromParts("package", context.packageName, null)

        /** What this version of Android has. */
        fun all(): List<SetupItem> = entries.filter { Build.VERSION.SDK_INT >= it.since }
    }
}
