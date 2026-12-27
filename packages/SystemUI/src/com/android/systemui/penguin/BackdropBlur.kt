/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.penguin

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.android.systemui.qs.shared.style.LiquidGlassTune
import com.android.systemui.statusbar.BlurUtils
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The blur behind the glass in the shade window. A glass region with a smaller radius would show a
 * sharp hole in it.
 */
object BackdropBlur {
    private var windowRadius by mutableIntStateOf(0)
    private val listeners = CopyOnWriteArrayList<Runnable>()

    init {
        val notify = Runnable { listeners.forEach { it.run() } }
        CornerGlass.addListener(notify)
        CosShadeBackdrop.addListener(notify)
    }

    @JvmStatic
    fun radius(): Int =
        maxOf(
            windowRadius,
            if (CornerGlass.active) BlurUtils.instance?.cornerBlurRadius ?: 0 else 0,
            if (CosShadeBackdrop.active) cosPanelRadius() else 0,
        )

    fun cosPanelRadius(): Int =
        (LiquidGlassTune.f("cos_panel_blur", 62.0f) *
                (BlurUtils.instance?.blurPercentage ?: 100) / 100f)
            .toInt()

    fun onWindowBlurApplied(radius: Int) {
        if (windowRadius == radius) return
        windowRadius = radius
        listeners.forEach { it.run() }
    }

    @JvmStatic
    fun addListener(listener: Runnable) {
        listeners += listener
    }

    @JvmStatic
    fun removeListener(listener: Runnable) {
        listeners -= listener
    }
}
