/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.keyguard.ui.preview

import android.app.ActivityManager
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.Picture
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.LayoutInflater
import android.view.SurfaceControlViewHost
import android.view.View
import android.view.ViewGroup
import androidx.core.graphics.drawable.toBitmap
import com.android.keyguard.ClockEventController
import com.android.systemui.clocks.ClockStyle
import com.android.systemui.clocks.glass.ClockGlassWallpaper
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.dagger.qualifiers.Application
import com.android.systemui.keyguard.domain.interactor.KeyguardClockInteractor
import com.android.systemui.keyguard.ui.view.CLOCK_GLASS_CLOCK_ONLY_SETTING
import com.android.systemui.keyguard.ui.view.CLOCK_GLASS_SETTING
import com.android.systemui.keyguard.ui.view.ClockGlassWallpaper as HomeGlassWallpaper
import com.android.systemui.keyguard.ui.view.clockLensAmount
import com.android.systemui.penguin.LockscreenClockFace
import com.android.systemui.plugins.keyguard.ui.clocks.ClockController
import com.android.systemui.plugins.keyguard.ui.clocks.ThemeConfig
import com.android.systemui.qs.shared.style.LiquidGlass
import com.android.systemui.res.R
import com.android.systemui.shade.domain.interactor.ShadeInteractor
import com.android.systemui.shared.clocks.ClockRegistry
import com.android.systemui.weather.CosWeatherSource
import java.util.Optional
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Provider
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

@SysUISingleton
class HomeClockRenderer
@Inject
constructor(
    @Application private val context: Context,
    private val clockRegistry: ClockRegistry,
    private val clockEvents: Provider<ClockEventController>,
    private val clockInteractor: KeyguardClockInteractor,
    private val weatherSource: CosWeatherSource,
    private val shadeInteractor: ShadeInteractor,
    @Application private val scope: CoroutineScope,
    clockFace: Optional<LockscreenClockFace>,
) {
    private val clockFace = clockFace.orElse(null)
    private val main = Handler(Looper.getMainLooper())

    fun open(request: Bundle): Bundle? {
        val token = request.getBinder(KEY_HOST_TOKEN)
        val width = request.getInt(KEY_WIDTH)
        val height = request.getInt(KEY_HEIGHT)
        if (width <= 0 || height <= 0) return null
        val displayId = request.getInt(KEY_DISPLAY_ID, Display.DEFAULT_DISPLAY)
        val client = request.getParcelable(KEY_CALLBACK, Messenger::class.java)
        var result: Bundle? = null
        val done = CountDownLatch(1)
        main.post {
            result = runCatching { Session(token, displayId, width, height, client).reply() }
                .onFailure { Log.e(TAG, "Could not open a home clock", it) }
                .getOrNull()
            done.countDown()
        }
        done.await(2, TimeUnit.SECONDS)
        return result
    }

    private inner class Session(
        token: IBinder?,
        displayId: Int,
        width: Int,
        height: Int,
        private val client: Messenger?,
    ) : Handler.Callback {
        private val display =
            context.getSystemService(DisplayManager::class.java).getDisplay(displayId)
        private val host = SurfaceControlViewHost(context, display, token)
        private val frame = FitFrame(context) { sendState() }
        private val messenger = Messenger(Handler(Looper.getMainLooper(), this))
        private var clock: ClockController? = null
        private var events: ClockEventController? = null
        private var fluid = false
        private var closed = false
        // The glass last sent; its pictures go to the launcher only when it changes.
        private var sentGlass: Any? = null
        private val weatherUpdates =
            scope.launch { weatherSource.weather.collect { main.post { sendState() } } }

        private val shadeUpdates =
            scope.launch {
                var open = false
                var turn = 0f
                combine(shadeInteractor.shadeExpansion, shadeInteractor.qsExpansion) { shade, qs ->
                        (shade + qs).coerceIn(0f, 1f)
                    }
                    .collect { shown ->
                        turn = if (open) maxOf(turn, shown) else minOf(turn, shown)
                        val turned =
                            if (open) shown < turn - SHADE_TURN else shown > turn + SHADE_TURN
                        if (turned) {
                            open = !open
                            turn = shown
                            sendShadeOpen(open)
                        }
                    }
            }

        private val send = Runnable { sendState() }
        private val sendSettled = Runnable {
            main.removeCallbacks(send)
            main.postDelayed(send, TICK_SETTLE_MS)
        }

        private val lookObserver =
            object : ContentObserver(main) {
                override fun onChange(selfChange: Boolean) = sendSettled.run()
            }

        private val ticker =
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    clock?.largeClock?.events?.onTimeTick()
                    sendSettled.run()
                }
            }

        private val styleObserver =
            object : ContentObserver(main) {
                override fun onChange(selfChange: Boolean) = build()
            }

        private val faceListener =
            object : ClockRegistry.ClockChangeListener {
                override fun onCurrentClockChanged() {
                    main.post { build() }
                }
            }

        init {
            build()
            host.setView(frame, width, height)
            val filter =
                IntentFilter().apply {
                    addAction(Intent.ACTION_TIME_TICK)
                    addAction(Intent.ACTION_TIME_CHANGED)
                    addAction(Intent.ACTION_TIMEZONE_CHANGED)
                }
            context.registerReceiver(ticker, filter, Context.RECEIVER_EXPORTED)
            context.contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(ClockStyle.CLOCK_STYLE_KEY),
                false,
                styleObserver,
            )
            for (key in LOOK_KEYS) {
                context.contentResolver.registerContentObserver(
                    Settings.Secure.getUriFor(key),
                    false,
                    lookObserver,
                )
            }
            ClockGlassWallpaper.listen(context, sendSettled)
            HomeGlassWallpaper.listen(context, sendSettled)
            clockRegistry.registerClockChangeListener(faceListener)
            runCatching { client?.binder?.linkToDeath({ main.post { close() } }, 0) }
        }

        fun reply(): Bundle =
            Bundle().apply {
                putParcelable(KEY_SURFACE_PACKAGE, host.surfacePackage)
                putParcelable(KEY_CALLBACK, messenger)
            }

        private fun build() {
            if (closed) return
            frame.removeAllViews()
            events?.clock = null
            events?.unregisterListeners()
            events = null
            clock = null
            val style = Settings.Secure.getInt(context.contentResolver, ClockStyle.CLOCK_STYLE_KEY, 0)
            fluid = style == 0 && clockFace?.isEnabled == true
            when {
                style != 0 -> {
                    val view =
                        LayoutInflater.from(context).inflate(R.layout.keyguard_clock_style, null)
                            as ClockStyle
                    view.forHome = true
                    frame.show(view, null) { view.clockView }
                }
                fluid -> Unit
                else -> {
                    val face = clockRegistry.createCurrentClock(context)
                    val dark = wallpaperIsDark()
                    face.largeClock.events.onThemeChanged(ThemeConfig(dark, clockRegistry.seedColor))
                    events =
                        clockEvents.get().also {
                            it.isPreview = true
                            it.registerListeners()
                            it.clock = face
                        }
                    face.largeClock.events.onTimeTick()
                    clock = face
                    val lockscreen = clockInteractor.currentClock.value?.largeClock?.view
                    val size =
                        lockscreen?.takeIf { it.width > 0 }?.let { it.width to it.height }
                    (face.largeClock.view.parent as? ViewGroup)?.removeView(face.largeClock.view)
                    frame.show(face.largeClock.view, size) { face.largeClock.view }
                }
            }
            sendState()
            sendSettled.run()
        }

        private fun sendState() {
            val client = client ?: return
            if (closed) return
            val weather = weatherSource.weather.value.takeIf { fluid }
            val state =
                Bundle().apply {
                    putBoolean(KEY_FLUID, fluid)
                    if (weather != null) {
                        putString(KEY_WEATHER, weather.temperature)
                        putParcelable(
                            KEY_WEATHER_ICON,
                            weather.icon.toBitmap(WEATHER_ICON_PX, WEATHER_ICON_PX),
                        )
                    }
                    if (fluid) putGlass(this)
                    frame.contentRect()?.let { putParcelable(KEY_CLOCK_RECT, it) }
                    frame.snapshot()?.let { putParcelable(KEY_SNAPSHOT, it) }
                }
            try {
                client.send(Message.obtain(null, MSG_STATE).apply { data = state })
            } catch (e: RemoteException) {
                main.post { close() }
            }
        }

        /** Off sends just the flag; the pictures go only when the material changed. */
        private fun putGlass(state: Bundle) {
            val resolver = context.contentResolver
            val user = ActivityManager.getCurrentUser()
            val on = Settings.Secure.getIntForUser(resolver, CLOCK_GLASS_SETTING, 0, user) != 0
            state.putBoolean(KEY_GLASS, on)
            if (!on) {
                sentGlass = null
                return
            }
            state.putBoolean(
                KEY_GLASS_CLOCK_ONLY,
                Settings.Secure.getIntForUser(resolver, CLOCK_GLASS_CLOCK_ONLY_SETTING, 0, user) != 0,
            )
            state.putFloat(KEY_GLASS_LENS, clockLensAmount())
            val material = HomeGlassWallpaper.currentHome(context) ?: return
            if (material === sentGlass) return
            sentGlass = material
            state.putParcelable(KEY_GLASS_CLEAR, material.clear)
            state.putParcelable(KEY_GLASS_BLURRED, material.blurred)
            state.putInt(KEY_GLASS_SCREEN_WIDTH, material.screenWidth)
            state.putInt(KEY_GLASS_SCREEN_HEIGHT, material.screenHeight)
        }

        private fun sendShadeOpen(open: Boolean) {
            try {
                client?.send(Message.obtain(null, MSG_SHADE, if (open) 1 else 0, 0))
            } catch (e: RemoteException) {
                main.post { close() }
            }
        }

        override fun handleMessage(message: Message): Boolean {
            when (message.what) {
                MSG_RESIZE -> {
                    val width = message.arg1
                    val height = message.arg2
                    if (width > 0 && height > 0 && !closed) host.relayout(width, height)
                }
                MSG_DESTROY -> close()
            }
            return true
        }

        private fun close() {
            if (closed) return
            closed = true
            weatherUpdates.cancel()
            shadeUpdates.cancel()
            runCatching { context.unregisterReceiver(ticker) }
            context.contentResolver.unregisterContentObserver(styleObserver)
            context.contentResolver.unregisterContentObserver(lookObserver)
            ClockGlassWallpaper.unlisten(sendSettled)
            HomeGlassWallpaper.unlisten(sendSettled)
            main.removeCallbacks(send)
            clockRegistry.unregisterClockChangeListener(faceListener)
            events?.clock = null
            events?.unregisterListeners()
            host.release()
        }

        private fun wallpaperIsDark(): Boolean {
            val colors =
                WallpaperManager.getInstance(context)
                    .getWallpaperColors(WallpaperManager.FLAG_SYSTEM) ?: return true
            return colors.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT == 0
        }
    }

    private class FitFrame(context: Context, private val onLaidOut: () -> Unit) : ViewGroup(context) {
        private var face: View? = null
        private var faceSize: Pair<Int, Int>? = null
        private var content: () -> View? = { null }

        init {
            clipChildren = false
        }

        fun show(view: View, size: Pair<Int, Int>?, clock: () -> View?) {
            face = view
            faceSize = size
            content = clock
            addView(view)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val screen = resources.displayMetrics
            val size = faceSize
            face?.measure(
                MeasureSpec.makeMeasureSpec(size?.first ?: screen.widthPixels, MeasureSpec.EXACTLY),
                if (size != null) MeasureSpec.makeMeasureSpec(size.second, MeasureSpec.EXACTLY)
                else MeasureSpec.makeMeasureSpec(screen.heightPixels, MeasureSpec.AT_MOST),
            )
            setMeasuredDimension(
                MeasureSpec.getSize(widthMeasureSpec),
                MeasureSpec.getSize(heightMeasureSpec),
            )
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val face = face ?: return
            face.layout(0, 0, face.measuredWidth, face.measuredHeight)
            val clock = clockRect(face) ?: Rect(0, 0, face.measuredWidth, face.measuredHeight)
            if (clock.isEmpty) return
            val scale = min(width / clock.width().toFloat(), height / clock.height().toFloat())
            face.pivotX = 0f
            face.pivotY = 0f
            face.scaleX = scale
            face.scaleY = scale
            face.translationX = (width - clock.width() * scale) / 2f - clock.left * scale
            face.translationY = (height - clock.height() * scale) / 2f - clock.top * scale
            post(onLaidOut)
        }

        private fun clockRect(face: View): Rect? {
            val clock = content() ?: return null
            val rect = Rect(0, 0, clock.width, clock.height)
            var view: View? = clock
            while (view != null && view !== face) {
                rect.offset(
                    (view.left + view.translationX).roundToInt(),
                    (view.top + view.translationY).roundToInt(),
                )
                view = view.parent as? View
            }
            return rect
        }

        fun contentRect(): Rect? {
            val face = face ?: return null
            val clock = clockRect(face) ?: return null
            val s = face.scaleX
            return Rect(
                (face.translationX + clock.left * s).roundToInt(),
                (face.translationY + clock.top * s).roundToInt(),
                (face.translationX + clock.right * s).roundToInt(),
                (face.translationY + clock.bottom * s).roundToInt(),
            )
        }

        fun snapshot(): Bitmap? {
            val clock = content() ?: return null
            if (clock.width <= 0 || clock.height <= 0) return null
            // The clock glass shader cannot be drawn into a bitmap directly.
            return runCatching {
                    val picture = Picture()
                    clock.draw(picture.beginRecording(clock.width, clock.height))
                    picture.endRecording()
                    Bitmap.createBitmap(
                        picture, clock.width, clock.height, Bitmap.Config.ARGB_8888)
                }
                .onFailure { Log.e(TAG, "Could not draw the home clock", it) }
                .getOrNull()
        }
    }

    companion object {
        private const val TAG = "HomeClockRenderer"
        const val METHOD = "home_clock"
        const val KEY_HOST_TOKEN = "host_token"
        const val KEY_WIDTH = "width"
        const val KEY_HEIGHT = "height"
        const val KEY_DISPLAY_ID = "display_id"
        const val KEY_CALLBACK = "callback"
        const val KEY_SURFACE_PACKAGE = "surface_package"
        const val KEY_FLUID = "fluid"
        const val KEY_CLOCK_RECT = "clock_rect"
        const val KEY_SNAPSHOT = "snapshot"
        const val KEY_WEATHER = "weather"
        const val KEY_WEATHER_ICON = "weather_icon"
        const val KEY_GLASS = "glass"
        const val KEY_GLASS_CLOCK_ONLY = "glass_clock_only"
        const val KEY_GLASS_LENS = "glass_lens"
        const val KEY_GLASS_CLEAR = "glass_clear"
        const val KEY_GLASS_BLURRED = "glass_blurred"
        const val KEY_GLASS_SCREEN_WIDTH = "glass_screen_width"
        const val KEY_GLASS_SCREEN_HEIGHT = "glass_screen_height"
        private const val WEATHER_ICON_PX = 96
        const val MSG_STATE = 1
        const val MSG_RESIZE = 2
        const val MSG_DESTROY = 3
        const val MSG_SHADE = 4
        private const val SHADE_TURN = 0.02f
        private const val TICK_SETTLE_MS = 300L
        private val LOOK_KEYS =
            listOf(
                ClockStyle.CLOCK_COLOR_MODE_KEY,
                ClockStyle.CLOCK_CUSTOM_COLOR_KEY,
                ClockStyle.CLOCK_TEXT_OPACITY_KEY,
                ClockStyle.CLOCK_SIZE_KEY,
                ClockStyle.CLOCK_ALBUM_ART_COLOR_KEY,
                ClockStyle.CLOCK_GRADIENT_ENABLED_KEY,
                ClockStyle.CLOCK_GRADIENT_COLOR_START_KEY,
                ClockStyle.CLOCK_GRADIENT_COLOR_END_KEY,
                ClockStyle.CLOCK_GRADIENT_ANCHOR_Y_KEY,
                ClockStyle.CLOCK_GRADIENT_RADIUS_KEY,
                CLOCK_GLASS_SETTING,
                CLOCK_GLASS_CLOCK_ONLY_SETTING,
                LiquidGlass.LOCK_BLUR,
            )
    }
}
