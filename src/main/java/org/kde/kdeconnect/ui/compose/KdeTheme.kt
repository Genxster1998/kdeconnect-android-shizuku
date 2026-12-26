/*
 * SPDX-FileCopyrightText: 2024 Albert Vaca Cintora <albertvaka@gmail.com>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */

package org.kde.kdeconnect.ui.compose

import android.content.Context
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Older phones have no colours of their own, so these are the ones of Domo's icon.
private val domoLight = lightColorScheme(
    primary = Color(0xFF00714A),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFB9F0D3),
    onPrimaryContainer = Color(0xFF002114),
    secondaryContainer = Color(0xFFD5E8DC),
    onSecondaryContainer = Color(0xFF0C1F16),
)
private val domoDark = darkColorScheme(
    primary = Color(0xFF6BDBA5),
    onPrimary = Color(0xFF003824),
    primaryContainer = Color(0xFF005236),
    onPrimaryContainer = Color(0xFFB9F0D3),
    secondaryContainer = Color(0xFF33473C),
    onSecondaryContainer = Color(0xFFD5E8DC),
)

@Composable
fun KdeTheme(context : Context, content: @Composable () -> Unit) {
    val colorScheme = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        when (isSystemInDarkTheme()) {
            true -> dynamicDarkColorScheme(context)
            false -> dynamicLightColorScheme(context)
        }
    } else {
        when (isSystemInDarkTheme()) {
            true -> domoDark
            false -> domoLight
        }
    }
    MaterialTheme(
        colorScheme = colorScheme,
        content = content,
    )
}
