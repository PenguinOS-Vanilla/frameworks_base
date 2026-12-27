/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.penguin

import com.android.internal.graphics.drawable.BackgroundBlurDrawable

/** Does nothing on a framework without [BackgroundBlurDrawable.setDepth]. */
object BlurDepth {
    private val supported =
        runCatching {
                BackgroundBlurDrawable::class.java.getMethod("setDepth", Int::class.javaPrimitiveType)
            }
            .isSuccess

    @JvmStatic
    fun set(blur: BackgroundBlurDrawable, depth: Int) {
        if (supported) blur.setDepth(depth)
    }
}
