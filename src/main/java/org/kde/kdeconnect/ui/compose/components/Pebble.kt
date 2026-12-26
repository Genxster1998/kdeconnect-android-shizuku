/*
 * SPDX-FileCopyrightText: 2026 Genxster1998
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */

package org.kde.kdeconnect.ui.compose.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Soft shapes for devices, the same as in Domo for the Mac. */
enum class Pebble : Shape {
    PEBBLE, TEARDROP, CIRCLE, SQUIRCLE, SIX_EDGED, CLOVER, COOKIE;

    /** How far the edge is from the middle in that direction. */
    private fun reach(way: Double): Double {
        /** Between a circle (2) and a square. */
        fun square(power: Double) = (abs(cos(way)).pow(power) + abs(sin(way)).pow(power)).pow(-1 / power)
        return when (this) {
            PEBBLE -> 0.92 * (1 + 0.07 * cos(2 * way + 0.5) + 0.045 * cos(3 * way + 1.2))
            // Round, but for the corner at the top right.
            TEARDROP -> if (cos(way) > 0 && sin(way) < 0) square(7.0) * 0.95 else 0.95
            CIRCLE -> 0.97
            SQUIRCLE -> 0.92 * square(4.0)
            SIX_EDGED -> 0.93 * (1 + 0.075 * cos(6 * way))
            CLOVER -> 0.95 * (1 - 0.105 * cos(4 * way))
            COOKIE -> 0.945 * (1 + 0.055 * cos(8 * way))
        }
    }

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val radius = min(size.width, size.height) / 2
        val path = Path()
        for (step in 0 until STEPS) {
            val way = step * 2 * PI / STEPS
            val length = radius * reach(way)
            val x = (size.width / 2 + length * cos(way)).toFloat()
            val y = (size.height / 2 + length * sin(way)).toFloat()
            if (step == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return Outline.Generic(path)
    }

    companion object {
        private const val STEPS = 120

        /** Always the same one for a device. */
        fun of(id: String): Pebble = entries[Math.floorMod(id.hashCode(), entries.size)]
    }
}

@Composable
fun PebbleIcon(
    icon: Int,
    pebble: Pebble,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    background: Color = MaterialTheme.colorScheme.primaryContainer,
    tint: Color = MaterialTheme.colorScheme.onPrimaryContainer,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .background(color = background, shape = pebble)
    ) {
        Icon(
            painter = painterResource(id = icon),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(size * 0.5f)
        )
    }
}
