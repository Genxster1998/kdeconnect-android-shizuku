/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.codepairing

import com.google.zxing.BarcodeFormat
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class PairingOfferTest {
    private val id = "0123456789abcdef0123456789abcdef"
    private val code = "domo:pair?v=1&id=$id&k=ASNFZ4mrze8BI0VniavN7wEjRWeJq83vASNFZ4mrze8&s=AAECAwQFBgcICQoLDA0ODw&p=1716&a=192.168.1.5,100.64.0.7"

    /** Domo for macOS has the same test, in PairingOfferTests.swift. */
    @Test
    fun agreesWithTheMac() {
        val secret = ByteArray(16) { it.toByte() }
        assertEquals(
            "699be2bd9cbc9abad432693b60f317604e5648b5f8e70bb85371ab9e55c38227",
            PairingOffer.proof(secret, "ab".repeat(32), "0123456789abcdef".repeat(4), 1_737_228_658)
        )
    }

    @Test
    fun understandsTheCode() {
        val offer = PairingOffer.parse(code)!!
        assertEquals(id, offer.deviceId)
        assertEquals(1716, offer.port)
        assertEquals(listOf("192.168.1.5", "100.64.0.7"), offer.addresses.map { it.hostAddress })
    }

    @Test
    fun ignoresOtherCodes() {
        val others = listOf(
            "", "https://example.org", "WIFI:S:net;T:WPA;P:secret;;", code.replace("v=1", "v=2"), code.replace("p=1716", "p=80"),
            code.replace("k=ASN", "k="), code.replace("k=ASN", "k=*SN"), code.replace("s=AAECAwQFBgcICQoLDA0ODw", "s=AAEC"), code.replace(id, "../$id"),
            // Addresses out on the internet, of this phone itself, and names.
            code.replace("192.168.1.5,100.64.0.7", "8.8.8.8"), code.replace("192.168.1.5,100.64.0.7", "127.0.0.1"),
            code.replace("192.168.1.5,100.64.0.7", "example.org,1.2.3,300.1.1.1")
        )
        for (other in others) assertNull(other, PairingOffer.parse(other))
        assertNotNull(PairingOffer.parse("$code,example.org"))
    }

    @Test
    fun readsItFromAPicture() {
        val matrix = QRCodeWriter().encode(code, BarcodeFormat.QR_CODE, 300, 300)
        // As the camera gives it: the code somewhere in a larger picture, on its side.
        val width = 640
        val height = 480
        val pixels = IntArray(width * height) { 0x909090 }
        for (y in 0 until 300) for (x in 0 until 300) pixels[(y + 90) * width + (299 - x) + 170] = if (matrix[y, x]) 0x202020 else 0xe0e0e0
        assertEquals(code, CodeReader.read(RGBLuminanceSource(width, height, pixels)))
        assertNull(CodeReader.read(RGBLuminanceSource(width, height, IntArray(width * height) { 0x909090 })))
    }
}
