/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.clocks.glass

import android.graphics.Bitmap
import android.graphics.Color
import com.google.ux.material.libmonet.hct.Hct

/** Pixels lighter than this, of 255, count as light. */
private const val LIGHT_LUMA = 64
/** A picture with less than this share of light pixels is dark. */
private const val DARK_SHARE = 0.25f
/** Between these lumas a pixel fades from the light's colour to its own. */
private const val LIFT_FROM = 25f
private const val LIFT_TO = 100f
private const val LIGHT_TONE = 70.0

private fun luma(c: Int) = (Color.red(c) * 77 + Color.green(c) * 150 + Color.blue(c) * 29) shr 8

/**
 * Glass over the black of a dark wallpaper would leave a black clock, so it takes the colour of
 * the picture's lights. May change [picture].
 */
fun litForClock(picture: Bitmap): Bitmap {
    val pixels = IntArray(picture.width * picture.height)
    picture.getPixels(pixels, 0, picture.width, 0, 0, picture.width, picture.height)
    var light = 0
    var red = 0.0
    var green = 0.0
    var blue = 0.0
    var total = 0.0
    for (c in pixels) {
        val l = luma(c)
        if (l < LIGHT_LUMA) continue
        light++
        val weight = l.toDouble() * l * l
        red += Color.red(c) * weight
        green += Color.green(c) * weight
        blue += Color.blue(c) * weight
        total += weight
    }
    if (light >= pixels.size * DARK_SHARE) return picture
    val seed =
        if (total == 0.0) Color.GRAY
        else Color.rgb((red / total).toInt(), (green / total).toInt(), (blue / total).toInt())
    val hct = Hct.fromInt(seed)
    val fill = Hct.from(hct.hue, hct.chroma, LIGHT_TONE).toInt()
    val r = Color.red(fill)
    val g = Color.green(fill)
    val b = Color.blue(fill)
    for (i in pixels.indices) {
        val c = pixels[i]
        val t = ((luma(c) - LIFT_FROM) / (LIFT_TO - LIFT_FROM)).coerceIn(0f, 1f)
        val own = t * t * (3f - 2f * t)
        if (own == 1f) continue
        pixels[i] =
            Color.rgb(
                (r + (Color.red(c) - r) * own).toInt(),
                (g + (Color.green(c) - g) * own).toInt(),
                (b + (Color.blue(c) - b) * own).toInt(),
            )
    }
    val target = if (picture.isMutable) picture else picture.copy(Bitmap.Config.ARGB_8888, true)
    target.setPixels(pixels, 0, target.width, 0, 0, target.width, target.height)
    return target
}
