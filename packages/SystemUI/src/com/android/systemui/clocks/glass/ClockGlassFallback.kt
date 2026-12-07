/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.clocks.glass

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * A picture for the clock glass when the wallpaper has none: its drawable, thumbnail or colours.
 */
fun glassFallbackPicture(context: Context, width: Int, height: Int, lock: Boolean = true): Bitmap {
    val wm = context.getSystemService(WallpaperManager::class.java)
    val which =
        if (lock && wm != null && wm.getWallpaperId(WallpaperManager.FLAG_LOCK) >= 0) {
            WallpaperManager.FLAG_LOCK
        } else WallpaperManager.FLAG_SYSTEM
    val live = wm?.let { runCatching { it.getWallpaperInfo(which) }.getOrNull() }
    val drawable =
        if (live != null) runCatching { live.loadThumbnail(context.packageManager) }.getOrNull()
        else wm?.let { runCatching { it.getDrawable(which) }.getOrNull() }
    drawable?.let { d -> runCatching { return fill(d, width, height) } }
    val colors = wm?.let { runCatching { it.getWallpaperColors(which) }.getOrNull() }
    val top = colors?.primaryColor?.toArgb() ?: 0xFF5C5F66.toInt()
    val bottom = (colors?.secondaryColor ?: colors?.primaryColor)?.toArgb() ?: 0xFF2B2D31.toInt()
    return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
        val paint = Paint()
        paint.shader =
            LinearGradient(0f, 0f, 0f, height.toFloat(), top, bottom, Shader.TileMode.CLAMP)
        Canvas(it).drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
    }
}

/** [source] cropped to fill [width] x [height] around its centre, as the wallpaper is shown. */
fun glassCropToFill(source: Bitmap, width: Int, height: Int): Bitmap {
    val raw =
        if (source.config == Bitmap.Config.HARDWARE) source.copy(Bitmap.Config.ARGB_8888, false)
        else source
    val scale = maxOf(width.toFloat() / raw.width, height.toFloat() / raw.height)
    val w = raw.width * scale
    val h = raw.height * scale
    return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
        Canvas(it).apply {
            drawColor(Color.BLACK)
            drawBitmap(
                raw,
                null,
                RectF((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f),
                Paint(Paint.FILTER_BITMAP_FLAG),
            )
        }
        if (raw !== source) raw.recycle()
    }
}

private fun fill(drawable: Drawable, width: Int, height: Int): Bitmap {
    val iw = drawable.intrinsicWidth
    val ih = drawable.intrinsicHeight
    return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
        val canvas = Canvas(it)
        canvas.drawColor(Color.BLACK)
        if (iw > 0 && ih > 0) {
            val scale = maxOf(width.toFloat() / iw, height.toFloat() / ih)
            val w = iw * scale
            val h = ih * scale
            drawable.setBounds(
                ((width - w) / 2f).toInt(),
                ((height - h) / 2f).toInt(),
                ((width + w) / 2f).toInt(),
                ((height + h) / 2f).toInt(),
            )
        } else drawable.setBounds(0, 0, width, height)
        drawable.draw(canvas)
    }
}
