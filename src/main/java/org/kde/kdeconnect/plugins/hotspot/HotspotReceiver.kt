/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.hotspot

import android.app.PendingIntent
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanResult
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.IntentCompat
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect.helpers.NotificationHelper
import org.kde.kdeconnect.helpers.ThreadHelper
import org.kde.kdeconnect.plugins.control.ControlHelper
import org.kde.kdeconnect.plugins.control.ControlPlugin
import org.kde.kdeconnect_tp.R
import java.util.UUID

/** Bluetooth starts the app with this when it heard one of [HotspotCalls]. */
class HotspotReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val calls = when (intent.action) {
            ACTION_CALL -> IntentCompat.getParcelableArrayListExtra(intent, BluetoothLeScanner.EXTRA_LIST_SCAN_RESULT, ScanResult::class.java)
                .orEmpty().flatMap { it.scanRecord?.serviceUuids.orEmpty() }.map { it.uuid }.toSet()
            ACTION_OFF -> emptySet()
            else -> return
        }
        val pending = goAsync()
        ThreadHelper.runOnNewThread {
            try {
                if (intent.action == ACTION_OFF) turnOff(context) else calls.forEach { hear(context, it) }
            } finally {
                pending.finish()
            }
        }
    }

    private fun turnOff(context: Context) {
        NotificationManagerCompat.from(context).cancel(TAG, NOTIFICATION_ID)
        Hotspot.of(context).set(false)
    }

    companion object {
        private const val TAG = "HotspotReceiver"
        private const val NOTIFICATION_ID = 0x5515
        private const val SHIZUKU_CHECKS = 16
        private const val SHIZUKU_MILLIS = 250L

        const val ACTION_CALL = "org.kde.kdeconnect.plugins.hotspot.call"
        const val ACTION_OFF = "org.kde.kdeconnect.plugins.hotspot.off"

        @VisibleForTesting
        internal fun hear(
            context: Context,
            call: UUID,
            calls: HotspotCalls = HotspotCalls.instance(context),
            hotspot: Hotspot = Hotspot.of(context),
            isReady: () -> Boolean = { ControlHelper.instance(context).state == ControlHelper.State.READY },
            tell: (String, Boolean) -> Unit = { computer, isOn -> show(context, computer, isOn) },
            name: (String) -> String? = { KdeConnect.getInstance().getDevice(it)?.takeIf { device -> device.isPaired }?.name },
        ) {
            val deviceId = calls.take(call) ?: return
            val computer = name(deviceId) ?: return
            if (!ControlPlugin.isAllowed(context, deviceId)) return
            // Shizuku says hello a moment after the app has started.
            for (check in 0 until SHIZUKU_CHECKS) {
                if (isReady()) break
                Thread.sleep(SHIZUKU_MILLIS)
            }
            val isOn = isReady() && hotspot.set(true)
            Log.i(TAG, "A computer called for the hotspot: $isOn")
            tell(computer, isOn)
        }

        private fun show(context: Context, computer: String, isOn: Boolean) {
            val notification = NotificationCompat.Builder(context, NotificationHelper.Channels.DEFAULT)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(if (isOn) R.string.hotspot_on_title else R.string.hotspot_failed_title, computer))
                .setContentText(context.getString(if (isOn) R.string.hotspot_on_text else R.string.hotspot_failed_text))
                .setAutoCancel(true)
            if (isOn) {
                val off = Intent(context, HotspotReceiver::class.java).setAction(ACTION_OFF)
                notification.addAction(0, context.getString(R.string.hotspot_turn_off), PendingIntent.getBroadcast(context, 0, off, PendingIntent.FLAG_IMMUTABLE))
            }
            try {
                NotificationManagerCompat.from(context).notify(TAG, NOTIFICATION_ID, notification.build())
            } catch (e: SecurityException) {
                Log.w(TAG, "Not allowed to show notifications", e)
            }
        }
    }
}
