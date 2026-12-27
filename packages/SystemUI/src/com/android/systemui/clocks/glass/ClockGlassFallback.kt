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
import android.graphics.Point
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.util.Log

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

/**
 * The part of the stored [which] wallpaper a [width] x [height] screen shows, or null to centre
 * it.
 */
fun glassWallpaperRegion(wm: WallpaperManager, which: Int, width: Int, height: Int): Rect? =
    runCatching { wm.getBitmapCrops(listOf(Point(width, height)), which, false).firstOrNull() }
        .onFailure { Log.w("ClockGlass", "Cannot read the wallpaper crop", it) }
        .getOrNull()
        ?.takeIf { !it.isEmpty }

/** [source] cropped to fill [width] x [height] around [region], or the whole picture when null. */
fun glassCropToFill(source: Bitmap, width: Int, height: Int, region: RectF? = null): Bitmap {
    val raw =
        if (source.config == Bitmap.Config.HARDWARE) source.copy(Bitmap.Config.ARGB_8888, false)
        else source
    val area = RectF(0f, 0f, raw.width.toFloat(), raw.height.toFloat())
    if (region != null && !area.intersect(region)) area.set(0f, 0f, raw.width.toFloat(), raw.height.toFloat())
    val scale = maxOf(width.toFloat() / area.width(), height.toFloat() / area.height())
    val w = raw.width * scale
    val h = raw.height * scale
    val left = width / 2f - area.centerX() * scale
    val top = height / 2f - area.centerY() * scale
    return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
        Canvas(it).apply {
            drawColor(Color.BLACK)
            drawBitmap(
                raw,
                null,
                RectF(left, top, left + w, top + h),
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
