/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.quicktiles

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import android.database.ContentObserver
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.LocationManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.service.notification.NotificationListenerService
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import org.kde.kdeconnect.plugins.hotspot.Hotspot
import org.kde.kdeconnect.plugins.notifications.NotificationReceiver

/**
 * The switches of the quick settings. Android tells every app how they are, and when that changes.
 * The flashlight is for any app to switch, and the others for whoever has adb's rights.
 */
internal class PhoneTiles(private val context: Context) {

    private val handler = Handler(Looper.getMainLooper())
    private var onChange: (() -> Unit)? = null
    private val hotspot by lazy { Hotspot.of(context) }

    // How they are

    /** Without those that this phone doesn't have, or that adb can't switch in its version of Android. */
    fun states(): Map<String, Boolean> {
        val sdk = Build.VERSION.SDK_INT
        val states = linkedMapOf<String, Boolean>()
        fun tell(tile: String, read: () -> Boolean?) {
            try {
                read()?.let { states[tile] = it }
            } catch (e: RuntimeException) {
                Log.w(TAG, "Couldn't look at $tile", e)
            }
        }
        if (light != null) tell(FLASHLIGHT) { isLit }
        if (sdk >= Build.VERSION_CODES.O) tell("data", ::isDataOn)
        tell("rotate") { Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) != 0 }
        tell("nfc") { NfcAdapter.getDefaultAdapter(context)?.isEnabled }
        if (sdk >= Build.VERSION_CODES.Q) {
            tell(DND) {
                context.getSystemService<NotificationManager>()?.currentInterruptionFilter
                    ?.takeIf { it != NotificationManager.INTERRUPTION_FILTER_UNKNOWN }
                    ?.let { it != NotificationManager.INTERRUPTION_FILTER_ALL }
            }
            tell("saver") { context.getSystemService<PowerManager>()?.isPowerSaveMode }
            tell("location") { context.getSystemService<LocationManager>()?.isLocationEnabled }
            tell("dark", ::isDark)
        }
        if (sdk >= Build.VERSION_CODES.R) {
            if (has(PackageManager.FEATURE_WIFI)) tell("wifi") { context.getSystemService<WifiManager>()?.isWifiEnabled }
            if (has(PackageManager.FEATURE_WIFI)) tell(HOTSPOT) { Hotspot.isOn(context) }
            tell("airplane") { global(Settings.Global.AIRPLANE_MODE_ON) }
        }
        if (sdk >= Build.VERSION_CODES.TIRAMISU && has(PackageManager.FEATURE_BLUETOOTH)) {
            tell("bluetooth") { global(Settings.Global.BLUETOOTH_ON) }
        }
        return states
    }

    private fun has(feature: String) = context.packageManager.hasSystemFeature(feature)

    private fun global(name: String) = Settings.Global.getInt(context.contentResolver, name, 0) != 0

    /** Of the SIM card that is used for it. */
    @SuppressLint("MissingPermission", "NewApi") // It has the one to look at the network, which will do
    private fun isDataOn(): Boolean? {
        if (!has(PackageManager.FEATURE_TELEPHONY)) return null
        val card = SubscriptionManager.getDefaultDataSubscriptionId()
        if (card == SubscriptionManager.INVALID_SUBSCRIPTION_ID) return null
        return context.getSystemService<TelephonyManager>()?.createForSubscriptionId(card)?.isDataEnabled
    }

    private fun isDark(): Boolean = when (context.getSystemService<UiModeManager>()?.nightMode) {
        UiModeManager.MODE_NIGHT_YES -> true
        UiModeManager.MODE_NIGHT_NO -> false
        // It follows the time of day. The app itself may look different.
        else -> Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    }

    // When they change

    private val received = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = changed()
    }

    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) = changed()
    }

    private val configured = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) = changed()

        @Deprecated("Deprecated in Java")
        override fun onLowMemory() = Unit
    }

    private fun changed() {
        onChange?.invoke()
    }

    /** Calls [onChange] on the main thread for each, and sometimes for nothing. */
    fun follow(onChange: () -> Unit) {
        if (this.onChange != null) return
        this.onChange = onChange
        val filter = IntentFilter().apply {
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(Hotspot.ACTION_CHANGED)
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
            addAction(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED)
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(LocationManager.MODE_CHANGED_ACTION)
            addAction(TelephonyManager.ACTION_PHONE_STATE_CHANGED)
        }
        // Only Android itself may send these.
        ContextCompat.registerReceiver(context, received, filter, ContextCompat.RECEIVER_EXPORTED)
        val card = SubscriptionManager.getDefaultDataSubscriptionId()
        val settings: List<Uri> = listOf(
            Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION),
            Settings.Global.getUriFor(Settings.Global.BLUETOOTH_ON),
            Settings.Global.getUriFor("mobile_data"),
            // Phones for more than one SIM card have a setting for each.
            Settings.Global.getUriFor("mobile_data$card"),
        )
        settings.forEach { context.contentResolver.registerContentObserver(it, false, observer) }
        context.registerComponentCallbacks(configured)
        if (light != null) cameras?.registerTorchCallback(torch, handler)
    }

    fun stop() {
        if (onChange == null) return
        onChange = null
        context.unregisterReceiver(received)
        context.contentResolver.unregisterContentObserver(observer)
        context.unregisterComponentCallbacks(configured)
        cameras?.unregisterTorchCallback(torch)
    }

    // The flashlight

    private val cameras: CameraManager? = context.getSystemService()

    @Volatile
    private var isLit = false

    private val torch = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId != light) return
            isLit = enabled
            changed()
        }

        override fun onTorchModeUnavailable(cameraId: String) = onTorchModeChanged(cameraId, false)
    }

    /** The first camera at the back that has one, or else any. */
    private val light: String? by lazy {
        try {
            val all = cameras?.cameraIdList.orEmpty().associateWith { cameras!!.getCameraCharacteristics(it) }
                .filterValues { it.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            all.entries.firstOrNull { it.value.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }?.key
                ?: all.keys.firstOrNull()
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't look for a flashlight", e)
            null
        }
    }

    /** It stays on for as long as the app runs, or until somebody turns it off. */
    private fun shine(isOn: Boolean): Boolean = try {
        cameras!!.setTorchMode(light!!, isOn)
        true
    } catch (e: CameraAccessException) {
        Log.w(TAG, "The camera is in use", e)
        false
    }

    // Switching them

    /**
     * Returns once it's done, or didn't work. [run] runs a command with adb's rights, and returns its
     * status. Without it there's only the flashlight, and Do Not Disturb.
     */
    fun set(tile: String, isOn: Boolean, run: ((String) -> Int)?): Boolean {
        if (tile == FLASHLIGHT) return light != null && shine(isOn)
        // No command does this one in every version.
        if (tile == HOTSPOT) return run != null && hotspot.set(isOn) && becomes(tile, isOn)
        val ways = commands(tile, isOn, Build.VERSION.SDK_INT)
        // Radios may miss it while they're busy with another change.
        if (run != null && ways.isNotEmpty() && (ways + ways.last()).any { command -> run(command) == 0 && becomes(tile, isOn) }) return true
        return tile == DND && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && listen(isOn) && becomes(tile, isOn)
    }

    /** Whoever may read the notifications may also ask for quiet. */
    private fun listen(isOn: Boolean): Boolean {
        if (!NotificationReceiver.hasReadNotificationsPermission(context)) return false
        NotificationReceiver.RunCommand(context) { service ->
            try {
                service.requestInterruptionFilter(
                    if (isOn) NotificationListenerService.INTERRUPTION_FILTER_PRIORITY else NotificationListenerService.INTERRUPTION_FILTER_ALL
                )
            } catch (e: RuntimeException) {
                Log.w(TAG, "Not connected to the notifications", e)
            }
        }
        return true
    }

    private fun becomes(tile: String, isOn: Boolean): Boolean {
        repeat(CHECKS) {
            if (states()[tile] == isOn) return true
            Thread.sleep(CHECK_MILLIS)
        }
        return false
    }

    companion object {
        private const val TAG = "PhoneTiles"
        private const val CHECK_MILLIS = 50L
        private const val CHECKS = 80

        const val FLASHLIGHT = "flashlight"
        const val DND = "dnd"
        const val HOTSPOT = "hotspot"

        /**
         * The quickest first. "svc" and "settings" exist everywhere, but the former starts a Java
         * program of its own each time.
         */
        fun commands(tile: String, isOn: Boolean, sdk: Int): List<String> {
            fun either(on: String, off: String) = if (isOn) on else off
            val enable = either("enable", "disable")
            return when (tile) {
                "wifi" -> listOf("cmd wifi set-wifi-enabled ${enable}d", "svc wifi $enable")
                "data" -> listOf("cmd phone data $enable", "svc data $enable")
                "bluetooth" -> listOf("cmd bluetooth_manager $enable")
                "nfc" -> listOf("svc nfc $enable")
                "airplane" -> listOf("cmd connectivity airplane-mode $enable")
                DND -> listOf("cmd notification set_dnd ${either("priority", "off")}")
                "dark" -> listOf("cmd uimode night ${either("yes", "no")}")
                "rotate" -> listOf("settings put system accelerometer_rotation ${either("1", "0")}")
                "saver" -> listOf("cmd power set-mode ${either("1", "0")}")
                "location" ->
                    if (sdk >= Build.VERSION_CODES.S) listOf("cmd location set-location-enabled $isOn")
                    else listOf("settings put secure location_mode ${either("3", "0")}")
                else -> emptyList()
            }
        }
    }
}
