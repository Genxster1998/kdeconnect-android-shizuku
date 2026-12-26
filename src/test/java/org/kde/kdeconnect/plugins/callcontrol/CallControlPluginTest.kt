package org.kde.kdeconnect.plugins.callcontrol

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.kde.kdeconnect.Device
import org.kde.kdeconnect.NetworkPacket

@RunWith(AndroidJUnit4::class)
class CallControlPluginTest {

    private val sent = mutableListOf<NetworkPacket>()
    private lateinit var calls: PhoneCalls
    private lateinit var device: Device
    private lateinit var plugin: CallControlPlugin

    @Before
    fun setup() {
        sent.clear()
        device = mockk {
            every { sendPacket(any()) } answers { sent += firstArg<NetworkPacket>() }
            every { isReachable } returns true
        }
        calls = mockk {
            every { answer() } returns PhoneCalls.Result.DONE
            every { decline() } returns PhoneCalls.Result.BUSY
            every { hangUp() } returns PhoneCalls.Result.LATE
            every { call(any()) } returns PhoneCalls.Result.DONE
            justRun { stateChanged() }
        }
        plugin = CallControlPlugin()
        plugin.setContext(ApplicationProvider.getApplicationContext<Application>(), device)
        plugin.calls = calls
    }

    private fun ask(action: String, phoneNumber: String? = null): String {
        val request = NetworkPacket(CallControlPlugin.PACKET_TYPE_CALLCONTROL_REQUEST)
        request["requestId"] = "id of $action"
        request["action"] = action
        if (phoneNumber != null) request["phoneNumber"] = phoneNumber
        sent.clear()
        assertTrue(plugin.onPacketReceived(request))

        val answer = sent.single()
        assertEquals(CallControlPlugin.PACKET_TYPE_CALLCONTROL, answer.type)
        assertEquals("id of $action", answer.getString("requestId"))
        assertFalse("canControl" in answer)
        return answer.getString("result")
    }

    @Test
    fun tellsWhenItCanBeUsed() {
        plugin.onCreate()
        plugin.onDestroy()
        assertEquals(listOf("true", "false"), sent.map { it.getString("canControl") })

        // Nobody is there to be told.
        every { device.isReachable } returns false
        plugin.onDestroy()
        assertEquals(2, sent.size)
    }

    @Test
    fun answersEveryRequest() {
        assertEquals("done", ask("answer"))
        assertEquals("busy", ask("decline"))
        assertEquals("late", ask("hangUp"))
        assertEquals("done", ask("call", "+14155550134"))
        verify(exactly = 1) { calls.call("+14155550134") }
        assertEquals("failed", ask("transfer"))
    }

    @Test
    fun answersWhenAndroidRefuses() {
        every { calls.answer() } throws SecurityException("Not for you")
        assertEquals("failed", ask("answer"))
    }

    @Test
    fun ignoresOtherPackets() {
        assertFalse(plugin.onPacketReceived(NetworkPacket("kdeconnect.telephony.request_mute")))
        assertTrue(sent.isEmpty())
    }
}
