/*
 * SPDX-FileCopyrightText: 2026 Saul Cintero Chocarro <scintero@gmail.com>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */

package org.kde.kdeconnect.ui.compose.model.device

import org.kde.kdeconnect.plugins.Plugin

data class DeviceUiModel(
    val id: String,
    val icon: Int,
    val name: String,
    val summaryRes: Int,
    val isReachable: Boolean,
    val isPaired: Boolean,
    /** In percent, when it tells. */
    val battery: Int? = null,
    val isCharging: Boolean = false,
    /** What can be done with it right from the list. */
    val actions: List<Plugin.PluginUiButton> = emptyList()
)