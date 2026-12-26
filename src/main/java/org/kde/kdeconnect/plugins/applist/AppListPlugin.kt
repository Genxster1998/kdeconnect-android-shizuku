/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.applist

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.content.ContextCompat
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.put
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.helpers.ThreadHelper
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect.plugins.PluginFactory.LoadablePlugin
import org.kde.kdeconnect_tp.R

/** Tells a computer which apps this device has, and what they look like. */
@LoadablePlugin
class AppListPlugin : Plugin() {

    @VisibleForTesting
    internal var inBackground: (() -> Unit) -> Unit = { work -> ThreadHelper.runOnNewThread(work) }

    private val apps by lazy { InstalledApps(context) }
    private val handler = Handler(Looper.getMainLooper())

    /** Nobody is told of changes who never asked. */
    @Volatile
    private var wasAsked = false

    private val changes = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // Stores update many apps in a row.
            handler.removeCallbacksAndMessages(null)
            handler.postDelayed({ if (wasAsked) inBackground(::sendList) }, SETTLING_MILLIS)
        }
    }

    override val displayName: String
        get() = context.getString(R.string.pref_plugin_applist)

    override val description: String
        get() = context.getString(R.string.pref_plugin_applist_desc)

    override fun onCreate() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        // Only Android itself may send these.
        ContextCompat.registerReceiver(context, changes, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    override fun onDestroy() {
        wasAsked = false
        handler.removeCallbacksAndMessages(null)
        try {
            context.unregisterReceiver(changes)
        } catch (_: IllegalArgumentException) {
            // onCreate didn't get that far.
        }
    }

    override fun onPacketReceived(np: NetworkPacket): Boolean {
        if (np.type != PACKET_TYPE_APPS_REQUEST) return false
        val wanted = np.getStringList("icons")
        if (wanted != null) {
            inBackground { sendIcons(wanted) }
        } else {
            wasAsked = true
            inBackground(::sendList)
        }
        return true
    }

    private fun sendList() {
        val np = NetworkPacket(PACKET_TYPE_APPS)
        np["apps"] = buildJsonArray {
            for (app in apps.list()) {
                addJsonObject {
                    put("component", app.component)
                    put("name", app.name)
                    put("updated", app.updated)
                }
            }
        }
        device.sendPacket(np)
    }

    private fun sendIcons(wanted: List<String>) {
        val np = NetworkPacket(PACKET_TYPE_APPS)
        val data = apps.icons(wanted.take(MOST_ICONS))
        Log.i("AppListPlugin", "${wanted.size} icons in ${data.size} bytes")
        np["icons"] = wanted.take(MOST_ICONS)
        if (data.isNotEmpty()) np.payload = NetworkPacket.Payload(data)
        device.sendPacket(np)
    }

    override val supportedPacketTypes: Array<String> = arrayOf(PACKET_TYPE_APPS_REQUEST)

    override val outgoingPacketTypes: Array<String> = arrayOf(PACKET_TYPE_APPS)

    companion object {
        private const val SETTLING_MILLIS = 2000L

        /** Each has up to some 60 kB, and all of them are in memory for a moment. */
        private const val MOST_ICONS = 60

        /** Either empty, for the list and every change of it, or { "icons": ["package/activity"] }. */
        const val PACKET_TYPE_APPS_REQUEST = "kdeconnect.domo.apps.request"

        /**
         * Either { "apps": [{ "component", "name", "updated" }] }, or the components from the request as
         * { "icons" }, with a payload that [InstalledApps.icons] describes.
         */
        const val PACKET_TYPE_APPS = "kdeconnect.domo.apps"
    }
}
