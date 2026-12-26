/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.control

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RevivalsTest {
    @Test
    fun givesUpOnAnAppThatKeepsEnding() {
        val revivals = Revivals()
        assertEquals(Revivals.MOST, (0 until 20L).count { revivals.mayHappen(it * 1000) })
        assertFalse(revivals.mayHappen(Revivals.SPAN_MILLIS))
        assertTrue(revivals.mayHappen(Revivals.SPAN_MILLIS + 1))
    }
}
