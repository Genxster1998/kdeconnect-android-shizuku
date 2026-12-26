/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.lockdevice

import android.os.Handler
import android.os.Looper
import androidx.annotation.VisibleForTesting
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

    override fun onCreate() {
        Shizuku.addBinderReceivedListener(shizukuCame)
        Shizuku.addBinderDeadListener(shizukuWent)
        sendState()
    }

    override fun onDestroy() {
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
        device.sendPacket(np)
    }

    override val supportedPacketTypes: Array<String> = arrayOf(PACKET_TYPE_LOCK_REQUEST)

    override val outgoingPacketTypes: Array<String> = arrayOf(PACKET_TYPE_LOCK)

    companion object {
        private const val LOCK_SCREEN_MILLIS = 250L
        private const val LOCK_SCREEN_CHECKS = 40

        /** Either { "requestLocked": true }, to be told the state, or { "setLocked": true }. */
        const val PACKET_TYPE_LOCK_REQUEST = "kdeconnect.lock.request"

        /**
         * Either the state, { "isLocked": false }, or how a request went, { "lockResult": true }.
         * With the state comes "canLock", which only this app tells: whether a request would work.
         */
        const val PACKET_TYPE_LOCK = "kdeconnect.lock"
    }
}
