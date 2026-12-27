/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.compose.gesture.effect

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt

/** The scroll bounce [android.widget.EdgeEffect] gives the lists of every app. */
object ScrollBounce {
    private data class Values(
        val enabled: Boolean = true,
        val stiffness: Float = 200f,
        val damping: Float = 1f,
        val stretch: Float = 0.3f,
        val velocity: Float = 0.25f,
    )

    private var values by mutableStateOf(Values())
    private var observing = false

    val enabled: Boolean
        get() = values.enabled

    val stiffness: Float
        get() = values.stiffness

    val damping: Float
        get() = values.damping

    val spring: SpringSpec<Float>
        get() = spring(values.damping, values.stiffness, visibilityThreshold = 0.5f)

    /** Resisted offset for a pull of [distance] over content [extent] tall. */
    fun offset(distance: Float, extent: Float): Float {
        val limit = extent * values.stretch
        if (limit <= 0f) return 0f
        val resisted = abs(distance) * 0.5f
        return distance.sign * limit * resisted / (limit + resisted)
    }

    fun flingVelocity(velocity: Float, extent: Float): Float {
        // The pull distance is about twice the drawn offset.
        val maximum = 2f * extent * values.stretch * sqrt(values.stiffness)
        return (2f * velocity * values.velocity).coerceIn(-maximum, maximum)
    }

    internal fun observe(context: Context) {
        if (observing) return
        observing = true
        val resolver = (context.applicationContext ?: context).contentResolver
        fun read() {
            fun int(key: String, default: Int, min: Int, max: Int) =
                Settings.System.getInt(resolver, key, default).coerceIn(min, max)
            values =
                Values(
                    enabled = int("settings_spring_scroll", 1, 0, 1) != 0,
                    stiffness = int("settings_scroll_stiffness", 200, 50, 1000).toFloat(),
                    damping = int("settings_scroll_damping", 100, 20, 100) / 100f,
                    stretch = int("settings_scroll_stretch", 30, 5, 30) / 100f,
                    velocity = int("settings_scroll_velocity", 25, 0, 100) / 100f,
                )
        }
        val observer =
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = read()
            }
        for (key in
            listOf(
                "settings_spring_scroll",
                "settings_scroll_stiffness",
                "settings_scroll_damping",
                "settings_scroll_stretch",
                "settings_scroll_velocity",
            )) {
            resolver.registerContentObserver(Settings.System.getUriFor(key), false, observer)
        }
        read()
    }
}

@Composable
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal fun scrollBounceSpec(): AnimationSpec<Float> {
    val context = LocalContext.current
    remember(context) { ScrollBounce.observe(context) }
    return if (ScrollBounce.enabled) ScrollBounce.spring
    else MaterialTheme.motionScheme.slowSpatialSpec()
}
