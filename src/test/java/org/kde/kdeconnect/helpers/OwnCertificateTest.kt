/*
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.helpers

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.kde.kdeconnect.helpers.security.RsaHelper
import org.kde.kdeconnect.helpers.security.SslHelper
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Date

@RunWith(RobolectricTestRunner::class)
class OwnCertificateTest {
    private val context: Application = RuntimeEnvironment.getApplication()

    private fun inDays(days: Long) = Date.from(Instant.now().plus(days, ChronoUnit.DAYS))

    @Before
    fun makeOne() {
        DeviceHelper.initializeDeviceId(context)
        RsaHelper.initialiseRsaKeys(context)
        SslHelper.initialiseCertificate(context)
        TrustedDevices.addTrustedDevice(context, "computer")
    }

    @Test
    fun aClockThatIsBehindCostsNoPairing() {
        val before = SslHelper.certificate
        SslHelper.initialiseCertificate(context, inDays(-3000))
        assertEquals(before, SslHelper.certificate)
        assertEquals(listOf("computer"), TrustedDevices.getAllTrustedDevices(context))
    }

    @Test
    fun withNobodyPairedThereIsNothingToLose() {
        TrustedDevices.removeAllTrustedDevices(context)
        val before = SslHelper.certificate
        SslHelper.initialiseCertificate(context, inDays(-3000))
        assertNotEquals(before, SslHelper.certificate)
    }

    @Test
    fun anExpiredOneIsReplaced() {
        val before = SslHelper.certificate
        SslHelper.initialiseCertificate(context, inDays(4000))
        assertNotEquals(before, SslHelper.certificate)
        assertTrue(TrustedDevices.getAllTrustedDevices(context).isEmpty())
    }
}
