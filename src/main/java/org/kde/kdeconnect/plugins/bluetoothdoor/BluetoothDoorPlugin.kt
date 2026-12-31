/*
 * SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.bluetoothdoor

import android.content.Context
import android.util.Base64
import androidx.annotation.VisibleForTesting
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.helpers.ThreadHelper
import org.kde.kdeconnect.helpers.isPrivateAddress
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect.plugins.PluginFactory.LoadablePlugin
import org.kde.kdeconnect_tp.R
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.SocketException

/** Takes the key with which a computer may connect over Bluetooth, when there's no network that both are in. */
@LoadablePlugin
class BluetoothDoorPlugin : Plugin() {

    @VisibleForTesting
    internal var inBackground: (() -> Unit) -> Unit = { work -> ThreadHelper.runOnNewThread(work) }

    @VisibleForTesting
    internal var door: () -> BluetoothDoor = { BluetoothDoor.instance(context) }

    override val displayName: String
        get() = context.getString(R.string.pref_plugin_bluetoothdoor)

    override val description: String
        get() = context.getString(R.string.pref_plugin_bluetoothdoor_desc)

    override val optionalPermissions: Array<String> = BluetoothDoor.permissions

    override val optionalPermissionExplanation: Int = R.string.bluetoothdoor_permission_explanation

    override fun onDeviceUnpaired(context: Context, deviceId: String) = BluetoothDoor.instance(context).set(deviceId, null)

    override fun onPacketReceived(np: NetworkPacket): Boolean {
        if (np.type != PACKET_TYPE_BLUETOOTH_REQUEST) return false
        inBackground {
            if (np.has("key")) door().set(device.deviceId, decode(np.getString("key")))
            val np2 = NetworkPacket(PACKET_TYPE_BLUETOOTH)
            door().obstacle?.let { np2["obstacle"] = it }
            np2["addresses"] = addresses()
            device.sendPacket(np2)
        }
        return true
    }

    private fun decode(key: String): ByteArray? = try {
        Base64.decode(key, Base64.DEFAULT)
    } catch (_: IllegalArgumentException) {
        null
    }

    /** Where a computer may find this phone in a network. */
    private fun addresses(): List<String> = try {
        NetworkInterface.getNetworkInterfaces().asSequence().filter { it.isUp && !it.isLoopback && "rmnet" !in it.name }
            .flatMap { it.inetAddresses.asSequence() }.filter { it is Inet4Address && isPrivateAddress(it) }.mapNotNull { it.hostAddress }.toList()
    } catch (_: SocketException) {
        emptyList()
    }

    override val supportedPacketTypes: Array<String> = arrayOf(PACKET_TYPE_BLUETOOTH_REQUEST)

    override val outgoingPacketTypes: Array<String> = arrayOf(PACKET_TYPE_BLUETOOTH)

    companion object {
        /** { "key": 32 bytes in Base64, or "" to end it } */
        const val PACKET_TYPE_BLUETOOTH_REQUEST = "kdeconnect.domo.bluetooth.request"

        /** { "addresses": where this phone is now }, and "obstacle" if it can't be reached over Bluetooth. */
        const val PACKET_TYPE_BLUETOOTH = "kdeconnect.domo.bluetooth"
    }
}
