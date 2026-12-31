/*
 * SPDX-FileCopyrightText: 2026 Saul Cintero Chocarro <scintero@gmail.com>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */

package org.kde.kdeconnect.ui.compose.screen.pairing

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.kde.kdeconnect.extensions.safeDrawingBottomPadding
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect.ui.compose.KdeTheme
import org.kde.kdeconnect.ui.compose.components.KdeBodyMediumText
import org.kde.kdeconnect.ui.compose.components.KdeCard
import org.kde.kdeconnect.ui.compose.components.KdeThemePreviews
import org.kde.kdeconnect.ui.compose.components.Pebble
import org.kde.kdeconnect.ui.compose.components.PebbleIcon
import org.kde.kdeconnect.ui.compose.components.SectionHeader
import org.kde.kdeconnect.ui.compose.model.device.DeviceUiModel
import org.kde.kdeconnect_tp.R

@Composable
fun PairingScreen(
    uiState: PairingUiState,
    onClick: (String) -> Unit,
    onWifiSettingsClick: () -> Unit = {},
    onNotificationSettingsClick: () -> Unit = {},
    onLocalNetworkPermissionClick: () -> Unit = {},
    onAction: (Plugin.PluginUiButton) -> Unit = {},
    onRefresh: () -> Unit = {},
    onScanCode: () -> Unit = {}
) {
    val lazyListState = rememberLazyListState()
    val pullRefreshState = rememberPullToRefreshState()

    PairingScreenContent(
        lazyListState = lazyListState,
        pullRefreshState = pullRefreshState,
        uiState = uiState,
        onClick = onClick,
        onWifiSettingsClick = onWifiSettingsClick,
        onNotificationSettingsClick = onNotificationSettingsClick,
        onLocalNetworkPermissionClick = onLocalNetworkPermissionClick,
        onAction = onAction,
        onRefresh = onRefresh,
        onScanCode = onScanCode
    )
}

@Composable
private fun PairingScreenContent(
    lazyListState: LazyListState,
    pullRefreshState: PullToRefreshState,
    uiState: PairingUiState,
    onClick: (String) -> Unit,
    onWifiSettingsClick: () -> Unit,
    onNotificationSettingsClick: () -> Unit,
    onLocalNetworkPermissionClick: () -> Unit,
    onAction: (Plugin.PluginUiButton) -> Unit = {},
    onRefresh: () -> Unit = {},
    onScanCode: () -> Unit = {}
) {
    PullToRefreshBox(
        isRefreshing = uiState.isRefreshing,
        onRefresh = onRefresh,
        state = pullRefreshState
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            contentPadding = safeDrawingBottomPadding(),
            state = lazyListState
        ) {
            // Explanations
            item {
                PairingExplanations(
                    uiState = uiState,
                    onWifiSettingsClick = onWifiSettingsClick,
                    onNotificationSettingsClick = onNotificationSettingsClick,
                    onLocalNetworkPermissionClick = onLocalNetworkPermissionClick
                )
            }

            // Nobody there
            if (uiState.connected.isEmpty() && uiState.available.isEmpty() && uiState.canSearch) {
                item(key = "searching") { SearchingDevices(onRefresh = onRefresh, onScanCode = onScanCode) }
            }

            // Connected devices
            if (uiState.connected.isNotEmpty()) {
                item {
                    SectionHeader(title = stringResource(id = R.string.category_connected_devices))
                }
                item {
                    Spacer(modifier = Modifier.height(4.dp))
                }
                itemsIndexed(
                    items = uiState.connected,
                    key = { _, connectedDevice -> connectedDevice.id }) { _, connectedDevice ->
                    CardContent(
                        device = connectedDevice,
                        onClick = onClick,
                        onAction = onAction
                    )
                }
            }

            // Available devices
            if (uiState.available.isNotEmpty()) {
                item {
                    SectionHeader(title = stringResource(id = R.string.category_not_paired_devices))
                }
                item {
                    Spacer(modifier = Modifier.height(4.dp))
                }
                itemsIndexed(
                    items = uiState.available,
                    key = { _, availableDevice -> availableDevice.id }) { _, availableDevice ->
                    CardContent(
                        device = availableDevice,
                        onClick = onClick
                    )
                }
            }

            // Remembered devices
            if (uiState.remembered.isNotEmpty()) {
                item {
                    SectionHeader(title = stringResource(id = R.string.category_remembered_devices))
                }
                item {
                    Spacer(modifier = Modifier.height(4.dp))
                }
                itemsIndexed(
                    items = uiState.remembered,
                    key = { _, rememberedDevice -> rememberedDevice.id }) { _, rememberedDevice ->
                    CardContent(
                        device = rememberedDevice,
                        onClick = onClick
                    )
                }
            }
        }
    }
}

@Composable
private fun PairingExplanations(
    uiState: PairingUiState,
    onWifiSettingsClick: () -> Unit,
    onNotificationSettingsClick: () -> Unit,
    onLocalNetworkPermissionClick: () -> Unit
) {
    Column {
        if (!uiState.hasLocalNetworkPermission) {
            PairingExplanationRow(
                text = stringResource(id = R.string.pairing_missing_local_network_permission),
                icon = R.drawable.ic_warning,
                onClick = onLocalNetworkPermissionClick
            )
        }

        if (!uiState.hasNotificationsPermission) {
            PairingExplanationRow(
                text = stringResource(R.string.no_notifications),
                icon = R.drawable.ic_warning,
                onClick = onNotificationSettingsClick
            )
        }

        if (!uiState.hasLocalNetworkPermission || !uiState.hasNotificationsPermission) {
            return
        }

        if (uiState.hasDuplicateNames) {
            DuplicateNamesWarning()
        }

        val someDevicesReachable = uiState.available.isNotEmpty() || uiState.connected.isNotEmpty()

        if (someDevicesReachable || uiState.isWifiAvailable) {
            if (!uiState.isTrustedNetwork) {
                PairingExplanationRow(
                    text = stringResource(R.string.on_non_trusted_message),
                    icon = R.drawable.ic_warning
                )
            }
        } else {
            PairingExplanationRow(
                text = stringResource(R.string.no_wifi),
                icon = R.drawable.ic_wifi,
                onClick = onWifiSettingsClick
            )
        }
    }
}

@Composable
fun PairingExplanationRow(
    text: String,
    icon: Int? = null,
    onClick: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Image(
                painter = painterResource(id = icon),
                contentDescription = null,
                colorFilter = ColorFilter.tint(color = MaterialTheme.colorScheme.onSurfaceVariant)
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        KdeBodyMediumText(
            text = text,
            onClick = { onClick?.invoke() }
        )
    }
}

@Composable
fun DuplicateNamesWarning() {
    PairingExplanationRow(
        text = stringResource(id = R.string.pairing_duplicate_names),
        icon = R.drawable.ic_warning,
    )
}

@Composable
private fun CardContent(
    device: DeviceUiModel,
    onClick: (String) -> Unit,
    onAction: (Plugin.PluginUiButton) -> Unit = {}
) {
    KdeCard(
        modifier = Modifier.fillMaxWidth(),
        content = {
            PairingScreenCardContent(device = device, onAction = onAction)
        },
        onClick = { onClick(device.id) }
    )
}

@Composable
private fun PairingScreenCardContent(device: DeviceUiModel, onAction: (Plugin.PluginUiButton) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp)
            .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (device.icon > 0) {
            PebbleIcon(
                icon = device.icon,
                pebble = Pebble.of(device.id),
                background = if (device.isReachable) colors.primaryContainer else colors.surface,
                tint = if (device.isReachable) colors.onPrimaryContainer else colors.onSurfaceVariant
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp)
        ) {
            Text(
                text = device.name,
                style = MaterialTheme.typography.titleMedium,
                color = if (device.isReachable) colors.onSurface else colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = device.status(),
                style = MaterialTheme.typography.bodySmall,
                color = if (device.summaryRes > 0) colors.error else colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        for (action in device.actions) {
            IconButton(onClick = { onAction(action) }) {
                Icon(
                    painter = painterResource(id = action.iconRes),
                    contentDescription = action.name,
                    tint = colors.primary
                )
            }
        }
        if (device.isReachable && !device.isPaired) {
            // The whole card does the same.
            Text(
                text = stringResource(id = R.string.device_card_pair),
                style = MaterialTheme.typography.labelLarge,
                color = colors.primary,
                modifier = Modifier.padding(end = 10.dp)
            )
        }
    }
}

@Composable
private fun DeviceUiModel.status(): String = when {
    summaryRes > 0 -> stringResource(id = summaryRes)
    !isReachable -> stringResource(id = R.string.device_status_away)
    !isPaired -> stringResource(id = R.string.device_status_nearby)
    battery == null -> stringResource(id = R.string.device_status_connected)
    isCharging -> stringResource(id = R.string.device_status_charging, battery)
    else -> stringResource(id = R.string.device_status_battery, battery)
}

@KdeThemePreviews
@Composable
private fun PreviewCompose() {
    KdeTheme(context = LocalContext.current) {
        val lazyListState = rememberLazyListState()
        val pullRefreshState = rememberPullToRefreshState()

        PairingScreenContent(
            lazyListState = lazyListState,
            pullRefreshState = pullRefreshState,
            uiState = PairingUiState(
                isWifiAvailable = true,
                hasNotificationsPermission = true,
                hasLocalNetworkPermission = true,
                isTrustedNetwork = true,
                hasDuplicateNames = true,
                connected = emptyList(),
                available = listOf(
                    DeviceUiModel(
                        id = "_2504584b_6aa2_3cd6_bd1b_5e958aa6cd23_",
                        icon = R.drawable.ic_device_laptop_32dp,
                        name = "Device 1",
                        summaryRes = 0,
                        isReachable = true,
                        isPaired = false
                    ), DeviceUiModel(
                        id = "_2504584b_6aa2_3cd6_bd1b_5e958aa6cd24_",
                        icon = R.drawable.ic_device_desktop_32dp,
                        name = "Device 2",
                        summaryRes = R.string.protocol_version_newer,
                        isReachable = true,
                        isPaired = false
                    )
                ),
                remembered = emptyList(),
                isRefreshing = false
            ),
            onClick = { /* Do nothing */ },
            onWifiSettingsClick = { /* Do nothing */ },
            onNotificationSettingsClick = { /* Do nothing */ },
            onLocalNetworkPermissionClick = { /* Do nothing */ },
            onRefresh = { /* Do nothing */ }
        )
    }
}
