package org.kde.kdeconnect.plugins.callcontrol

import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.kde.kdeconnect.plugins.callcontrol.PhoneCalls.Result
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PhoneCallsTest {

    private lateinit var telephony: TelephonyManager
    private lateinit var telecom: TelecomManager
    private lateinit var audio: AudioManager
    private lateinit var calls: PhoneCalls

    @Before
    fun setup() {
        telephony = mockk {
            every { isEmergencyNumber(any()) } answers { firstArg<String>() == "112" }
        }
        telecom = mockk {
            justRun { acceptRingingCall() }
            justRun { placeCall(any(), any()) }
            every { endCall() } returns true
        }
        audio = mockk()
        calls = PhoneCalls(telephony, telecom, audio) { error("Only old phones need a headset") }
        phoneIs(TelephonyManager.CALL_STATE_IDLE, AudioManager.MODE_NORMAL)
    }

    private fun phoneIs(state: Int, mode: Int) {
        every { telephony.callState } returns state
        every { audio.mode } returns mode
    }

    @Test
    fun answersOnlyWhileItRings() {
        assertEquals(Result.LATE, calls.answer())
        phoneIs(TelephonyManager.CALL_STATE_OFFHOOK, AudioManager.MODE_IN_CALL)
        assertEquals(Result.LATE, calls.answer())
        verify(exactly = 0) { telecom.acceptRingingCall() }

        phoneIs(TelephonyManager.CALL_STATE_RINGING, AudioManager.MODE_RINGTONE)
        assertEquals(Result.DONE, calls.answer())
        verify(exactly = 1) { telecom.acceptRingingCall() }
    }

    @Test
    fun declinesOnlyWhatRings() {
        assertEquals(Result.LATE, calls.decline())
        phoneIs(TelephonyManager.CALL_STATE_OFFHOOK, AudioManager.MODE_IN_CALL)
        assertEquals(Result.LATE, calls.decline())
        // A second call rings while somebody talks. Android would end the first one.
        phoneIs(TelephonyManager.CALL_STATE_RINGING, AudioManager.MODE_IN_CALL)
        assertEquals(Result.BUSY, calls.decline())
        phoneIs(TelephonyManager.CALL_STATE_RINGING, AudioManager.MODE_IN_COMMUNICATION)
        assertEquals(Result.BUSY, calls.decline())
        verify(exactly = 0) { telecom.endCall() }

        phoneIs(TelephonyManager.CALL_STATE_RINGING, AudioManager.MODE_RINGTONE)
        assertEquals(Result.DONE, calls.decline())
        verify(exactly = 1) { telecom.endCall() }
    }

    private fun phoneBecomes(state: Int, mode: Int) {
        phoneIs(state, mode)
        calls.stateChanged()
    }

    @Test
    fun declinesWhatRingsDuringTheHangUpTone() {
        phoneBecomes(TelephonyManager.CALL_STATE_OFFHOOK, AudioManager.MODE_IN_CALL)
        phoneBecomes(TelephonyManager.CALL_STATE_IDLE, AudioManager.MODE_IN_CALL)
        phoneBecomes(TelephonyManager.CALL_STATE_RINGING, AudioManager.MODE_IN_CALL)
        // Android tells it more than once.
        calls.stateChanged()
        assertEquals(Result.DONE, calls.decline())
    }

    @Test
    fun neverCutsOffWhoeverTalks() {
        // A second call, which goes away and comes back.
        phoneBecomes(TelephonyManager.CALL_STATE_IDLE, AudioManager.MODE_NORMAL)
        phoneBecomes(TelephonyManager.CALL_STATE_OFFHOOK, AudioManager.MODE_IN_CALL)
        repeat(2) {
            phoneBecomes(TelephonyManager.CALL_STATE_RINGING, AudioManager.MODE_IN_CALL)
            assertEquals(Result.BUSY, calls.decline())
            phoneBecomes(TelephonyManager.CALL_STATE_OFFHOOK, AudioManager.MODE_IN_CALL)
        }
        // Two at once on two SIM cards, one of them answered.
        phoneBecomes(TelephonyManager.CALL_STATE_IDLE, AudioManager.MODE_NORMAL)
        phoneBecomes(TelephonyManager.CALL_STATE_RINGING, AudioManager.MODE_RINGTONE)
        phoneBecomes(TelephonyManager.CALL_STATE_RINGING, AudioManager.MODE_IN_CALL)
        assertEquals(Result.BUSY, calls.decline())
        // A call over the internet has a mode of its own.
        phoneBecomes(TelephonyManager.CALL_STATE_IDLE, AudioManager.MODE_IN_COMMUNICATION)
        phoneBecomes(TelephonyManager.CALL_STATE_RINGING, AudioManager.MODE_IN_COMMUNICATION)
        assertEquals(Result.BUSY, calls.decline())
        verify(exactly = 0) { telecom.endCall() }
    }

    @Test
    fun hangsUpOnlyWhileSomebodyTalks() {
        assertEquals(Result.LATE, calls.hangUp())
        phoneIs(TelephonyManager.CALL_STATE_RINGING, AudioManager.MODE_RINGTONE)
        assertEquals(Result.LATE, calls.hangUp())
        verify(exactly = 0) { telecom.endCall() }

        phoneIs(TelephonyManager.CALL_STATE_OFFHOOK, AudioManager.MODE_IN_CALL)
        assertEquals(Result.DONE, calls.hangUp())
        every { telecom.endCall() } returns false
        assertEquals(Result.FAILED, calls.hangUp())
    }

    @Test
    fun callsNumbersOnly() {
        for (number in listOf("*21#", "##002#", "+14155550134,,1", "", "tel:123", "Maya", "112")) {
            assertEquals(number, Result.FAILED, calls.call(number))
        }
        verify(exactly = 0) { telecom.placeCall(any(), any()) }

        val called = slot<Uri>()
        justRun { telecom.placeCall(capture(called), any<Bundle>()) }
        assertEquals(Result.DONE, calls.call("+14155550134"))
        assertEquals("+14155550134", called.captured.schemeSpecificPart)
        assertEquals("tel", called.captured.scheme)

        phoneIs(TelephonyManager.CALL_STATE_OFFHOOK, AudioManager.MODE_IN_CALL)
        assertEquals(Result.BUSY, calls.call("+14155550134"))
    }
}
