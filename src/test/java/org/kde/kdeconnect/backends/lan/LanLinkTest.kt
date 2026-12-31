/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.backends.lan

import io.mockk.every
import io.mockk.mockk
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress
import javax.net.ssl.SSLSocket

@RunWith(RobolectricTestRunner::class)
class LanLinkTest {

    private fun closes(address: String): Int {
        val socket = mockk<SSLSocket>(relaxed = true)
        every { socket.localAddress } returns InetAddress.getByName(address)
        var count = 0
        every { socket.close() } answers { count++ }
        LanLink(mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), socket).closeIfNetworkIsGone()
        return count
    }

    @Test
    fun endsWithItsNetwork() {
        // For documentation, so nobody has it.
        assert(closes("203.0.113.5") == 1)
        assert(closes("127.0.0.1") == 0)
        assert(closes("0.0.0.0") == 0)
    }
}
