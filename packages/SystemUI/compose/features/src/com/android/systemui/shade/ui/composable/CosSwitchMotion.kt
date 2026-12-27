/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.shade.ui.composable

import androidx.compose.runtime.mutableLongStateOf
import com.android.systemui.penguin.LocalLunarisSwitchArc
import com.android.systemui.penguin.SwitchRowOffsets
import com.android.systemui.penguin.lunarisSwitchRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlinx.coroutines.flow.first

/** The sideways motion of a shade panel and its rows, which chase it on springs like in ColorOS. */
class CosSwitchMotion {
    var offset by mutableFloatStateOf(0f)
        private set

    var active by mutableStateOf(false)
        private set

    private var away = 0f

    /** The offset of a switch that has begun but is not [active] yet, or null. */
    var starting: () -> Float? = { null }

    /** Valid from the first frame of a switch, before [offset] follows it. */
    val position: Float
        get() = (if (active) offset else starting() ?: 0f) + rebound

    /** How far the panel gives past its place after it arrives, in pixels. */
    var rebound by mutableFloatStateOf(0f)
    var dragging by mutableStateOf(false)
        private set

    var moving by mutableStateOf(false)
        private set

    var frame by mutableLongStateOf(0L)
        private set

    private class Band {
        var position = 0f
        var velocity = 0f
    }

    private val bands = Array(BANDS) { Band() }
    private var height = 1f
    private var rowHeight = 1f

    private val target: Float
        get() = offset + rebound

    val rows = SwitchRowOffsets { y ->
        frame
        if (!moving) return@SwitchRowOffsets 0f
        val at = (y / height * BANDS - 0.5f).coerceIn(0f, BANDS - 1f)
        val low = at.toInt()
        val high = min(low + 1, BANDS - 1)
        val position =
            bands[low].position + (bands[high].position - bands[low].position) * (at - low)
        // Rows still trailing when the panel hides would vanish over the other one.
        (position - target) * (1f - away)
    }

    suspend fun drive(rootHeight: () -> Float, rowHeight: Float) {
        this.rowHeight = rowHeight.coerceAtLeast(1f)
        while (true) {
            snapshotFlow { active || rebound != 0f }.first { it }
            height = rootHeight().coerceAtLeast(1f)
            alignRows()
            moving = true
            try {
                var last = withFrameNanos { it }
                while (active || rebound != 0f || !settled()) {
                    withFrameNanos { now ->
                        var dt = ((now - last) / 1e9f).coerceIn(0f, 0.05f)
                        last = now
                        while (dt > 0f) {
                            val step = min(dt, 1f / 480f)
                            bands.forEachIndexed { i, band -> step(band, i, step) }
                            dt -= step
                        }
                        frame = now
                    }
                }
            } finally {
                moving = false
            }
        }
    }

    /** A null [offset] puts the panel at rest. */
    fun follow(offset: Float?, dragging: Boolean, away: Float = 0f) {
        val moved = (offset ?: 0f) - this.offset
        val jumped = active != (offset != null) && abs(moved) > rowHeight
        active = offset != null
        this.offset = offset ?: 0f
        this.dragging = dragging
        this.away = away.coerceIn(0f, 1f)
        // A panel composed off screen jumps between its place and the edge; don't chase that.
        if (jumped) alignRows()
    }

    private fun alignRows() {
        for (band in bands) {
            band.position = target
            band.velocity = 0f
        }
    }

    private fun settled() =
        bands.all { abs(it.position - target) < 0.5f && abs(it.velocity) < SETTLED_SPEED }

    private fun step(band: Band, index: Int, dt: Float) {
        val center = (index + 0.5f) / BANDS * height
        val rowsAway = abs(center - fingerY) / rowHeight
        val response =
            if (dragging) min(DRAG_RESPONSE + ROW_RESPONSE * rowsAway, MAX_RESPONSE)
            else min(RELEASE_RESPONSE + ROW_RESPONSE * rowsAway, MAX_RESPONSE)
        val omega = (2 * PI / response).toFloat()
        val pull = -omega * omega * (band.position - target) - 2f * DAMPING * omega * band.velocity
        band.velocity += pull * dt
        band.position += band.velocity * dt
    }

    companion object {
        /** Height of the last touch, shared: the panel switched to never sees the finger. */
        var fingerY = 0f

        private const val BANDS = 24
        private const val SETTLED_SPEED = 20f
        // The row under the finger stays with it; ColorOS' rows trail by 5 ms more each.
        private const val DRAG_RESPONSE = 0.06f
        private const val RELEASE_RESPONSE = 0.12f
        private const val ROW_RESPONSE = 0.02f
        private const val MAX_RESPONSE = 0.3f
        private const val DAMPING = 0.75f
    }
}

val LocalCosSwitchMotion = staticCompositionLocalOf<CosSwitchMotion?> { null }

@Composable
fun Modifier.cosSwitchRow(): Modifier =
    this.lunarisSwitchRow(LocalLunarisSwitchArc.current)
