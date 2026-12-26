package org.kde.kdeconnect.plugins.lockdevice

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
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
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class LockDevicePluginTest {

    private val sent = mutableListOf<NetworkPacket>()
    private lateinit var phoneLock: PhoneLock
    private lateinit var plugin: LockDevicePlugin

    @Before
    fun setup() {
        sent.clear()
        val device = mockk<Device> {
            every { sendPacket(any()) } answers { sent += firstArg<NetworkPacket>() }
        }
        phoneLock = mockk {
            every { isLocked } returns false
            every { isPossible } returns true
            every { isAwake } returns true
        }
        plugin = LockDevicePlugin()
        plugin.setContext(ApplicationProvider.getApplicationContext<Application>(), device)
        plugin.phoneLock = phoneLock
    }

    private fun request(key: String, value: Boolean) = NetworkPacket(LockDevicePlugin.PACKET_TYPE_LOCK_REQUEST).apply {
        this[key] = value
    }

    @Test
    fun tellsItsState() {
        plugin.onCreate()
        assertTrue(plugin.onPacketReceived(request("requestLocked", true)))
        assertEquals(2, sent.size)
        for (state in sent) {
            assertEquals(LockDevicePlugin.PACKET_TYPE_LOCK, state.type)
            assertFalse(state.getBoolean("isLocked", true))
            assertTrue(state.getBoolean("canLock"))
            assertFalse("lockResult" in state)
        }
        plugin.onDestroy()
    }

    @Test
    fun locksAndTellsHowItWent() {
        for (isDone in listOf(true, false)) {
            sent.clear()
            every { phoneLock.lock(any()) } answers { firstArg<(Boolean) -> Unit>()(isDone) }
            every { phoneLock.isLocked } returns isDone
            assertTrue(plugin.onPacketReceived(request("setLocked", true)))
            shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.SECONDS)
            assertEquals(isDone, sent[0].getBoolean("lockResult", !isDone))
            assertEquals(isDone, sent[1].getBoolean("isLocked", !isDone))
            assertEquals(2, sent.size)
        }
    }

    @Test
    fun waitsForTheLockScreen() {
        every { phoneLock.lock(any()) } answers { firstArg<(Boolean) -> Unit>()(true) }
        assertTrue(plugin.onPacketReceived(request("setLocked", true)))
        shadowOf(Looper.getMainLooper()).idleFor(5, TimeUnit.SECONDS)
        assertEquals(1, sent.size)
        every { phoneLock.isLocked } returns true
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        assertEquals(2, sent.size)
        assertTrue(sent[1].getBoolean("isLocked"))
    }

    @Test
    fun givesUpOnTheLockScreen() {
        every { phoneLock.lock(any()) } answers { firstArg<(Boolean) -> Unit>()(true) }
        assertTrue(plugin.onPacketReceived(request("setLocked", true)))
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.MINUTES)
        assertEquals(2, sent.size)
        assertFalse(sent[1].getBoolean("isLocked", true))
    }

    @Test
    fun neverUnlocks() {
        assertTrue(plugin.onPacketReceived(request("setLocked", false)))
        verify(exactly = 0) { phoneLock.lock(any()) }
        assertFalse("lockResult" in sent.single())
    }
}
