/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.lockdevice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import androidx.annotation.VisibleForTesting
import androidx.core.content.ContextCompat
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect.plugins.PluginFactory.LoadablePlugin
import org.kde.kdeconnect_tp.R
import rikka.shizuku.Shizuku

/**
 * Lets a computer lock this device, with the packets that KDE Connect's desktop app has for it.
 * Unlocking is left to the owner.
 */
@LoadablePlugin
class LockDevicePlugin : Plugin() {

    @VisibleForTesting
    internal var phoneLock: PhoneLock? = null
        get() = field ?: PhoneLock(context).also { field = it }

    private val handler = Handler(Looper.getMainLooper())

    // Shizuku may come and go while a computer is connected.
    private val shizukuCame = Shizuku.OnBinderReceivedListener(::sendState)
    private val shizukuWent = Shizuku.OnBinderDeadListener(::sendState)

    override val displayName: String
        get() = context.getString(R.string.pref_plugin_lockdevice)

    override val description: String
        get() = context.getString(R.string.pref_plugin_lockdevice_desc)

    private val screenChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            sendState()
            // It often locks only a while after its screen has turned off.
            handler.removeCallbacks(lookAgain)
            if (intent.action == Intent.ACTION_SCREEN_OFF) handler.postDelayed(lookAgain, LOCKED_LATER_MILLIS)
        }
    }

    private val lookAgain = Runnable(::sendState)

    override fun onCreate() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        // Only Android itself may send these.
        ContextCompat.registerReceiver(context, screenChanged, filter, ContextCompat.RECEIVER_EXPORTED)
        Shizuku.addBinderReceivedListener(shizukuCame)
        Shizuku.addBinderDeadListener(shizukuWent)
        sendState()
    }

    override fun onDestroy() {
        try {
            context.unregisterReceiver(screenChanged)
        } catch (_: IllegalArgumentException) {
            // onCreate didn't get that far.
        }
        Shizuku.removeBinderReceivedListener(shizukuCame)
        Shizuku.removeBinderDeadListener(shizukuWent)
        handler.removeCallbacksAndMessages(null)
    }

    override fun onPacketReceived(np: NetworkPacket): Boolean {
        if (np.type != PACKET_TYPE_LOCK_REQUEST) return false

        if (np.getBoolean("setLocked")) {
            phoneLock!!.lock { isDone ->
                val result = NetworkPacket(PACKET_TYPE_LOCK)
                result["lockResult"] = isDone
                device.sendPacket(result)
                if (isDone) sendStateOnceLocked(LOCK_SCREEN_CHECKS) else sendState()
            }
        } else {
            sendState()
        }
        return true
    }

    /** The lock screen needs a moment to come up, and several seconds on some devices. */
    private fun sendStateOnceLocked(checks: Int) {
        if (checks == 0 || phoneLock!!.isLocked) return sendState()
        handler.postDelayed({ sendStateOnceLocked(checks - 1) }, LOCK_SCREEN_MILLIS)
    }

    private fun sendState() {
        val lock = phoneLock!!
        val np = NetworkPacket(PACKET_TYPE_LOCK)
        np["isLocked"] = lock.isLocked
        np["canLock"] = lock.isPossible
        np["isAwake"] = lock.isAwake
        device.sendPacket(np)
    }

    override val supportedPacketTypes: Array<String> = arrayOf(PACKET_TYPE_LOCK_REQUEST)

    override val outgoingPacketTypes: Array<String> = arrayOf(PACKET_TYPE_LOCK)

    companion object {
        private const val LOCK_SCREEN_MILLIS = 250L
        private const val LOCK_SCREEN_CHECKS = 40
        private const val LOCKED_LATER_MILLIS = 6000L

        /** Either { "requestLocked": true }, to be told the state, or { "setLocked": true }. */
        const val PACKET_TYPE_LOCK_REQUEST = "kdeconnect.lock.request"

        /**
         * Either the state, { "isLocked": false }, or how a request went, { "lockResult": true }.
         * With the state come two that only this app tells: "canLock", whether a request would work, and
         * "isAwake", whether the screen is on. The state is told again whenever it changes.
         */
        const val PACKET_TYPE_LOCK = "kdeconnect.lock"
    }
}
