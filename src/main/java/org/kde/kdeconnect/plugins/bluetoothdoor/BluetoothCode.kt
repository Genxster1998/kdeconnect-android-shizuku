/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.bluetoothdoor

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * What both sides work out from the key that a computer and this phone share for Bluetooth. The phone sends out a
 * number that changes every hour, so that nobody can follow it around, and lets in only who knows the key.
 */
internal class BluetoothCode(private val key: ByteArray) {

    private fun code(text: String, vararg more: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, algorithm))
        update(text.toByteArray())
        more.forEach(::update)
        doFinal()
    }

    /** What this phone sends out in that hour. */
    fun beacon(hour: Long): UUID = ByteBuffer.wrap(code("Domo Bluetooth beacon 1\n$hour")).run { UUID(long, long) }

    /** Whether the computer knows the key, and answers this very number. */
    fun accepts(proof: ByteArray, nonce: ByteArray): Boolean =
        MessageDigest.isEqual(proof, byteArrayOf(VERSION) + code("Domo Bluetooth door 1\n", nonce))

    companion object {
        const val KEY_LENGTH = 32
        const val NONCE_LENGTH = 16
        const val PROOF_LENGTH = 33
        private const val VERSION: Byte = 1

        fun hour(millis: Long): Long = Math.floorDiv(millis, 3_600_000L)
    }
}
