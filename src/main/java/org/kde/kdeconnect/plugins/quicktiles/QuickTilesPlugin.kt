/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.quicktiles

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.VisibleForTesting
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.helpers.ThreadHelper
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect.plugins.PluginFactory.LoadablePlugin
import org.kde.kdeconnect.plugins.control.ControlPlugin
import org.kde.kdeconnect_tp.R
import java.io.IOException

/**
 * Tells a computer how the switches of the quick settings are, as soon as one changes, and lets it
 * switch them. All but the flashlight need the control that the owner allows in [ControlPlugin].
 */
@LoadablePlugin
class QuickTilesPlugin : Plugin() {

    @VisibleForTesting
    internal var inBackground: (() -> Unit) -> Unit = { work -> ThreadHelper.runOnNewThread(work) }

    @VisibleForTesting
    internal var tiles: PhoneTiles? = null
        get() = field ?: PhoneTiles(context).also { field = it }

    /** Runs commands with adb's rights, if this computer may do that right now. */
    @VisibleForTesting
    internal var runner: () -> ((String) -> Int)? = { device.getPlugin(ControlPlugin::class.java)?.runner }

    private val handler = Handler(Looper.getMainLooper())
    private val changing = Any()

    /** Nobody is told who never asked. */
    @Volatile
    private var wasAsked = false
    private var told: Map<String, Boolean>? = null

    override val displayName: String
        get() = context.getString(R.string.pref_plugin_quicktiles)

    override val description: String
        get() = context.getString(R.string.pref_plugin_quicktiles_desc)

    override fun onDestroy() {
        wasAsked = false
        handler.removeCallbacksAndMessages(null)
        // It listens on the main thread, and only once somebody asked.
        handler.post { tiles?.stop() }
    }

    override fun onPacketReceived(np: NetworkPacket): Boolean {
        if (np.type != PACKET_TYPE_TILES_REQUEST) return false
        val tile = np.getStringOrNull("tile")
        if (tile != null) {
            val isOn = np.getBoolean("isOn")
            inBackground { change(tile, isOn) }
            return true
        }
        if (!wasAsked) {
            wasAsked = true
            handler.post { if (wasAsked) tiles?.follow(::lookSoon) }
        }
        inBackground { tell(isWanted = true) }
        return true
    }

    /** One change often comes as several. */
    private fun lookSoon() {
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ if (wasAsked) inBackground { tell() } }, SETTLING_MILLIS)
    }

    @Synchronized
    private fun tell(isWanted: Boolean = false, failed: String? = null) {
        val states = tiles!!.states()
        if (!isWanted && failed == null && states == told) return
        told = states
        val np = NetworkPacket(PACKET_TYPE_TILES)
        np["states"] = buildJsonObject { states.forEach { (tile, isOn) -> put(tile, isOn) } }
        failed?.let { np["failed"] = it }
        device.sendPacket(np)
    }

    private fun change(tile: String, isOn: Boolean) {
        val isDone = try {
            synchronized(changing) { tiles!!.set(tile, isOn, runner()) }
        } catch (e: IOException) {
            Log.w("QuickTilesPlugin", "Couldn't switch $tile", e)
            false
        } catch (e: RuntimeException) {
            Log.w("QuickTilesPlugin", "Couldn't switch $tile", e)
            false
        }
        tell(isWanted = true, failed = tile.takeUnless { isDone })
    }

    override val supportedPacketTypes: Array<String> = arrayOf(PACKET_TYPE_TILES_REQUEST)

    override val outgoingPacketTypes: Array<String> = arrayOf(PACKET_TYPE_TILES)

    companion object {
        private const val SETTLING_MILLIS = 60L

        /** Either empty, for how they are and every change of it, or { "tile": "wifi", "isOn": true }. */
        const val PACKET_TYPE_TILES_REQUEST = "kdeconnect.domo.tiles.request"

        /** { "states": { "wifi": true } } with those that this phone has, and "failed" with one that wouldn't. */
        const val PACKET_TYPE_TILES = "kdeconnect.domo.tiles"
    }
}
