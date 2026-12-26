/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.callcontrol

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.session.MediaSessionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.telecom.PhoneAccount
import android.telecom.TelecomManager
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import android.util.Log
import android.view.KeyEvent
import androidx.core.content.getSystemService
import org.kde.kdeconnect.plugins.notifications.NotificationReceiver

/**
 * This phone's calls, by whatever means its version of Android has for them.
 *
 * Every function looks for its call first: by the time a computer asks, the call may be over, and
 * Android would then do something else, or end another one.
 */
@SuppressLint("MissingPermission") // The plugin isn't loaded without them
internal class PhoneCalls(
    private val telephonyManager: TelephonyManager,
    private val telecomManager: TelecomManager,
    private val audioManager: AudioManager,
    private val pressHeadsetButton: () -> Boolean,
) {
    constructor(context: Context) : this(
        telephonyManager = context.getSystemService<TelephonyManager>()!!,
        telecomManager = context.getSystemService<TelecomManager>()!!,
        audioManager = context.getSystemService<AudioManager>()!!,
        pressHeadsetButton = { playHeadset(context) },
    )

    enum class Result(val value: String) {
        DONE("done"),

        /** There's no such call, or not anymore. */
        LATE("late"),

        /** Somebody is talking on this phone, and would be cut off instead. */
        BUSY("busy"),
        FAILED("failed"),
    }

    /** Of all SIM cards together. */
    @Suppress("DEPRECATION")
    private val callState: Int
        get() = telephonyManager.callState

    /** Of two calls, Android ends the one that somebody talks on, and not the one that rings. */
    private val isTalking: Boolean
        get() = when (audioManager.mode) {
            AudioManager.MODE_IN_CALL -> !isLeftOver
            AudioManager.MODE_IN_COMMUNICATION -> true
            else -> false
        }

    private var stateBefore: Int? = null

    /**
     * When a call comes in while the last one's hang-up tone still plays, Android 11 stays in the
     * sound mode of a call for as long as it rings, with nobody talking.
     */
    private var isLeftOver = false

    /**
     * To be called whenever any SIM card's state changes. Only a phone that was seen without any
     * call, and was in that mode from the moment it rang, has it left over.
     */
    fun stateChanged() {
        val state = callState
        if (state == stateBefore) return
        isLeftOver = state == TelephonyManager.CALL_STATE_RINGING && stateBefore == TelephonyManager.CALL_STATE_IDLE &&
            audioManager.mode == AudioManager.MODE_IN_CALL
        stateBefore = state
    }

    fun answer(): Result {
        if (callState != TelephonyManager.CALL_STATE_RINGING) return Result.LATE
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return if (pressHeadsetButton()) Result.DONE else Result.FAILED
        }
        @Suppress("DEPRECATION") // Its replacement is only for the phone's dialer
        telecomManager.acceptRingingCall()
        return Result.DONE
    }

    fun decline(): Result = when {
        callState != TelephonyManager.CALL_STATE_RINGING -> Result.LATE
        isTalking -> Result.BUSY
        else -> endCall()
    }

    fun hangUp(): Result = if (callState == TelephonyManager.CALL_STATE_OFFHOOK) endCall() else Result.LATE

    /**
     * Codes like *21# change the phone's settings instead of calling somebody, and an emergency
     * number isn't for a click on a computer. Both can still be dialled on the phone.
     */
    fun call(number: String): Result {
        if (!PhoneNumberUtils.isGlobalPhoneNumber(number) || isEmergencyNumber(number)) return Result.FAILED
        if (callState != TelephonyManager.CALL_STATE_IDLE) return Result.BUSY
        telecomManager.placeCall(Uri.fromParts(PhoneAccount.SCHEME_TEL, number, null), Bundle())
        return Result.DONE
    }

    private fun isEmergencyNumber(number: String): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            telephonyManager.isEmergencyNumber(number)
        } else {
            @Suppress("DEPRECATION")
            PhoneNumberUtils.isEmergencyNumber(number)
        }

    private fun endCall(): Result {
        val hasEnded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            @Suppress("DEPRECATION") // Its replacement is only for the phone's dialer
            telecomManager.endCall()
        } else {
            endCallBeforeAndroid9()
        }
        return if (hasEnded) Result.DONE else Result.FAILED
    }

    /** Android had this all along, but didn't offer it to apps yet. */
    @SuppressLint("DiscouragedPrivateApi", "PrivateApi")
    private fun endCallBeforeAndroid9(): Boolean = try {
        val getInterface = TelephonyManager::class.java.getDeclaredMethod("getITelephony").apply { isAccessible = true }
        val telephony = getInterface.invoke(telephonyManager)!!
        Class.forName("com.android.internal.telephony.ITelephony").getMethod("endCall").invoke(telephony) as Boolean
    } catch (e: ReflectiveOperationException) {
        Log.w(TAG, "This phone doesn't let apps end calls", e)
        false
    }

    companion object {
        private const val TAG = "CallControl"

        /** Those that Android knows, as one it doesn't know counts as denied. */
        val PERMISSIONS: Array<String> = listOfNotNull(
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.CALL_PHONE,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Manifest.permission.ANSWER_PHONE_CALLS else null,
        ).toTypedArray()

        /**
         * Before Android 8, a call can be answered with a headset, but not by an app. The access to
         * notifications also allows for pressing the button that a headset has.
         */
        private fun playHeadset(context: Context): Boolean = try {
            val sessions = context.getSystemService<MediaSessionManager>()!!
                .getActiveSessions(ComponentName(context, NotificationReceiver::class.java))
            val calls = sessions.firstOrNull { it.packageName == "com.android.server.telecom" }
            calls != null && listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).all { action ->
                calls.dispatchMediaButtonEvent(KeyEvent(action, KeyEvent.KEYCODE_HEADSETHOOK))
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Can't answer without access to the notifications", e)
            false
        }
    }
}
