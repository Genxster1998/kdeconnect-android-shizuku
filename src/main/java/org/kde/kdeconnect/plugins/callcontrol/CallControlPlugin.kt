/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.callcontrol

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.telephony.TelephonyManager
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.content.ContextCompat
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect.plugins.PluginFactory.LoadablePlugin
import org.kde.kdeconnect_tp.R

/**
 * Lets a computer answer, decline and end this phone's calls, and place new ones. The conversation
 * itself stays on the phone. That a call comes in is still told by the TelephonyPlugin.
 */
@LoadablePlugin
class CallControlPlugin : Plugin() {

    @VisibleForTesting
    internal var calls: PhoneCalls? = null
        get() = field ?: PhoneCalls(context).also { field = it }

    override val displayName: String
        get() = context.getString(R.string.pref_plugin_callcontrol)

    override val description: String
        get() = context.getString(R.string.pref_plugin_callcontrol_desc)

    override val isCompatible: Boolean
        get() = context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY) && super.isCompatible

    // Without the permissions the plugin isn't loaded, so this tells the computer when it can count on it.
    override fun onCreate() {
        lookAtCalls()
        // Only Android itself can send this.
        ContextCompat.registerReceiver(context, stateReceiver, IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED)
        isListening = true
        tellWhetherPossible(true)
    }

    private var isListening = false

    private val stateReceiver = object : BroadcastReceiver() {
        // What it says is only about one SIM card.
        override fun onReceive(context: Context, intent: Intent) = lookAtCalls()
    }

    private fun lookAtCalls() {
        try {
            calls?.stateChanged()
        } catch (e: RuntimeException) {
            Log.w("CallControlPlugin", "Couldn't look at the calls", e)
        }
    }

    override fun onDestroy() {
        if (isListening) context.unregisterReceiver(stateReceiver)
        isListening = false
        if (device.isReachable) tellWhetherPossible(false)
    }

    private fun tellWhetherPossible(isPossible: Boolean) {
        val np = NetworkPacket(PACKET_TYPE_CALLCONTROL)
        np["canControl"] = isPossible
        device.sendPacket(np)
    }

    override fun onPacketReceived(np: NetworkPacket): Boolean {
        if (np.type != PACKET_TYPE_CALLCONTROL_REQUEST) return false

        val action = np.getString("action")
        val result = try {
            perform(action, np.getString("phoneNumber"))
        } catch (e: RuntimeException) {
            // Phones have their own ideas of who may do this.
            Log.w("CallControlPlugin", "Couldn't $action", e)
            PhoneCalls.Result.FAILED
        }

        val answer = NetworkPacket(PACKET_TYPE_CALLCONTROL)
        answer["requestId"] = np.getString("requestId")
        answer["result"] = result.value
        device.sendPacket(answer)
        return true
    }

    private fun perform(action: String, phoneNumber: String): PhoneCalls.Result {
        val calls = calls!!
        return when (action) {
            "answer" -> calls.answer()
            "decline" -> calls.decline()
            "hangUp" -> calls.hangUp()
            "call" -> calls.call(phoneNumber)
            else -> PhoneCalls.Result.FAILED
        }
    }

    override val permissionExplanation: Int = R.string.callcontrol_permission_explanation

    override val requiredPermissions: Array<String> = PhoneCalls.PERMISSIONS

    override val supportedPacketTypes: Array<String> = arrayOf(PACKET_TYPE_CALLCONTROL_REQUEST)

    override val outgoingPacketTypes: Array<String> = arrayOf(PACKET_TYPE_CALLCONTROL)

    companion object {
        /**
         * Asks for something to be done with a call:
         * {
         * "requestId": "whatever the computer wants to find in the answer",
         * "action": "answer", "decline", "hangUp" or "call",
         * "phoneNumber": "+14155550134", for "call" only
         * }
         */
        const val PACKET_TYPE_CALLCONTROL_REQUEST = "kdeconnect.callcontrol.request"

        /**
         * Either tells whether calls can be controlled, once connected and when that changes:
         * { "canControl": true }
         *
         * Or answers a request:
         * { "requestId": "…", "result": "done", "late", "busy" or "failed" }
         */
        const val PACKET_TYPE_CALLCONTROL = "kdeconnect.callcontrol"
    }
}
