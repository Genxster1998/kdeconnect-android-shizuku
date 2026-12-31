/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.bluetoothdoor

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import android.util.Base64
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.annotation.VisibleForTesting
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.content.getSystemService
import org.kde.kdeconnect.BackgroundService
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect.extensions.closeSafe
import org.kde.kdeconnect.plugins.Plugin
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Lets paired computers in over Bluetooth while no network leads to them. The phone's Bluetooth chip sends out a short
 * number about each second, so that the phone can sleep, and only while such a computer isn't connected. Right after it
 * was lost it's sent more often, as the computer may be waiting for it.
 */
internal class BluetoothDoor @VisibleForTesting constructor(private val context: Context) {

    /** What it needs from Bluetooth. */
    interface Radio {
        /** Takes channels from now on, and returns their number. */
        fun open(): Int?

        /** Often for a moment if it's urgent. */
        fun send(beacons: Set<UUID>, channel: Int, isUrgent: Boolean)
        fun close()
    }

    private val kept: SharedPreferences = context.getSharedPreferences("bluetooth_keys", Context.MODE_PRIVATE)
    private var sent: Set<UUID> = emptySet()
    private var away: Set<String> = emptySet()
    private var channel: Int? = null
    private val visits = AtomicInteger()

    @VisibleForTesting
    internal var isWanted: (String) -> Boolean = { id ->
        KdeConnect.getInstance().getDevice(id)?.let { it.isPaired && !it.isReachable && it.isPluginEnabled(Plugin.getPluginKey(BluetoothDoorPlugin::class.java)) } == true
    }

    @VisibleForTesting
    internal var radio: Radio? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Chip() else null

    @VisibleForTesting
    internal var now: () -> Long = System::currentTimeMillis

    /** Why no computer can come in: "old", "missing", "permission" or "off". Null if one can. */
    val obstacle: String?
        get() = when {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q -> "old"
            !context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) -> "missing"
            !permissions.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED } -> "permission"
            context.getSystemService<BluetoothManager>()?.adapter?.isEnabled != true -> "off"
            else -> null
        }

    /** Null for a computer that shan't come in any longer. */
    @Synchronized
    fun set(deviceId: String, key: ByteArray?) {
        val text = key?.takeIf { it.size == BluetoothCode.KEY_LENGTH }?.let { Base64.encodeToString(it, Base64.NO_WRAP) }
        if (kept.getString(deviceId, null) == text) return
        kept.edit { if (text == null) remove(deviceId) else putString(deviceId, text) }
        update()
    }

    private fun code(deviceId: String): BluetoothCode? =
        kept.getString(deviceId, null)?.let { BluetoothCode(Base64.decode(it, Base64.NO_WRAP)) }

    /** Also of those that seem connected still, as this phone may not have noticed yet. */
    internal val codes: List<BluetoothCode>
        get() = kept.all.keys.mapNotNull(::code)

    /** Sends for those that aren't connected. */
    @Synchronized
    fun update(isFresh: Boolean = false) {
        val radio = radio ?: return
        if (isFresh) {
            // Bluetooth forgets it when it's turned off.
            if (sent.isNotEmpty() || channel != null) radio.close()
            sent = emptySet()
            away = emptySet()
            channel = null
        }
        val hour = BluetoothCode.hour(now())
        val nowAway = if (obstacle != null) emptySet() else kept.all.keys.filter(isWanted).take(MOST).toSet()
        val wanted = nowAway.mapNotNull(::code).map { it.beacon(hour) }.toSet()
        if (wanted != sent) {
            if (wanted.isNotEmpty() && channel == null) channel = radio.open()
            channel?.let { radio.send(wanted, it, isUrgent = !away.containsAll(nowAway)) }
            sent = if (channel == null) emptySet() else wanted
        }
        away = nowAway
        if (sent.isEmpty() && channel != null && visits.get() == 0) {
            radio.close()
            channel = null
        }
        setAlarm(sent.isNotEmpty())
    }

    /** The next hour has another number, asleep or not. */
    private fun setAlarm(isOn: Boolean) {
        val alarms = context.getSystemService<AlarmManager>() ?: return
        val intent = Intent(context, BluetoothDoorReceiver::class.java)
        val alarm = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (isOn) alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, (BluetoothCode.hour(now()) + 1) * 3_600_000L, alarm) else alarms.cancel(alarm)
    }

    @SuppressLint("MissingPermission") // `obstacle` looked
    @RequiresApi(Build.VERSION_CODES.Q)
    private inner class Chip : Radio {
        private var server: BluetoothServerSocket? = null
        private val senders = mutableListOf<AdvertiseCallback>()
        private val adapter: BluetoothAdapter? get() = context.getSystemService<BluetoothManager>()?.adapter?.takeIf { it.isEnabled }

        override fun open(): Int? = try {
            // Whoever comes has to know the key, and what goes through is encrypted by itself.
            val server = adapter?.listenUsingInsecureL2capChannel()
            this.server = server
            if (server != null) thread(name = "BluetoothDoor") { welcome(server) }
            server?.psm
        } catch (e: IOException) {
            Log.w(TAG, "Bluetooth takes no channels", e)
            null
        } catch (e: RuntimeException) {
            Log.w(TAG, "Bluetooth takes no channels", e)
            null
        }

        private fun welcome(server: BluetoothServerSocket) {
            while (true) {
                val socket = try {
                    server.accept()
                } catch (_: IOException) {
                    return
                }
                visits.incrementAndGet()
                thread(name = "BluetoothVisit") {
                    try {
                        BluetoothVisit(socket.inputStream, socket.outputStream, socket, { codes }, { BackgroundService.instance?.packetPort }).run()
                    } finally {
                        visits.decrementAndGet()
                        update()
                    }
                }
            }
        }

        override fun send(beacons: Set<UUID>, channel: Int, isUrgent: Boolean) {
            val sender = adapter?.bluetoothLeAdvertiser ?: return
            try {
                senders.forEach(sender::stopAdvertising)
                senders.clear()
                val slowly = AdvertiseSettings.Builder().setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_POWER)
                    .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM).setConnectable(true).build()
                // The chip ends it by itself.
                val often = AdvertiseSettings.Builder().setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                    .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH).setConnectable(true).setTimeout(URGENT_MILLIS).build()
                for ((beacon, settings) in beacons.map(::ParcelUuid).flatMap { if (isUrgent) listOf(it to often, it to slowly) else listOf(it to slowly) }) {
                    val callback = object : AdvertiseCallback() {
                        override fun onStartFailure(errorCode: Int) {
                            Log.w(TAG, "Bluetooth doesn't send: $errorCode")
                        }
                    }
                    senders += callback
                    sender.startAdvertising(
                        settings, AdvertiseData.Builder().addServiceUuid(beacon).build(),
                        AdvertiseData.Builder().addServiceData(beacon, byteArrayOf(channel.toByte())).build(), callback
                    )
                }
            } catch (e: RuntimeException) {
                Log.w(TAG, "Couldn't send", e)
            }
        }

        override fun close() {
            send(emptySet(), 0, isUrgent = false)
            server?.closeSafe()
            server = null
        }
    }

    /** For as long as the app runs. */
    fun start() {
        KdeConnect.getInstance().addDeviceListChangedCallback("BluetoothDoor") { update() }
        val changed = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0)) {
                    BluetoothAdapter.STATE_ON, BluetoothAdapter.STATE_OFF -> update(isFresh = true)
                }
            }
        }
        ContextCompat.registerReceiver(context, changed, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED)
        update(isFresh = true)
    }

    companion object {
        private const val TAG = "BluetoothDoor"

        private const val URGENT_MILLIS = 30_000

        /** Bluetooth chips send only a few at once. */
        private const val MOST = 3

        val permissions: Array<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
        } else {
            emptyArray()
        }

        @SuppressLint("StaticFieldLeak") // The application's context lives as long as the app
        private var instance: BluetoothDoor? = null

        @Synchronized
        fun instance(context: Context): BluetoothDoor = instance ?: BluetoothDoor(context.applicationContext).also { instance = it }
    }
}

/** An hour has passed. */
class BluetoothDoorReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = BluetoothDoor.instance(context).update()
}
