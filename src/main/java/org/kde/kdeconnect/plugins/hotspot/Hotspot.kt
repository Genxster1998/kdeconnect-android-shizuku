/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.hotspot

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import androidx.core.content.getSystemService
import org.kde.kdeconnect.plugins.control.ControlHelper

/** The app's side of [HotspotSwitch]. */
internal interface Hotspot {
    fun set(isOn: Boolean): Boolean
    fun access(): Array<String>?

    companion object {
        val isSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

        /** Android tells that to everyone who listens for it, though it's not in the documentation. */
        const val ACTION_CHANGED = "android.net.wifi.WIFI_AP_STATE_CHANGED"

        fun of(context: Context): Hotspot = object : Hotspot {
            private val helper = ControlHelper.instance(context)

            override fun set(isOn: Boolean) = attempt { helper.service().setHotspot(isOn) } ?: false
            override fun access(): Array<String>? = attempt { helper.service().hotspotAccess() }

            private fun <Result> attempt(work: () -> Result): Result? = try {
                work()
            } catch (e: Exception) {
                Log.w("Hotspot", "Shizuku's helper didn't do it", e)
                null
            }
        }

        /** Null if this phone won't say. */
        @SuppressLint("DiscouragedPrivateApi")
        fun isOn(context: Context): Boolean? = try {
            when (WifiManager::class.java.getMethod("getWifiApState").invoke(context.getSystemService<WifiManager>())) {
                12, 13 -> true
                10, 11 -> false
                else -> null
            }
        } catch (_: ReflectiveOperationException) {
            null
        }
    }
}
