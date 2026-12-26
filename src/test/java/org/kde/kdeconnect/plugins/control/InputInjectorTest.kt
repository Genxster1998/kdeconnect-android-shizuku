/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.control

import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InputInjectorTest {
    private val seen = mutableListOf<String>()
    private val input = InputInjector { event: InputEvent ->
        seen += when (event) {
            is KeyEvent -> "key ${event.keyCode} ${event.action}"
            is MotionEvent -> "${MotionEvent.actionToString(event.action)} ${event.x.toInt()},${event.y.toInt()} ${event.getAxisValue(MotionEvent.AXIS_VSCROLL)}"
            else -> "?"
        }
    }

    @Test
    fun touchesInOrder() {
        // Nobody moves or lifts a finger that isn't down.
        input.touch(MotionEvent.ACTION_MOVE, 1f, 1f)
        input.touch(MotionEvent.ACTION_UP, 1f, 1f)
        assertEquals(emptyList<String>(), seen)
        input.touch(MotionEvent.ACTION_DOWN, 5f, 6f)
        input.touch(MotionEvent.ACTION_MOVE, 7f, 8f)
        // The computer went away in between.
        input.touch(MotionEvent.ACTION_DOWN, 9f, 9f)
        input.touch(MotionEvent.ACTION_UP, 9f, 9f)
        assertEquals(
            listOf("ACTION_DOWN 5,6 0.0", "ACTION_MOVE 7,8 0.0", "ACTION_UP 9,9 0.0", "ACTION_DOWN 9,9 0.0", "ACTION_UP 9,9 0.0"), seen,
        )
    }

    @Test
    fun scrollsAndPresses() {
        input.scroll(3f, 4f, -1.5f)
        input.press(KeyEvent.KEYCODE_BACK)
        assertEquals(listOf("ACTION_SCROLL 3,4 -1.5", "key 4 0", "key 4 1"), seen)
    }
}
