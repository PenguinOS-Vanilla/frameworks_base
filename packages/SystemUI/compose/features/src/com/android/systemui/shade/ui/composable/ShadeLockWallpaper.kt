/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.shade.ui.composable

import android.app.ActivityManager
import android.app.WallpaperManager
import android.content.Context
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.Settings
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import com.android.compose.animation.scene.SceneKey
import com.android.compose.animation.scene.SceneTransitionLayoutState
import com.android.compose.animation.scene.content.state.TransitionState
import com.android.systemui.clocks.glass.ClockGlassWallpaper
import com.android.systemui.penguin.CosShadeBackdrop
import com.android.systemui.penguin.ShadeLaunchFade
import com.android.systemui.scene.shared.model.Scenes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/** Penguin Laboratory's option to show the lock screen wallpaper behind the shade. */
object ShadeLockWallpaper {
    const val KEY = "penguin_shade_lock_wallpaper"

    private var state: MutableStateFlow<Boolean>? = null

    private fun isOn(context: Context): Boolean =
        Settings.Secure.getIntForUser(context.contentResolver, KEY, 0, UserHandle.USER_CURRENT) != 0

    fun state(context: Context): StateFlow<Boolean> =
        synchronized(this) {
            state
                ?: run {
                    val app = context.applicationContext
                    MutableStateFlow(isOn(app)).also { flow ->
                        app.contentResolver.registerContentObserver(
                            Settings.Secure.getUriFor(KEY),
                            false,
                            object : ContentObserver(Handler(Looper.getMainLooper())) {
                                override fun onChange(selfChange: Boolean) {
                                    flow.value = isOn(app)
                                }
                            },
                            UserHandle.USER_ALL,
                        )
                        state = flow
                    }
                }
        }
}

private const val TABLET_SMALLEST_WIDTH_DP = 600

@Composable
fun rememberShadeLockWallpaper(): Boolean {
    val context = LocalContext.current
    val on by remember(context) { ShadeLockWallpaper.state(context) }.collectAsState()
    // Phones only: a tablet's shade keeps its own backdrop.
    return on && LocalConfiguration.current.smallestScreenWidthDp < TABLET_SMALLEST_WIDTH_DP
}

/**
 * Shows the lock screen wallpaper on a surface below the shade window, so the shade's glass blurs
 * it.
 */
@Composable
fun ShadeLockWallpaperLayer(state: SceneTransitionLayoutState) {
    if (!rememberShadeLockWallpaper()) return
    val context = LocalContext.current
    var generation by remember { mutableIntStateOf(0) }
    DisposableEffect(context) {
        val changed = Runnable { generation++ }
        ClockGlassWallpaper.listen(context, changed)
        // The shade window's own blur would blur the wallpaper as a whole.
        CosShadeBackdrop.acquire()
        onDispose {
            ClockGlassWallpaper.unlisten(changed)
            CosShadeBackdrop.release()
        }
    }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val bitmap by
        produceState<Bitmap?>(null, generation, size) {
            if (size.width <= 0 || size.height <= 0) return@produceState
            value =
                withContext(Dispatchers.IO) {
                    runCatching {
                            val user = UserHandle.of(ActivityManager.getCurrentUser())
                            ClockGlassWallpaper.decode(
                                    context.createContextAsUser(user, 0),
                                    size.width,
                                    size.height,
                                    context.display?.displayId ?: 0,
                                    WallpaperManager.FLAG_LOCK,
                                )
                                ?.toGpuBitmap()
                        }
                        .getOrNull()
                }
        }
    val visibility = remember(state) { { wallpaperVisibility(state) * ShadeLaunchFade.alpha } }
    val surface = remember { arrayOfNulls<WallpaperSurface>(1) }
    // A surface made for a heads-up would come up opaque, so there is none while closed.
    LaunchedEffect(visibility) {
        snapshotFlow { visibility() }.collect { surface[0]?.show(it) }
    }
    AndroidView(
        factory = { WallpaperSurface(it).also { view -> surface[0] = view } },
        modifier = Modifier.fillMaxSize().onSizeChanged { size = it },
        update = { view ->
            view.setBitmap(bitmap)
            view.show(Snapshot.withoutReadObservation { visibility() })
        },
    )
    val cosGlass =
        com.android.systemui.qs.shared.style.liquidGlassEnabled() &&
            com.android.systemui.qs.shared.style.liquidGlassCosStyle()
    Spacer(
        Modifier.fillMaxSize()
            .graphicsLayer { alpha = visibility() }
            .background(Color.Black.copy(alpha = if (cosGlass) COS_VEIL_ALPHA else VEIL_ALPHA))
    )
}

private val ShadeScenes = setOf<SceneKey>(Scenes.Shade, Scenes.QuickSettings)

private fun wallpaperVisibility(state: SceneTransitionLayoutState): Float =
    maxOf(shadeVisibility(state), shadeSceneVisibility(state))

internal fun shadeSceneVisibility(state: SceneTransitionLayoutState): Float {
    val transition = state.currentTransition
    val scene =
        when {
            transition == null -> if (state.transitionState.currentScene in ShadeScenes) 1f else 0f
            transition.fromContent in ShadeScenes && transition.toContent in ShadeScenes -> 1f
            transition.toContent in ShadeScenes -> transition.progress
            transition.fromContent in ShadeScenes -> 1f - transition.progress
            transition is TransitionState.Transition.ShowOrHideOverlay ||
                transition is TransitionState.Transition.ReplaceOverlay ->
                if (state.transitionState.currentScene in ShadeScenes) 1f else 0f
            else -> 0f
        }
    return scene.coerceIn(0f, 1f)
}

private class WallpaperSurface(context: Context) : SurfaceView(context), SurfaceHolder.Callback {
    private var bitmap: Bitmap? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dst = Rect()

    init {
        holder.setFormat(PixelFormat.OPAQUE)
        holder.addCallback(this)
    }

    fun setBitmap(value: Bitmap?) {
        if (value === bitmap) return
        bitmap = value
        draw()
    }

    /** No surface at all while [shown] is 0. */
    fun show(shown: Float) {
        alpha = shown
        visibility = if (shown > 0f && bitmap != null) View.VISIBLE else View.INVISIBLE
    }

    /** A full-screen bitmap costs a frame on the main thread. */
    private fun draw() {
        val generation = ++drawGeneration
        drawExecutor.execute {
            // surfaceDestroyed waits on the lock, so the surface is never used after it returns.
            synchronized(surfaceLock) {
                if (generation == drawGeneration) runCatching { drawNow() }
            }
        }
    }

    @Volatile private var drawGeneration = 0
    private val surfaceLock = Any()

    private fun drawNow() {
        if (!holder.surface.isValid) return
        val canvas = runCatching { holder.lockHardwareCanvas() }.getOrNull() ?: return
        try {
            canvas.drawColor(AndroidColor.BLACK)
            bitmap?.let {
                dst.set(0, 0, canvas.width, canvas.height)
                canvas.drawBitmap(it, null, dst, paint)
            }
        } finally {
            holder.unlockCanvasAndPost(canvas)
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) = draw()

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) =
        draw()

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        synchronized(surfaceLock) { drawGeneration++ }
    }
}

/** Uploads the bitmap once instead of on the first frame of every opening. */
private fun Bitmap.toGpuBitmap(): Bitmap {
    val gpu = copy(Bitmap.Config.HARDWARE, false) ?: return this
    recycle()
    return gpu
}

private const val VEIL_ALPHA = 0.15f
private const val COS_VEIL_ALPHA = 0.45f

private val drawExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
