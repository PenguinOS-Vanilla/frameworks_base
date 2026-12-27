/*
 * SPDX-FileCopyrightText: 2026 Project PenguinOS
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.clocks

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.util.Log
import android.util.LruCache
import com.android.systemui.clocks.glass.ClockGlassStyle
import com.android.systemui.clocks.glass.ClockGlassWallpaper
import com.google.ux.material.libmonet.dynamiccolor.MaterialDynamicColors
import com.google.ux.material.libmonet.hct.Hct
import com.google.ux.material.libmonet.scheme.SchemeContent
import java.lang.ref.WeakReference
import java.util.concurrent.Executors

/** The clock colour ColorOS picks from the wallpaper behind the clock. */
object ClockWallpaperColor {
    private const val TAG = "ClockWallpaperColor"
    /** Mean luma, of 255, from which the wallpaper counts as bright. */
    private const val BRIGHT_LUMA = 196
    /** The wallpaper is sampled at this fraction of the screen's size. */
    private const val SAMPLE = 4
    /** The region is widened to this grid, so a new minute does not pick a new colour. */
    private const val COLUMNS = 8
    private const val ROWS = 16
    private const val BEHIND_SAMPLE = 48
    /** HCT tones, of 100, for text beside the clock glass. */
    private const val LIGHT_TEXT_CONTRAST = 20.0
    private const val MIN_LIGHT_TONE = 72.0

    private data class Picture(val user: Int, val width: Int, val height: Int, val display: Int,
        val which: Int, val version: Int)
    private data class Key(val picture: Picture, val region: Rect)
    private class Result(val color: Int?)

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val results = LruCache<Key, Result>(8)
    private val pending = mutableSetOf<Key>()
    private val shown = mutableMapOf<Int, Int>()
    private val listeners = mutableSetOf<Runnable>()
    private var version = 0
    private val wallpaperChanged = Runnable {
        if (version != ClockGlassWallpaper.version) {
            version = ClockGlassWallpaper.version
            notifyListeners()
        }
    }

    private class Behind(val picture: WeakReference<Bitmap>, val area: Rect, val color: Int)
    private var lastBehind: Behind? = null

    // Only the worker touches these.
    private var sampled: Picture? = null
    private var sample: Bitmap? = null

    fun listen(context: Context, listener: Runnable) {
        ClockGlassWallpaper.listen(context, wallpaperChanged)
        listeners.add(listener)
    }

    fun unlisten(listener: Runnable) {
        listeners.remove(listener)
    }

    private fun notifyListeners() = listeners.toList().forEach { it.run() }

    /**
     * The last known colour, if any, until the wallpaper is read; listeners are told when it is.
     */
    fun get(context: Context, user: Int, which: Int, region: Rect?): Int? {
        if (region == null) return shown[which]
        val metrics = context.resources.displayMetrics
        val width = metrics.widthPixels.coerceAtLeast(1)
        val height = metrics.heightPixels.coerceAtLeast(1)
        val display = runCatching { context.display?.displayId ?: 0 }.getOrDefault(0)
        val area = snap(region, width, height) ?: return shown[which]
        val key = Key(Picture(user, width, height, display, which, ClockGlassWallpaper.version), area)
        results.get(key)?.let { result ->
            result.color?.let { shown[which] = it }
            return result.color
        }
        if (!pending.add(key)) return shown[which]
        val app = context.applicationContext ?: context
        worker.execute {
            val color =
                runCatching { read(app.createContextAsUser(UserHandle.of(user), 0), key) }
                    .onFailure { Log.w(TAG, "Cannot read the wallpaper colour", it) }
                    .getOrNull()
            main.post {
                pending.remove(key)
                results.put(key, Result(color))
                notifyListeners()
            }
        }
        return shown[which]
    }

    fun behind(picture: Bitmap, region: Rect, width: Int, height: Int): Int? {
        val area = snap(region, width.coerceAtLeast(1), height.coerceAtLeast(1)) ?: return null
        lastBehind?.let { if (it.picture.get() === picture && it.area == area) return it.color }
        val part = Rect(area.left * picture.width / width, area.top * picture.height / height,
            area.right * picture.width / width, area.bottom * picture.height / height)
        if (!part.intersect(0, 0, picture.width, picture.height)) return null
        val crop = Bitmap.createBitmap(picture, part.left, part.top, part.width(), part.height())
        val color =
            besideGlass(Bitmap.createScaledBitmap(crop, BEHIND_SAMPLE, BEHIND_SAMPLE, true))
        lastBehind = Behind(WeakReference(picture), area, color)
        return color
    }

    private fun snap(region: Rect, width: Int, height: Int): Rect? {
        val cellW = (width / COLUMNS).coerceAtLeast(1)
        val cellH = (height / ROWS).coerceAtLeast(1)
        val area = Rect(
            Math.floorDiv(region.left, cellW) * cellW,
            Math.floorDiv(region.top, cellH) * cellH,
            -Math.floorDiv(-region.right, cellW) * cellW,
            -Math.floorDiv(-region.bottom, cellH) * cellH,
        )
        return area.takeIf { it.intersect(0, 0, width, height) }
    }

    private fun read(context: Context, key: Key): Int? {
        val picture = key.picture
        if (sampled != picture) {
            sample = ClockGlassWallpaper
                .clockPicture(context, picture.width, picture.height, picture.display,
                    picture.which)
                ?.let { full ->
                    Bitmap.createScaledBitmap(full, (picture.width / SAMPLE).coerceAtLeast(1),
                        (picture.height / SAMPLE).coerceAtLeast(1), true)
                        .also { if (it !== full) full.recycle() }
                }
            sampled = picture
        }
        val bitmap = sample ?: return fromSystem(context, picture.which)
        val area = Rect(key.region.left / SAMPLE, key.region.top / SAMPLE,
            key.region.right / SAMPLE, key.region.bottom / SAMPLE)
        if (!area.intersect(0, 0, bitmap.width, bitmap.height)) return null
        val behind =
            Bitmap.createBitmap(bitmap, area.left, area.top, area.width(), area.height())
        return fromPicture(behind)
    }

    private fun besideGlass(picture: Bitmap): Int {
        val pixels = IntArray(picture.width * picture.height)
        picture.getPixels(pixels, 0, picture.width, 0, 0, picture.width, picture.height)
        val style = ClockGlassStyle()
        val tint = style.tintOpacity / 100f
        fun mean(channel: (Int) -> Int) = pixels.sumOf { channel(it) } / pixels.size / 255f
        fun glass(value: Float) =
            ((value * (1f - tint) + tint - 0.5f) * style.contrast / 100f + 0.5f).coerceIn(0f, 1f)
        val r = mean(Color::red)
        val g = mean(Color::green)
        val b = mean(Color::blue)
        val behind = Hct.fromInt(Color.rgb(r, g, b)).tone
        val shown = Hct.fromInt(Color.rgb(glass(r), glass(g), glass(b)))
        val tone = maxOf(shown.tone, behind + LIGHT_TEXT_CONTRAST, MIN_LIGHT_TONE)
        return Hct.from(shown.hue, shown.chroma, tone.coerceIn(0.0, 100.0)).toInt()
    }

    /** Live wallpapers cannot be sampled; the system knows their colours. */
    private fun fromSystem(context: Context, which: Int): Int? {
        val wm = context.getSystemService(WallpaperManager::class.java) ?: return null
        val colors = wm.getWallpaperColors(which)
            ?: wm.getWallpaperColors(WallpaperManager.FLAG_SYSTEM) ?: return null
        val bright = colors.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0
        return tone(colors.primaryColor.toArgb(), bright)
    }

    /** Used by ThemePicker's previews too. */
    @JvmStatic
    fun fromPicture(picture: Bitmap): Int {
        val pixels = IntArray(picture.width * picture.height)
        picture.getPixels(pixels, 0, picture.width, 0, 0, picture.width, picture.height)
        val luma = pixels.sumOf {
            Color.red(it) * 0.299 + Color.green(it) * 0.587 + Color.blue(it) * 0.114
        } / pixels.size
        val seed = WallpaperColors.fromBitmap(picture).primaryColor.toArgb()
        return tone(seed, bright = luma >= BRIGHT_LUMA)
    }

    private fun tone(seed: Int, bright: Boolean): Int =
        MaterialDynamicColors().secondaryContainer()
            .getArgb(SchemeContent(Hct.fromInt(seed), /* isDark= */ bright, 0.0))
}
