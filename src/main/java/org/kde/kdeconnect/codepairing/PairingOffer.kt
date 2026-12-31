/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.codepairing

import org.kde.kdeconnect.DeviceInfo
import org.kde.kdeconnect.helpers.isPrivateAddress
import java.net.InetAddress
import java.security.MessageDigest
import java.security.cert.Certificate
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.io.encoding.Base64

/**
 * What the code says that Domo for macOS shows for pairing: where the Mac is, the fingerprint of its key, and a secret
 * that proves to the Mac that this phone saw the code.
 */
class PairingOffer private constructor(
    val deviceId: String,
    private val fingerprint: ByteArray,
    private val secret: ByteArray,
    val port: Int,
    val addresses: List<InetAddress>
) {
    /** Whether the device with this certificate is the one that shows the code. */
    fun isFrom(certificate: Certificate): Boolean = MessageDigest.isEqual(fingerprint, fingerprint(certificate))

    /** For a pairing request of this phone's. It holds for these two devices, and for this request only. */
    fun proof(own: Certificate, timestamp: Long): String = proof(secret, hex(fingerprint(own)), hex(fingerprint), timestamp)

    companion object {
        /** The field of a pairing request that carries the proof. */
        const val PROOF_FIELD = "domoProof"

        private const val START = "domo:pair?"
        private const val MOST_ADDRESSES = 8
        private val PORTS = 1716..1764

        /** Null for any other code. */
        fun parse(text: String): PairingOffer? {
            if (!text.startsWith(START) || text.length > 1000) return null
            val fields = text.removePrefix(START).split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
            if (fields["v"] != "1") return null
            val deviceId = fields["id"]?.takeIf(DeviceInfo::isValidDeviceId) ?: return null
            val fingerprint = bytes(fields["k"])?.takeIf { it.size == 32 } ?: return null
            val secret = bytes(fields["s"])?.takeIf { it.size >= 16 } ?: return null
            val port = fields["p"]?.toIntOrNull()?.takeIf { it in PORTS } ?: return null
            val addresses = fields["a"].orEmpty().split(',').mapNotNull(::address).distinct().take(MOST_ADDRESSES)
            if (addresses.isEmpty()) return null
            return PairingOffer(deviceId, fingerprint, secret, port, addresses)
        }

        fun proof(secret: ByteArray, phone: String, mac: String, timestamp: Long): String {
            val code = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
            return hex(code.doFinal("Domo pairing 1\n$phone\n$mac\n$timestamp".toByteArray()))
        }

        private fun fingerprint(certificate: Certificate) = MessageDigest.getInstance("SHA-256").digest(certificate.encoded)

        private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

        private fun bytes(text: String?): ByteArray? = try {
            text?.let { Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL).decode(it) }
        } catch (_: IllegalArgumentException) {
            null
        }

        /** Only numbers, so that no code makes the phone ask for a name, and only addresses of private networks. */
        private fun address(text: String): InetAddress? {
            val parts = text.split('.').map { it.toIntOrNull()?.takeIf { part -> part in 0..255 } ?: return null }
            if (parts.size != 4) return null
            return InetAddress.getByAddress(ByteArray(4) { parts[it].toByte() }).takeIf { isPrivateAddress(it) && !it.isLoopbackAddress }
        }
    }
}
