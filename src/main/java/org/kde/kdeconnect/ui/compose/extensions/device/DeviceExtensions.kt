/*
 * SPDX-FileCopyrightText: 2026 Saul Cintero Chocarro <scintero@gmail.com>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */

package org.kde.kdeconnect.ui.compose.extensions.device

import org.kde.kdeconnect.Device
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect.plugins.battery.BatteryPlugin
import org.kde.kdeconnect.plugins.clipboard.ClipboardPlugin
import org.kde.kdeconnect.plugins.share.SharePlugin
import org.kde.kdeconnect.ui.compose.model.device.DeviceUiModel
import org.kde.kdeconnect_tp.R

fun Device.toUiModel(): DeviceUiModel {
    val isConnected = isReachable && isPaired
    val battery = if (isConnected) getPlugin<BatteryPlugin>()?.remoteBatteryInfo else null
    return DeviceUiModel(
        id = deviceId,
        icon = iconDrawable,
        name = name,
        summaryRes = if (compareProtocolVersion() > 0) R.string.protocol_version_newer else 0,
        isReachable = isReachable,
        isPaired = isPaired,
        // Computers without one report -1 or nothing at all.
        battery = battery?.currentCharge?.takeIf { it in 0..100 },
        isCharging = battery?.isCharging == true,
        actions = if (isConnected) quickActions() else emptyList()
    )
}

private fun Device.quickActions(): List<Plugin.PluginUiButton> {
    val clipboard = getPlugin<ClipboardPlugin>()?.let { plugin ->
        Plugin.PluginUiButton(context.getString(R.string.send_clipboard), R.drawable.ic_baseline_content_paste_24) {
            plugin.userInitiatedSendClipboard()
        }
    }
    return getPlugin<SharePlugin>()?.getUiButtons().orEmpty() + listOfNotNull(clipboard)
}
