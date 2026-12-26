/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.control

import android.annotation.SuppressLint
import android.os.IBinder
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent

/** Touches the screen and presses keys, which Android lets adb do. For the process that has its rights. */
@SuppressLint("PrivateApi")
internal class InputInjector(private val inject: (InputEvent) -> Unit = systemInjector()) {

    private var downTime: Long? = null

    /** [action] is ACTION_DOWN, ACTION_MOVE or ACTION_UP. */
    @Synchronized
    fun touch(action: Int, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        when (action) {
            // Whoever held it before is gone without a word.
            MotionEvent.ACTION_DOWN -> {
                if (downTime != null) touch(MotionEvent.ACTION_UP, x, y)
                downTime = now
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> if (downTime == null) return
            else -> return
        }
        send(MotionEvent.obtain(downTime!!, now, action, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN })
        if (action == MotionEvent.ACTION_UP) downTime = null
    }

    /** Like a mouse's wheel, at that place. More than 0 goes towards the top. */
    fun scroll(x: Float, y: Float, steps: Float) {
        val now = SystemClock.uptimeMillis()
        val pointer = MotionEvent.PointerProperties().apply { toolType = MotionEvent.TOOL_TYPE_MOUSE }
        val place = MotionEvent.PointerCoords().apply {
            this.x = x
            this.y = y
            setAxisValue(MotionEvent.AXIS_VSCROLL, steps)
        }
        send(
            MotionEvent.obtain(
                now, now, MotionEvent.ACTION_SCROLL, 1, arrayOf(pointer), arrayOf(place), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0,
            )
        )
    }

    fun press(key: Int) {
        val now = SystemClock.uptimeMillis()
        for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            inject(KeyEvent(now, now, action, key, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD))
        }
    }

    private fun send(event: MotionEvent) {
        inject(event)
        event.recycle()
    }

    private companion object {
        /** Without waiting for the app that it goes to. */
        const val ASYNC = 0

        fun systemInjector(): (InputEvent) -> Unit {
            val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "input")
            val manager = Class.forName("android.hardware.input.IInputManager\$Stub")
                .getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            val method = Class.forName("android.hardware.input.IInputManager")
                .getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
            return { event -> method.invoke(manager, event, ASYNC) }
        }
    }
}
