/*
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.systemui.keyguard.ui.composable

import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.viewinterop.AndroidView
import com.android.lunaris.waterripple.WaterRippleView
import com.android.systemui.biometrics.GlowRippleShader
import com.android.systemui.deviceentry.domain.interactor.AuthRippleInteractor.DwellRipplePhase
import com.android.systemui.keyguard.ui.viewmodel.AuthRippleScrimViewModel
import com.android.systemui.keyguard.ui.viewmodel.AuthRippleScrimViewModel.Companion.DWELL_FADE_OUT_DURATION_MS
import com.android.systemui.lifecycle.rememberViewModel
import com.android.systemui.surfaceeffects.compose.dwellRippleEffect
import com.android.systemui.surfaceeffects.compose.rippleCircleEffect

@Composable
fun AuthRippleScrim(
    viewModelFactory: AuthRippleScrimViewModel.Factory,
    modifier: Modifier = Modifier,
) {
    val authRippleScrimViewModel =
        rememberViewModel(traceName = "AuthRippleScrim") { viewModelFactory.create() }

    Box(modifier = modifier) {
        DwellEffect(authRippleScrimViewModel, Modifier.fillMaxSize())
        UnlockRippleEffect(authRippleScrimViewModel, Modifier.fillMaxSize())
    }
}

/**
 * Renders the UDFPS dwell ripple effect, which is the pulsing out or retracting effect shown when a
 * user places their finger on the UDFPS sensor.
 */
@Composable
private fun DwellEffect(viewModel: AuthRippleScrimViewModel, modifier: Modifier = Modifier) {
    val phase = viewModel.dwellRipplePhase
    if (phase == DwellRipplePhase.IDLE) {
        return
    }
    val targetAlpha = if (phase == DwellRipplePhase.FADE_OUT) 0f else 1f
    val alphaDuration =
        if (phase == DwellRipplePhase.FADE_OUT) DWELL_FADE_OUT_DURATION_MS.toInt() else 0
    val dwellRippleAlpha: Float by
        animateFloatAsState(
            targetValue = targetAlpha,
            animationSpec = tween(durationMillis = alphaDuration),
            label = "DwellEffectAlpha",
        )
    if (dwellRippleAlpha > 0f) {
        val isExpanding = viewModel.isDwellExpanding
        viewModel.dwellEffectConfig?.let {
            Box(
                modifier
                    .graphicsLayer { alpha = dwellRippleAlpha }
                    .dwellRippleEffect(isExpanding = isExpanding, dwellEffectConfig = it)
            )
        }
    }
}

/**
 * Renders the full-screen unlock ripple effect that plays upon successful biometric authentication.
 */
@Composable
private fun UnlockRippleEffect(viewModel: AuthRippleScrimViewModel, modifier: Modifier = Modifier) {
    val isEnabled = viewModel.showUnlockRipple
    when (viewModel.unlockAnimation) {
        AuthRippleScrimViewModel.UNLOCK_ANIMATION_WATER,
        AuthRippleScrimViewModel.UNLOCK_ANIMATION_WATERCOLOR -> {
            WaterUnlockEffect(viewModel, viewModel.unlockAnimation, modifier)
            return
        }
        AuthRippleScrimViewModel.UNLOCK_ANIMATION_GLOW,
        AuthRippleScrimViewModel.UNLOCK_ANIMATION_RAINBOW_GLOW -> {
            GlowUnlockEffect(
                viewModel,
                rainbow =
                    viewModel.unlockAnimation ==
                        AuthRippleScrimViewModel.UNLOCK_ANIMATION_RAINBOW_GLOW,
                modifier = modifier,
            )
            return
        }
    }
    if (viewModel.unlockRippleConfig == null) {
        // Nothing to play: release the shade window the ripple holds open.
        LaunchedEffect(isEnabled) { if (isEnabled) viewModel.finishShowingUnlockRipple() }
        return
    }
    viewModel.unlockRippleConfig?.let {
        Box(
            modifier
                .fillMaxSize()
                .rippleCircleEffect(
                    shaderConfig = it,
                    isEnabled = isEnabled,
                    onAnimationFinished = { viewModel.finishShowingUnlockRipple() },
                )
        )
    }
}

/**
 * L.L.E's water or watercolor effect over a live capture of the screen. It renders into its own
 * layer, so it needs the view to be attached to the window before it starts.
 */
@Composable
private fun WaterUnlockEffect(
    viewModel: AuthRippleScrimViewModel,
    animation: Int,
    modifier: Modifier = Modifier,
) {
    if (!viewModel.showUnlockRipple) return
    val origin = viewModel.unlockOrigin
    val fullscreen = viewModel.waterFullscreen
    val duration =
        if (fullscreen && animation == WaterRippleView.EFFECT_WATER) {
            AuthRippleScrimViewModel.WATER_FULLSCREEN_DURATION_MS
        } else {
            AuthRippleScrimViewModel.WATER_DURATION_MS
        }
    AndroidView(
        factory = { context ->
            WaterRippleView(context).apply {
                addOnAttachStateChangeListener(
                    object : View.OnAttachStateChangeListener {
                        override fun onViewAttachedToWindow(v: View) {
                            removeOnAttachStateChangeListener(this)
                            playUnlock(
                                origin.x,
                                origin.y,
                                duration,
                                animation,
                                /* highFrameRate= */ false,
                                fullscreen,
                                { viewModel.finishShowingUnlockRipple() },
                                { viewModel.fallBackToDefaultUnlockAnimation() },
                            )
                        }

                        override fun onViewDetachedFromWindow(v: View) {}
                    }
                )
            }
        },
        modifier = modifier.fillMaxSize(),
        onRelease = { it.cancel() },
    )
}

/** A glow wave from the sensor across the screen, white or rainbow, for the length of its run. */
@Composable
private fun GlowUnlockEffect(
    viewModel: AuthRippleScrimViewModel,
    rainbow: Boolean,
    modifier: Modifier = Modifier,
) {
    val isEnabled = viewModel.showUnlockRipple
    val shader = remember { GlowRippleShader() }
    val brush = remember(shader) { ShaderBrush(shader) }
    val progress = remember { Animatable(0f) }
    LaunchedEffect(isEnabled) {
        if (!isEnabled) return@LaunchedEffect
        progress.snapTo(0f)
        progress.animateTo(
            1f,
            tween(durationMillis = GlowRippleShader.DURATION_MS.toInt(), easing = LinearEasing),
        )
        viewModel.finishShowingUnlockRipple()
    }
    if (!isEnabled) return
    Box(
        modifier.fillMaxSize().drawBehind {
            val origin = viewModel.unlockOrigin
            shader.setGeometry(size.width.toInt(), size.height.toInt(), origin.x, origin.y, density)
            shader.setRainbow(rainbow)
            shader.setProgress(progress.value)
            drawRect(brush)
        }
    )
}
