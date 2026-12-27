/*
 * SPDX-FileCopyrightText: 2026 Project PenguinOS
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.penguin

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first

// A tall clock is never scaled below this, however little room is left.
private const val MinClockFit = 0.3f

/** Time constant of the fit, in ms. */
private const val ClockFitTauMs = 55f

/**
 * Scales the clock down so that it and [reserve] pixels under it fit the column. [unbounded]
 * measures it at its natural height, as custom clocks draw past theirs.
 */
fun Modifier.fitClockAbove(unbounded: Boolean, reserve: () -> Float): Modifier = composed {
    var scale by remember { mutableFloatStateOf(1f) }
    var target by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(Unit) {
        // Restarting an animation for each new target lost a frame each time.
        var last = 0L
        while (true) {
            if (scale == target) {
                snapshotFlow { target }.first { it != scale }
                last = 0L
            }
            withFrameNanos { now ->
                val dt = if (last == 0L) 8f else ((now - last) / 1_000_000f).coerceIn(1f, 48f)
                last = now
                val next = scale + (target - scale) * (1f - exp(-dt / ClockFitTauMs))
                scale = if (abs(target - next) < 0.001f) target else next
            }
        }
    }
    layout { measurable, constraints ->
        val placeable =
            measurable.measure(
                constraints.copy(
                    minHeight = 0,
                    maxHeight = if (unbounded) Constraints.Infinity else constraints.maxHeight,
                )
            )
        target =
            if (!constraints.hasBoundedHeight || placeable.height <= 0) 1f
            else
                ((constraints.maxHeight - reserve()) / placeable.height).coerceIn(MinClockFit, 1f)
        val fit = scale
        layout(placeable.width, (placeable.height * fit).roundToInt()) {
            placeable.placeWithLayer(0, 0) {
                scaleX = fit
                scaleY = fit
                transformOrigin = TransformOrigin(0.5f, 0f)
            }
        }
    }
}
