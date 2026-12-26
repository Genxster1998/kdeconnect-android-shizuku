/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.mousereceiver

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.core.content.getSystemService
import org.kde.kdeconnect.plugins.control.IControlService
import org.kde.kdeconnect.plugins.inputdevicesreceiver.InputDevicesReceiverPlugin.Cursor
import org.kde.kdeconnect_tp.R
import java.util.concurrent.Executors

/**
 * Does what [org.kde.kdeconnect.KdeConnectAccessibilityService] does with a computer's mouse, but
 * through Shizuku. Some apps, like those of banks, refuse to work while an accessibility service is on.
 */
internal class ShizukuPointer(private val context: Context, private val service: () -> IControlService) {

    private val handler = Handler(Looper.getMainLooper())

    /** One after the other, and not on the thread that reads from the network. */
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "pointer").apply { isDaemon = true } }

    private var x = -1
    private var y = -1
    private var isDown = false

    private fun tell(work: IControlService.() -> Unit) {
        worker.execute {
            try {
                service().work()
            } catch (e: Exception) {
                Log.w("ShizukuPointer", "Couldn't pass it on", e)
            }
        }
    }

    private val screen: Point
        get() = Point().also {
            @Suppress("DEPRECATION") // Its replacement needs a window
            context.getSystemService<DisplayManager>()?.getDisplay(Display.DEFAULT_DISPLAY)?.getRealSize(it)
        }

    fun move(dx: Int, dy: Int) {
        val size = screen
        if (x < 0) {
            x = size.x / 2
            y = size.y / 2
        }
        moveTo(x + dx, y + dy, size)
    }

    fun moveTo(newX: Int, newY: Int, size: Point = screen) {
        x = newX.coerceIn(0, maxOf(size.x - 1, 0))
        y = newY.coerceIn(0, maxOf(size.y - 1, 0))
        Cursor.x = x
        Cursor.y = y
        if (isDown) touch(MotionEvent.ACTION_MOVE)
        show()
    }

    private fun touch(action: Int) {
        val (atX, atY) = x.toFloat() to y.toFloat()
        tell { touch(action, atX, atY) }
    }

    fun click() {
        if (isDown) return release()
        if (x < 0) move(0, 0)
        touch(MotionEvent.ACTION_DOWN)
        touch(MotionEvent.ACTION_UP)
    }

    /** Until the next click, or until it's let go. */
    fun hold() {
        if (isDown) return release()
        if (x < 0) move(0, 0)
        isDown = true
        touch(MotionEvent.ACTION_DOWN)
        show()
    }

    fun release() {
        if (!isDown) return
        isDown = false
        touch(MotionEvent.ACTION_UP)
        show()
    }

    fun scroll(dy: Int) {
        if (x < 0) move(0, 0)
        val (atX, atY) = x.toFloat() to y.toFloat()
        tell { scroll(atX, atY, -dy / WHEEL_STEP) }
    }

    fun back() = tell { press(KeyEvent.KEYCODE_BACK) }
    fun home() = tell { press(KeyEvent.KEYCODE_HOME) }
    fun recents() = tell { press(KeyEvent.KEYCODE_APP_SWITCH) }

    fun close() {
        release()
        worker.shutdown()
        handler.post(::remove)
    }

    // What shows where it is

    private var cursor: View? = null

    private val hiding = Runnable { cursor?.visibility = View.GONE }

    fun hide() {
        handler.post(hiding)
    }

    private fun show() {
        // Without this it still works, but nobody sees where.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !Settings.canDrawOverlays(context)) return
        val (atX, atY) = x to y
        val isHeld = isDown
        handler.post { place(atX, atY, isHeld) }
    }

    private fun place(atX: Int, atY: Int, isHeld: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val windows = context.getSystemService<WindowManager>() ?: return
        try {
            val view = cursor ?: View.inflate(context, R.layout.mouse_receiver_cursor, null).also {
                it.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
                windows.addView(it, layout)
                cursor = it
            }
            view.findViewById<android.widget.ImageView>(R.id.mouse_cursor)
                .setImageResource(if (isHeld) R.drawable.mouse_pointer_clicked else R.drawable.mouse_pointer)
            layout.x = atX - view.measuredWidth / 2
            layout.y = atY - view.measuredHeight / 2
            view.visibility = View.VISIBLE
            windows.updateViewLayout(view, layout)
        } catch (e: RuntimeException) {
            Log.w("ShizukuPointer", "Couldn't show the pointer", e)
            cursor = null
        }
        handler.removeCallbacks(hiding)
        if (!isHeld) handler.postDelayed(hiding, SHOWN_MILLIS)
    }

    private fun remove() {
        handler.removeCallbacks(hiding)
        cursor?.let { context.getSystemService<WindowManager>()?.removeView(it) }
        cursor = null
    }

    private val layout by lazy {
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else 0,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.START or Gravity.TOP
            // Android 12 keeps touches from going through anything that hides more of what is below.
            alpha = 0.75f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private companion object {
        const val SHOWN_MILLIS = 5000L

        /** What a computer sends for one step of a mouse's wheel. */
        const val WHEEL_STEP = 120f
    }
}
