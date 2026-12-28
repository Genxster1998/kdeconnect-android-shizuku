/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.hotspot

import android.content.Context
import androidx.annotation.VisibleForTesting
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.helpers.ThreadHelper
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect.plugins.PluginFactory.LoadablePlugin
import org.kde.kdeconnect.plugins.control.ControlPlugin
import org.kde.kdeconnect_tp.R

/**
 * Lets a computer go online with this phone's hotspot. While both are connected it learns the
 * hotspot's name and password, and leaves some [HotspotCalls]: with one of those it can have the
 * hotspot turned on over Bluetooth later, when there's no network that both are in.
 */
@LoadablePlugin
class HotspotPlugin : Plugin() {

    @VisibleForTesting
    internal var inBackground: (() -> Unit) -> Unit = { work -> ThreadHelper.runOnNewThread(work) }

    /** Null while this computer may not control the phone, or can't. */
    @VisibleForTesting
    internal var hotspot: () -> Hotspot? = {
        if (Hotspot.isSupported && device.getPlugin(ControlPlugin::class.java)?.isUsable == true) Hotspot.of(context) else null
    }

    override val displayName: String
        get() = context.getString(R.string.pref_plugin_hotspot)

    override val description: String
        get() = context.getString(R.string.pref_plugin_hotspot_desc)

    override val optionalPermissions: Array<String> = HotspotCalls.permissions

    override val optionalPermissionExplanation: Int = R.string.hotspot_permission_explanation

    override fun onDeviceUnpaired(context: Context, deviceId: String) = HotspotCalls.instance(context).set(deviceId, emptySet())

    override fun onPacketReceived(np: NetworkPacket): Boolean {
        if (np.type != PACKET_TYPE_HOTSPOT_REQUEST) return false
        inBackground { answer(np) }
        return true
    }

    private fun answer(np: NetworkPacket) {
        val hotspot = hotspot()
        val calls = HotspotCalls.instance(context)
        np.getStringSet("calls")?.let { calls.set(device.deviceId, if (hotspot == null) emptySet() else it) }
        val np2 = NetworkPacket(PACKET_TYPE_HOTSPOT)
        if (np.has("isOn")) np2["isDone"] = hotspot?.set(np.getBoolean("isOn")) == true
        np2["isPossible"] = hotspot != null
        np2["listens"] = hotspot != null && calls.canListen
        hotspot?.access()?.let { (name, password) ->
            np2["name"] = name
            np2["password"] = password
        }
        device.sendPacket(np2)
    }

    override val supportedPacketTypes: Array<String> = arrayOf(PACKET_TYPE_HOTSPOT_REQUEST)

    override val outgoingPacketTypes: Array<String> = arrayOf(PACKET_TYPE_HOTSPOT)

    companion object {
        /**
         * { "calls": ["a UUID"] } with all that this computer may still use, { "isOn": true } to switch the
         * hotspot, both or neither.
         */
        const val PACKET_TYPE_HOTSPOT_REQUEST = "kdeconnect.domo.hotspot.request"

        /**
         * { "isPossible", "listens": whether it hears calls over Bluetooth, "name", "password" }, and "isDone"
         * if it was to switch it.
         */
        const val PACKET_TYPE_HOTSPOT = "kdeconnect.domo.hotspot"
    }
}
