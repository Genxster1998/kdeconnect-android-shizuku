/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.hotspot

import android.annotation.SuppressLint
import android.content.Context
import android.content.ContextWrapper
import android.net.wifi.SoftApConfiguration
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.annotation.RequiresApi
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.util.function.Supplier

/**
 * The phone's Wi-Fi hotspot, for the process that Shizuku started: Android lets adb's user switch it,
 * but no app. What counts is whether the hotspot is there afterwards, not what Android answers.
 */
@SuppressLint("PrivateApi", "BlockedPrivateApi", "DiscouragedPrivateApi")
@RequiresApi(Build.VERSION_CODES.R)
internal class HotspotSwitch {

    /** Android wants to know who asks, and this process has no app around it. */
    private object Shell : ContextWrapper(null) {
        override fun getPackageName() = "com.android.shell"
        override fun getOpPackageName() = packageName
        override fun getAttributionTag(): String? = null
        override fun getApplicationContext(): Context = this
    }

    private fun service(name: String) =
        Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, name) as IBinder

    private val wifiType = Class.forName("android.net.wifi.IWifiManager")
    private val wifi: Any = Class.forName("${wifiType.name}\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, service("wifi"))!!

    private val sharingType = Class.forName("android.net.TetheringManager")
    private val sharing: Any by lazy {
        sharingType.getDeclaredConstructor(Context::class.java, Supplier::class.java)
            .apply { isAccessible = true }
            .newInstance(Shell, Supplier { service("tethering") })
    }

    private val state: Int get() = wifiType.getMethod("getWifiApEnabledState").invoke(wifi) as Int

    /** Returns whether it is so, after some seconds at most. */
    fun set(isOn: Boolean): Boolean = attempt("switch it") {
        val wanted = if (isOn) ON else OFF
        if (state != wanted) if (isOn) begin() else sharingType.getMethod("stopTethering", Int::class.java).invoke(sharing, OVER_WIFI)
        for (check in 0 until CHECKS) {
            val now = state
            if (now == wanted) return@attempt true
            if (now == BROKEN) break
            Thread.sleep(CHECK_MILLIS)
        }
        Log.w(TAG, "It's $state instead of $wanted")
        false
    } ?: false

    private fun begin() {
        // Which of them there are depends on the version: this one takes a request, somebody to run on, and to tell.
        val start = sharingType.methods.first { it.name == "startTethering" && it.parameterTypes.size == 3 && it.parameterTypes[0].simpleName == "TetheringRequest" }
        val (requestType, _, listenerType) = start.parameterTypes
        val request = Class.forName("${requestType.name}\$Builder").run { getMethod("build").invoke(getConstructor(Int::class.java).newInstance(OVER_WIFI)) }
        val listener = Proxy.newProxyInstance(listenerType.classLoader, arrayOf(listenerType)) { _, told, details ->
            // Only for the log, as the state says how it went.
            Log.i(TAG, told.name + details.orEmpty().joinToString(prefix = "(", postfix = ")"))
            null
        }
        start.invoke(sharing, request, java.util.concurrent.Executor(Runnable::run), listener)
    }

    /** The name and the password, which is empty if there's none. Null if Android won't tell. */
    @Suppress("DEPRECATION") // The newer one has the name as bytes
    fun access(): Array<String>? = attempt("read its name") {
        val settings = wifiType.getMethod("getSoftApConfiguration").invoke(wifi) as SoftApConfiguration
        settings.ssid?.takeIf { it.isNotEmpty() }?.let { arrayOf(it, settings.passphrase.orEmpty()) }
    }

    private fun <Result> attempt(what: String, work: () -> Result): Result? = try {
        work()
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't $what", if (e is InvocationTargetException) e.targetException else e)
        null
    }

    companion object {
        private const val TAG = "HotspotSwitch"
        private const val OVER_WIFI = 0
        private const val CHECKS = 60
        private const val CHECK_MILLIS = 200L

        // Android's numbers for the hotspot's state
        private const val OFF = 11
        private const val ON = 13
        private const val BROKEN = 14
    }
}
