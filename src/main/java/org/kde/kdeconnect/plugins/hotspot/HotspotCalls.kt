/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.hotspot

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.content.getSystemService
import org.kde.kdeconnect.KdeConnect
import java.util.UUID

/**
 * What a paired computer sends out over Bluetooth when it needs the hotspot: a number that both
 * agreed on over their encrypted connection, and that counts once. Whoever hears it can't use it
 * again, or tell whose it is.
 *
 * The phone's Bluetooth chip listens for just these, so that the phone can sleep, and only while such
 * a computer isn't connected.
 */
internal class HotspotCalls @VisibleForTesting constructor(private val context: Context) {

    private val kept: SharedPreferences = context.getSharedPreferences("hotspot_calls", Context.MODE_PRIVATE)
    private var heard: Set<UUID> = emptySet()

    @VisibleForTesting
    internal var isConnected: (String) -> Boolean = { KdeConnect.getInstance().getDevice(it)?.isReachable == true }

    @VisibleForTesting
    internal var listen: (Set<UUID>) -> Boolean = ::scan

    @Synchronized
    fun set(deviceId: String, calls: Set<String>) {
        val good = calls.filter { parse(it) != null }.take(MOST).toSet()
        if (good == calls(deviceId)) return
        kept.edit { if (good.isEmpty()) remove(deviceId) else putStringSet(deviceId, good) }
        update()
    }

    private fun calls(deviceId: String): Set<String> = kept.getStringSet(deviceId, null).orEmpty()

    /** Whose it was, and it's used up with that. Null if it's nobody's. */
    @Synchronized
    fun take(call: UUID): String? {
        val deviceId = kept.all.keys.firstOrNull { id -> calls(id).any { parse(it) == call } } ?: return null
        kept.edit(commit = true) { putStringSet(deviceId, calls(deviceId).filterTo(mutableSetOf()) { parse(it) != call }) }
        update()
        return deviceId
    }

    val canListen: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && permissions.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED } &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)

    /** Listens for those of computers that aren't connected. */
    @Synchronized
    fun update(isFresh: Boolean = false) {
        val wanted = kept.all.keys.filterNot(isConnected).flatMap(::calls).mapNotNull(::parse).toSet()
        // Bluetooth forgets it when it's turned off.
        if (isFresh) heard = emptySet()
        if (wanted == heard || !canListen) return
        heard = if (listen(wanted)) wanted else emptySet()
    }

    private val calling: PendingIntent by lazy {
        val intent = Intent(context, HotspotReceiver::class.java).setAction(HotspotReceiver.ACTION_CALL)
        // Android adds what it heard.
        val changeable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or changeable)
    }

    @SuppressLint("MissingPermission") // canListen looked
    private fun scan(calls: Set<UUID>): Boolean = try {
        val scanner = context.getSystemService<BluetoothManager>()?.adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner
        scanner?.stopScan(calling)
        if (calls.isNotEmpty() && scanner != null) {
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build()
            val result = scanner.startScan(calls.map { ScanFilter.Builder().setServiceUuid(ParcelUuid(it)).build() }, settings, calling)
            if (result != 0) Log.w(TAG, "Bluetooth doesn't listen: $result")
            result == 0
        } else scanner != null
    } catch (e: RuntimeException) {
        Log.w(TAG, "Couldn't listen", e)
        false
    }

    /** For as long as the app runs. */
    fun start() {
        KdeConnect.getInstance().addDeviceListChangedCallback("HotspotCalls") { update() }
        val changed = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0) == BluetoothAdapter.STATE_ON) update(isFresh = true)
            }
        }
        ContextCompat.registerReceiver(context, changed, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED)
        update(isFresh = true)
    }

    companion object {
        private const val TAG = "HotspotCalls"

        /** Bluetooth chips listen for about that many at once. */
        private const val MOST = 4

        val permissions: Array<String> =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT) else emptyArray()

        @VisibleForTesting
        internal fun parse(call: String): UUID? = try {
            UUID.fromString(call)
        } catch (_: IllegalArgumentException) {
            null
        }

        @SuppressLint("StaticFieldLeak") // The application's context lives as long as the app
        private var instance: HotspotCalls? = null

        @Synchronized
        fun instance(context: Context): HotspotCalls = instance ?: HotspotCalls(context.applicationContext).also { instance = it }
    }
}
