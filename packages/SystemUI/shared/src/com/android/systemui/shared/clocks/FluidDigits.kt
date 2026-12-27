/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.shared.clocks

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.app.WallpaperColors
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.drawable.Drawable
import com.android.systemui.shared.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The digits of ColorOS' Flux clock, interpolated between two outlines along the font's height
 * axis. Main thread only.
 */
object FluidDigits {
    /** Stretch of the clock at rest on the home screen. */
    const val HOME_STRETCH = 75f

    /** Added to the stretch in an unlock handoff when the hours stand over the minutes. */
    const val STACKED = 10_000

    private const val DIGIT_EM = 0.723f
    private const val COLON_EM = 0.31f
    private const val ROW_GAP_EM = 0.1f
    private const val BASELINE_EM = 0.67f
    private const val OUTLINE_SIZE = 1000f
    private const val WEIGHT = 500
    private const val LOW_STRETCH = 20f
    private const val HIGH_STRETCH = 1000f

    // The tall clock has no colon; it comes in, and makes its room, as the digits get shorter.
    private const val COLON_SHOWN = 200f
    private const val COLON_HIDDEN = 420f

    private class Outline(val low: Path, val high: Path)

    data class Cell(
        val char: Char,
        val left: Float,
        val top: Float,
        val size: Float,
        val stretch: Float,
        val alpha: Float = 1f,
    ) {
        val bottom: Float
            get() = top + size * heightEm(stretch)

        fun lerp(to: Cell, f: Float) =
            Cell(
                to.char,
                left + (to.left - left) * f,
                top + (to.top - top) * f,
                size + (to.size - size) * f,
                stretch + (to.stretch - stretch) * f,
                (alpha + (to.alpha - alpha) * f).coerceIn(0f, 1f),
            )
    }

    /** [accent] is the first digit's colour, or null when the wallpaper has no strong one. */
    data class Colors(val top: Int, val bottom: Int, val accent: Int?) {
        fun lerp(to: Colors, f: Float) =
            Colors(
                mix(top, to.top, f),
                mix(bottom, to.bottom, f),
                if (accent != null && to.accent != null) mix(accent, to.accent, f)
                else if (f < 0.5f) accent
                else to.accent,
            )

        private fun mix(from: Int, to: Int, f: Float): Int =
            ArgbEvaluator.getInstance().evaluate(f.coerceIn(0f, 1f), from, to) as Int
    }

    data class Pose(
        val left: Float,
        val top: Float,
        val size: Float,
        val stretch: Float,
        val stacked: Boolean = false,
    ) {
        val height: Float
            get() = if (stacked) stackedHeight(size, stretch) else size * heightEm(stretch)

        fun width(time: CharSequence): Float =
            if (stacked) stackedWidth(size) else width(time, size, stretch)

        /** The digits, then the place of the date: its centre and its baseline. */
        fun cells(time: CharSequence, dateGap: Float): List<Cell> {
            val digits =
                if (stacked) stackedCells(time, left, top, size, stretch)
                else cells(time, left, top, size, stretch)
            return digits + Cell(DATE, left + width(time) / 2f, top - dateGap, size, stretch)
        }

        fun lerp(to: Pose, f: Float) =
            Pose(
                left + (to.left - left) * f,
                top + (to.top - top) * f,
                size + (to.size - size) * f,
                stretch + (to.stretch - stretch) * f,
                stacked,
            )
    }

    const val DATE = ' '

    private var outlines: Map<Char, Outline>? = null
    private val scratch = Path()
    private val matrix = Matrix()

    @JvmStatic
    fun prepare(context: Context) {
        if (outlines != null) return
        val paint =
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
                hinting = Paint.HINTING_OFF
                typeface = context.resources.getFont(R.font.flux_serif)
                textSize = OUTLINE_SIZE
            }
        val chars = "0123456789:"
        fun outline(stretch: Float): List<Path> {
            paint.fontVariationSettings = "'wght' $WEIGHT, 'HGHT' ${stretch.roundToInt()}"
            return chars.map { c ->
                Path().also { paint.getTextPath(c.toString(), 0, 1, 0f, 0f, it) }
            }
        }
        val low = outline(LOW_STRETCH)
        val high = outline(HIGH_STRETCH)
        outlines = chars.indices.associate { chars[it] to Outline(low[it], high[it]) }
    }

    @JvmStatic fun heightEm(stretch: Float): Float = 0.742f + 0.003456f * stretch

    @JvmStatic
    fun stretchFor(height: Float, size: Float): Float = ((height / size - 0.742f) / 0.003456f)

    /** The tallest stretch up to [stretch] at which the colon is not caught halfway in. */
    fun settledStretch(stretch: Float): Float =
        if (stretch > COLON_SHOWN && stretch < COLON_HIDDEN) COLON_SHOWN else stretch

    fun showsColon(stretch: Float): Boolean = stretch <= COLON_SHOWN

    private fun colon(stretch: Float): Float {
        val t = ((stretch - COLON_SHOWN) / (COLON_HIDDEN - COLON_SHOWN)).coerceIn(0f, 1f)
        return 1f - t * t * (3f - 2f * t)
    }

    @JvmStatic
    fun width(text: CharSequence, size: Float, stretch: Float): Float {
        val colon = COLON_EM * colon(stretch)
        var em = 0f
        for (c in text) em += if (c == ':') colon else DIGIT_EM
        return em * size
    }

    fun cells(
        text: CharSequence,
        left: Float,
        top: Float,
        size: Float,
        stretch: Float,
    ): List<Cell> {
        val shown = colon(stretch)
        var x = left
        return text.map { c ->
            if (c == ':') {
                val room = COLON_EM * shown * size
                Cell(c, x + (room - COLON_EM * size) / 2f, top, size, stretch, shown).also {
                    x += room
                }
            } else {
                Cell(c, x, top, size, stretch).also { x += DIGIT_EM * size }
            }
        }
    }

    fun stackedWidth(size: Float): Float = 2f * DIGIT_EM * size

    fun stackedHeight(size: Float, stretch: Float): Float =
        (2f * heightEm(stretch) + ROW_GAP_EM) * size

    fun stackedStretch(height: Float, size: Float): Float =
        stretchFor((height - ROW_GAP_EM * size) / 2f, size)

    fun stackedCells(
        text: CharSequence,
        left: Float,
        top: Float,
        size: Float,
        stretch: Float,
    ): List<Cell> {
        val split = text.indexOf(':')
        val second = top + (heightEm(stretch) + ROW_GAP_EM) * size
        return text.mapIndexed { i, c ->
            when {
                i == split ->
                    Cell(c, left + (DIGIT_EM * 2f - COLON_EM) / 2f * size, top, size, stretch, 0f)
                i < split -> Cell(c, left + i * DIGIT_EM * size, top, size, stretch)
                else -> Cell(c, left + (i - split - 1) * DIGIT_EM * size, second, size, stretch)
            }
        }
    }

    fun draw(canvas: Canvas, parts: List<Cell>, paint: Paint, colors: Colors, alpha: Float) {
        val outlines = outlines ?: return
        val cells = parts.filter { it.char != DATE }
        if (cells.isEmpty()) return
        val shader =
            LinearGradient(
                0f,
                cells.minOf { it.top },
                0f,
                cells.maxOf { it.bottom },
                colors.top,
                colors.bottom,
                Shader.TileMode.CLAMP,
            )
        paint.style = Paint.Style.FILL
        cells.forEachIndexed { i, cell ->
            val outline = outlines[cell.char] ?: return@forEachIndexed
            val shown = (alpha * cell.alpha).coerceIn(0f, 1f)
            if (shown <= 0f) return@forEachIndexed
            if (i == 0 && colors.accent != null) {
                paint.shader = null
                paint.color = colors.accent
            } else {
                paint.color = Color.WHITE
                paint.shader = shader
            }
            paint.alpha = (255 * shown).roundToInt()
            val t =
                ((cell.stretch - LOW_STRETCH) / (HIGH_STRETCH - LOW_STRETCH)).coerceIn(0f, 1f)
            scratch.rewind()
            // Path.interpolate gives the path it is called on at 1, not at 0.
            if (!outline.high.interpolate(outline.low, t, scratch)) return@forEachIndexed
            val scale = cell.size / OUTLINE_SIZE
            matrix.setScale(scale, scale)
            matrix.postTranslate(cell.left, cell.top + BASELINE_EM * cell.size)
            scratch.transform(matrix)
            canvas.drawPath(scratch, paint)
        }
        paint.shader = null
    }

    @JvmStatic
    fun colors(wallpaper: WallpaperColors?): Colors {
        val hsv = FloatArray(3)
        val primary = wallpaper?.primaryColor?.toArgb()
        val tint =
            if (primary == null) 0xFFD9CCFF.toInt()
            else {
                Color.colorToHSV(primary, hsv)
                Color.HSVToColor(floatArrayOf(hsv[0], min(hsv[1], 0.22f), 0.96f))
            }
        val strongest =
            listOfNotNull(wallpaper?.primaryColor, wallpaper?.secondaryColor, wallpaper?.tertiaryColor)
                .map { color -> FloatArray(3).also { Color.colorToHSV(color.toArgb(), it) } }
                .maxByOrNull { it[1] * it[2] }
        val accent =
            strongest
                ?.takeIf { it[1] >= ACCENT_MIN_SATURATION && it[2] >= ACCENT_MIN_VALUE }
                ?.let { Color.HSVToColor(floatArrayOf(it[0], it[1].coerceAtLeast(0.72f), 0.95f)) }
        return Colors((tint and 0xFFFFFF) or (TOP_ALPHA shl 24), tint, accent)
    }

    private const val TOP_ALPHA = 0xB8
    private const val ACCENT_MIN_SATURATION = 0.4f
    private const val ACCENT_MIN_VALUE = 0.35f
}

/** ColorOS' springs for each digit (TimeDigitStaggerPlan). */
enum class FluidStagger(
    private val base: Float,
    private val step: Float,
    private val bounce: Float,
    private val date: Float = 0.3f,
) {
    Unlock(base = 0.385f, step = 0.035f, bounce = 0.35f),
    Lock(base = 0.4f, step = 0.035f, bounce = 0.3f),
    /** Locking from the home screen: the clock flies back up from the launcher's clock. */
    // The date is above the digits on the way up: it must keep ahead of them.
    Sleep(base = 0.3f, step = 0.03f, bounce = 0.15f, date = 0.22f);

    val dampingRatio: Float
        get() = 1f - bounce

    val dateStiffness: Float = (2 * PI / date).let { it * it }.toFloat()

    fun stiffness(index: Int, count: Int): Float {
        val tier =
            when {
                index == count / 2 -> 0
                index == 0 || index == count - 1 -> 1
                else -> 2
            }
        val omega = 2 * PI / (base + step * tier)
        return (omega * omega).toFloat()
    }
}

class FluidMorph(var stagger: FluidStagger) {
    private var from: List<FluidDigits.Cell> = emptyList()
    private var target: List<FluidDigits.Cell> = emptyList()
    private var left = FloatArray(0)
    private var velocity = FloatArray(0)

    val running: Boolean
        get() = left.any { it != 0f }

    fun start(shown: List<FluidDigits.Cell>, next: List<FluidDigits.Cell>) {
        if (shown.size != next.size) return
        from = shown
        target = next
        left = FloatArray(next.size) { 1f }
        velocity = FloatArray(next.size)
    }

    fun stop() {
        left.fill(0f)
    }

    fun step(seconds: Float) {
        val scale = ValueAnimator.getDurationScale()
        if (scale <= 0f) {
            left.fill(0f)
            velocity.fill(0f)
            return
        }
        var time = (seconds / scale).coerceIn(0f, 0.05f)
        while (time > 0f) {
            val dt = min(time, 1f / 480f)
            for (i in left.indices) {
                if (left[i] == 0f && velocity[i] == 0f) continue
                val date = target[i].char == FluidDigits.DATE
                val k = if (date) stagger.dateStiffness else stagger.stiffness(i, left.size - 1)
                val c = 2f * (if (date) 1f else stagger.dampingRatio) * sqrt(k)
                velocity[i] += (-k * left[i] - c * velocity[i]) * dt
                left[i] += velocity[i] * dt
                if (abs(left[i]) < 0.001f && abs(velocity[i]) < 0.02f) {
                    left[i] = 0f
                    velocity[i] = 0f
                }
            }
            time -= dt
        }
    }

    fun apply(cells: List<FluidDigits.Cell>): List<FluidDigits.Cell> {
        if (!running || cells.size != from.size) return cells
        val moved = cells.mapIndexed { i, cell ->
            val a = from[i]
            val b = target[i]
            val r = left[i]
            cell.copy(
                left = cell.left + (a.left - b.left) * r,
                top = cell.top + (a.top - b.top) * r,
                size = cell.size + (a.size - b.size) * r,
                stretch = cell.stretch + (a.stretch - b.stretch) * r,
                alpha = (cell.alpha + (a.alpha - b.alpha) * r).coerceIn(0f, 1f),
            )
        }
        if (stagger != FluidStagger.Sleep) return moved
        // The digits overshoot the date's place on their way up: it rides on top of them.
        val gap = highestDigit(cells) - cells.last().top
        val date = moved.last()
        return moved.dropLast(1) + date.copy(top = min(date.top, highestDigit(moved) - gap))
    }

    private fun highestDigit(cells: List<FluidDigits.Cell>): Float =
        cells.minOf { if (it.char == FluidDigits.DATE) Float.MAX_VALUE else it.top }
}

object FluidDate {
    data class Weather(val temperature: String, val icon: Drawable)

    fun text(now: Long): String =
        SimpleDateFormat("d MMM EEE", Locale.getDefault()).format(Date(now))

    fun width(date: String, weather: Weather?, paint: Paint): Float {
        val size = paint.textSize
        val extra =
            if (weather == null) 0f
            else size * (GAP + ICON + ICON_GAP) + paint.measureText(weather.temperature)
        return paint.measureText(date) + extra
    }

    fun draw(
        canvas: Canvas,
        date: String,
        weather: Weather?,
        centerX: Float,
        baseline: Float,
        paint: Paint,
    ) {
        val size = paint.textSize
        paint.textAlign = Paint.Align.LEFT
        var x = centerX - width(date, weather, paint) / 2f
        canvas.drawText(date, x, baseline, paint)
        if (weather == null) return
        x += paint.measureText(date) + size * GAP
        val side = size * ICON
        val top = baseline - size * 0.36f - side / 2f
        weather.icon.run {
            setBounds(
                x.roundToInt(),
                top.roundToInt(),
                (x + side).roundToInt(),
                (top + side).roundToInt(),
            )
            setTint(paint.color or 0xFF000000.toInt())
            alpha = paint.alpha
            draw(canvas)
        }
        canvas.drawText(weather.temperature, x + side + size * ICON_GAP, baseline, paint)
    }

    private const val GAP = 0.5f
    private const val ICON = 1.1f
    private const val ICON_GAP = 0.15f
}
