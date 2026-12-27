/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.penguin

import android.graphics.Rect
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

interface LockscreenClockFace {
    val isEnabled: Boolean

    val cosUnlock: Boolean

    val launcherUnderneath: Boolean

    @Composable fun Placeholder(large: Boolean, modifier: Modifier)

    /** The face has to fade outside [glass], which bends by how solid the digits are. */
    @Composable fun Overlay(alpha: () -> Float, unlocking: () -> Float, glass: Modifier)

    /** Parts of the face drawn outside the clock glass, such as a date kept clear of it. */
    @Composable fun Extras(alpha: () -> Float, unlocking: () -> Float) {}

    fun handoff(): Handoff?

    fun onHandedOff()

    /** Return drawing ownership when the launcher animation ends or is cancelled. */
    fun onHandoffFinished() {}

    data class Handoff(val bounds: Rect, val fontHeight: Int)

    /** Reaches the launcher's clock; set by the in-window unlock animation manager. */
    var launcherLink: LauncherLink?
        get() = null
        set(_) {}

    interface LauncherLink {
        /** False without a launcher. */
        fun requestClock(): Boolean

        fun setClockHidden(hidden: Boolean)
    }
}
