/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.keyguard.ui.composable.elements

import androidx.compose.runtime.Composable
import kotlin.math.abs
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.findRootCoordinates

/**
 * Where the large clock content (face and date row) ends, in root coordinates.
 */
@Stable
class LargeClockContentBottom {
    private val bottoms = mutableStateMapOf<Any, Float>()

    /** The lowest bottom edge of the reported parts, or null when nothing is reported. */
    val bottom: Float?
        get() = bottoms.values.maxOrNull()

    internal fun report(part: Any, bottom: Float) {
        if (bottoms[part] != bottom) bottoms[part] = bottom
    }

    internal fun remove(part: Any) {
        bottoms.remove(part)
    }
}

/** The collector for the large clock that is being laid out, if its bottom matters. */
val LocalLargeClockContentBottom = compositionLocalOf<LargeClockContentBottom?> { null }

/**
 * Reports the bottom edge of this part of the large clock to [LocalLargeClockContentBottom].
 */
@Composable
fun Modifier.largeClockContentPart(): Modifier {
    val collector = LocalLargeClockContentBottom.current ?: return this
    val part = remember { Any() }
    DisposableEffect(collector) { onDispose { collector.remove(part) } }
    // The unclipped bounds take the clock's fit scale into account, unlike position plus
    // size, and reach past the clock area when the content does.
    return onGloballyPositioned {
        val bottom = it.findRootCoordinates().localBoundingBoxOf(it, clipBounds = false).bottom
        collector.report(part, bottom)
    }
}

/** The smallest the large clock is scaled to, to leave notifications room under it. */
private const val MIN_FIT_SCALE = 0.55f

/** The scale that fits the large clock content into its area, as laid out and as drawn. */
@Stable
class ClockFitScale {
    /** Top of the clock area in root coordinates, before the scale. */
    var areaTop by mutableFloatStateOf(Float.NaN)
    internal var target by mutableFloatStateOf(1f)
    internal var shownState: State<Float> = mutableFloatStateOf(1f)

    /** The scale drawn now, following [target]. */
    val shown: Float
        get() = shownState.value
}

/** The large clock's fit scale while [active], animated with [animationSpec]. */
@Composable
fun rememberClockFitScale(active: Boolean, animationSpec: AnimationSpec<Float>): ClockFitScale {
    val fit = remember { ClockFitScale() }
    fit.shownState =
        animateFloatAsState(
            if (active) fit.target else 1f,
            animationSpec,
            label = "LargeClockFitScale",
        )
    return fit
}

/** Sets [fit] so the large clock content ends within [areaHeightPx]. */
@Composable
fun FitLargeClock(fit: ClockFitScale, content: LargeClockContentBottom, areaHeightPx: Float) {
    LaunchedEffect(fit, content, areaHeightPx) {
        snapshotFlow { Triple(content.bottom, fit.areaTop, fit.shown) }
            .collect { (bottom, top, shown) ->
                // Measure only at rest, where the reported bottom was drawn at this scale.
                if (bottom == null || top.isNaN() || abs(shown - fit.target) > 0.001f) {
                    return@collect
                }
                val natural = (bottom - top) / shown
                if (natural <= 0f) return@collect
                val target = (areaHeightPx / natural).coerceIn(MIN_FIT_SCALE, 1f)
                if (abs(target - fit.target) > 0.01f) fit.target = target
            }
    }
}

/**
 * The large clock's fit scale, applied inside the clock element so scene transitions place it
 * correctly.
 */
val LocalLargeClockScale = compositionLocalOf<(() -> Float)?> { null }

/** Draws this large clock content at [scale], from its top center. */
fun Modifier.largeClockScale(scale: (() -> Float)?): Modifier =
    if (scale == null) {
        this
    } else {
        graphicsLayer {
            val s = scale()
            scaleX = s
            scaleY = s
            transformOrigin = TransformOrigin(0.5f, 0f)
        }
    }
