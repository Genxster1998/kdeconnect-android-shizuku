/*
 * SPDX-FileCopyrightText: 2026 Genxster1998
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */

package org.kde.kdeconnect.ui.compose.screen.pairing

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.kde.kdeconnect.ui.compose.components.Pebble
import org.kde.kdeconnect.ui.compose.components.PebbleIcon
import org.kde.kdeconnect_tp.R

private const val SEARCH_MILLIS = 15_000L

/** In place of an empty list: ripples from this phone, for as long as it looks around. */
@Composable
fun SearchingDevices(onRefresh: () -> Unit, onScanCode: () -> Unit) {
    var round by remember { mutableIntStateOf(0) }
    var isSearching by remember { mutableStateOf(true) }
    LaunchedEffect(round) {
        isSearching = true
        delay(SEARCH_MILLIS)
        isSearching = false
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .height(260.dp)
                .clipToBounds()
        ) {
            // Nothing moves, and nothing takes power, when it's over.
            if (isSearching) Ripples()
            PebbleIcon(icon = R.drawable.ic_device_phone_32dp, pebble = Pebble.COOKIE, size = 76.dp)
        }
        Text(
            text = stringResource(id = if (isSearching) R.string.searching_devices else R.string.searching_devices_over),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = stringResource(id = R.string.searching_devices_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 28.dp, vertical = 6.dp)
        )
        // Keeps its place, so that nothing jumps.
        Row(
            modifier = Modifier.height(56.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilledTonalButton(onClick = onScanCode) { Text(text = stringResource(id = R.string.scan_code)) }
            if (!isSearching) {
                OutlinedButton(onClick = {
                    round += 1
                    onRefresh()
                }) {
                    Text(text = stringResource(id = R.string.search_again))
                }
            }
        }
    }
}

@Composable
private fun Ripples() {
    val color = MaterialTheme.colorScheme.primary
    val phase by rememberInfiniteTransition(label = "ripples").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 3600, easing = LinearEasing)),
        label = "ripple"
    )
    Canvas(
        modifier = Modifier
            .fillMaxSize()
            // Fades out above the text.
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(
                    brush = Brush.verticalGradient(0f to Color.Transparent, 0.12f to Color.Black, 0.8f to Color.Black, 1f to Color.Transparent),
                    blendMode = BlendMode.DstIn
                )
            }
    ) {
        val start = 38.dp.toPx()
        val reach = size.width / 2
        for (index in 0 until 3) {
            val way = (phase + index / 3f) % 1f
            val radius = start + (reach - start) * way
            val strength = (1 - way) * (1 - way)
            drawCircle(color = color, radius = radius, alpha = strength * 0.1f)
            drawCircle(color = color, radius = radius, alpha = strength * 0.6f, style = Stroke(width = 1.2.dp.toPx()))
        }
    }
}
