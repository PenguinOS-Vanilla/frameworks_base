/*
 * Copyright (C) 2024 The Android Open Source Project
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

package com.android.systemui.shade.ui.composable

import androidx.compose.foundation.layout.offset
import androidx.compose.ui.layout.onSizeChanged
import android.annotation.SuppressLint
import android.content.res.Configuration
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.overscroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.android.compose.animation.scene.ContentScope
import com.android.compose.animation.scene.ElementKey
import com.android.compose.animation.scene.LowestZIndexContentPicker
import com.android.compose.animation.scene.content.state.TransitionState
import com.android.compose.modifiers.thenIf
import com.android.mechanics.behavior.VerticalExpandContainerSpec
import com.android.mechanics.behavior.verticalExpandContainerBackground
import com.android.mechanics.compose.modifier.motionDriver
import com.android.systemui.penguin.CosFeature
import com.android.systemui.penguin.CosShadeSwitch
import com.android.systemui.penguin.LocalLunarisSwitchArc
import com.android.systemui.penguin.lunarisSwitchRow
import com.android.systemui.penguin.LunarisSwitchArc
import com.android.systemui.penguin.rememberCosFeature
import com.android.systemui.qs.shared.style.glassBlurRegion
import com.android.systemui.qs.ui.composable.TileRevealFlag
import com.android.systemui.res.R
import com.android.systemui.scene.shared.model.Overlays
import com.android.systemui.scene.ui.composable.LocalSceneContainerPreloadedResources
import com.android.systemui.shade.ui.ShadeColors.shadePanel
import com.android.systemui.shade.ui.ShadeColors.shadePanelScrimBehind
import com.android.systemui.shade.ui.composable.OverlayShade.Colors
import com.android.systemui.shade.ui.composable.OverlayShade.Dimensions
import com.android.systemui.shade.ui.composable.OverlayShade.rememberShadeExpansionMotion
import kotlin.math.abs
import kotlin.math.min
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.launch

/** Renders a lightweight shade UI container, as an overlay. */
@Composable
fun ContentScope.OverlayShade(
    panelElement: ElementKey,
    alignmentOnWideScreens: Alignment.Horizontal,
    statusBarHeightPx: Int,
    enableTransparency: Boolean,
    onScrimClicked: () -> Unit,
    modifier: Modifier = Modifier,
    /** Tone of a COS panel when the shade does not blur, over the solid backdrop. */
    solidTone: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Transparent,
    onBackgroundPlaced: (bounds: Rect, topCornerRadius: Float, bottomCornerRadius: Float) -> Unit =
        { _, _, _ ->
        },
    header: @Composable () -> Unit,
    wide: Boolean = false,
    cosPanel: Boolean = false,
    /** Width of the floating panel, instead of [Dimensions.PanelWidth]. */
    panelWidth: Dp? = null,
    /** Blur only the screen corner behind the panel on large screens, not the whole screen. */
    cornerGlass: Boolean = panelWidth != null,
    content: @Composable () -> Unit,
) {
    val isFullWidth = LocalSceneContainerPreloadedResources.current.isFullWidthShade
    val spanWide = (wide || isLandscapeSplitShade()) && !isFullWidth
    val panelSpec = rememberShadeExpansionMotion(isFullWidth)
    val panelCornerRadiusPx = with(LocalDensity.current) { panelSpec.radius.toPx() }
    val panelAlignment =
        when {
            isFullWidth || spanWide -> Alignment.TopCenter
            alignmentOnWideScreens == Alignment.End -> Alignment.TopEnd
            else -> Alignment.TopStart
        }

    val switchMotion = remember { CosSwitchMotion() }
    val tabletSwitch = isTabletPanelSwitch()
    val layoutDirection = LocalLayoutDirection.current
    var width by remember { mutableIntStateOf(0) }
    var windowTop by remember { mutableFloatStateOf(0f) }
    // A large-screen panel floats in its corner like a control centre: only the corner behind it
    // is blurred, fading out past it, and it has no card of its own: the tiles and the
    // notification cards sit straight on that glass.
    val cornerBackdrop = cornerGlass && !spanWide && !isFullWidth
    val bareCorner = cornerBackdrop
    var panelBounds by remember { androidx.compose.runtime.mutableStateOf(Rect.Zero) }
    androidx.compose.runtime.DisposableEffect(cornerBackdrop) {
        if (cornerBackdrop) com.android.systemui.penguin.CornerGlass.acquire()
        onDispose {
            if (cornerBackdrop) com.android.systemui.penguin.CornerGlass.release()
        }
    }
    val rootView = androidx.compose.ui.platform.LocalView.current
    val rowHeight = with(LocalDensity.current) { SwitchRowHeight.toPx() }
    LaunchedEffect(switchMotion, rootView, rowHeight) {
        switchMotion.drive({ rootView.rootView.height.toFloat() }, rowHeight)
    }
    val lunarisArc =
        remember(switchMotion) {
            LunarisSwitchArc(
                moving = { switchMotion.moving },
                width = { width.toFloat() },
                rowOffset = switchMotion.rows,
            )
        }
    val side =
        (if (contentKey == Overlays.NotificationsShade) -1f else 1f) *
            (if (layoutDirection == LayoutDirection.Rtl) -1f else 1f)
    remember(switchMotion, layoutState, contentKey, side, tabletSwitch) {
        // A panel composed for the switch has no width yet: it fills the window.
        switchMotion.starting = {
            (layoutState.currentTransition as? TransitionState.Transition.ReplaceOverlay)
                ?.takeIf { it.key == CosShadeSwitch && !tabletSwitch }
                ?.let {
                    val shown =
                        if (contentKey == it.fromContent) it.progress else 1f - it.progress
                    side * (if (width > 0) width else rootView.rootView.width) * shown
                }
        }
    }
    LaunchedEffect(layoutState, contentKey, layoutDirection, tabletSwitch) {
        var lastOffset = 0f
        var lastNanos = 0L
        var speed = 0f
        var previousSpeed = 0f
        var settling = false
        var rebound: kotlinx.coroutines.Job? = null
        snapshotFlow {
                val transition =
                    layoutState.currentTransition as? TransitionState.Transition.ReplaceOverlay
                // A shade composed for the switch has no width on its first frame, so don't start
                // the rows from it.
                if (
                    transition == null ||
                        transition.key != CosShadeSwitch ||
                        width == 0 ||
                        tabletSwitch
                ) {
                    null
                } else {
                    val shown =
                        if (contentKey == transition.fromContent) transition.progress
                        else 1f - transition.progress
                    Pair(side * width * shown, transition.isUserInputOngoing)
                }
            }
            .onCompletion {
                switchMotion.follow(offset = null, dragging = false)
                switchMotion.rebound = 0f
            }
            .collect { state ->
                val now = System.nanoTime()
                // An interrupted opening keeps the switch running after the panel has settled.
                val arrived =
                    state == null ||
                        !state.second &&
                            abs(state.first) < ARRIVED_PX &&
                            abs(lastOffset) >= ARRIVED_PX
                if (state != null) {
                    if (settling && now > lastNanos) {
                        previousSpeed = speed
                        speed = (state.first - lastOffset) * 1e9f / (now - lastNanos)
                    }
                    settling = !state.second
                    lastOffset = state.first
                    lastNanos = now
                }
                if (arrived && settling) {
                    settling = false
                    val limit =
                        com.android.systemui.penguin.SwitchRebound.velocity(
                            rootView.resources.displayMetrics.density,
                            speed = Float.MAX_VALUE,
                        )
                    val last = if (abs(previousSpeed) > abs(speed)) previousSpeed else speed
                    val arrival = last.coerceIn(-limit, limit)
                    speed = 0f
                    previousSpeed = 0f
                    if (contentKey in layoutState.currentOverlays && arrival != 0f) {
                        rebound?.cancel()
                        // The spring only moves from its second frame on.
                        switchMotion.rebound += arrival * REBOUND_LEAD_SECONDS
                        rebound = launch {
                            androidx.compose.animation.core.animate(
                                initialValue = switchMotion.rebound,
                                targetValue = 0f,
                                initialVelocity = arrival,
                                animationSpec = com.android.systemui.penguin.SwitchRebound.spring,
                            ) { value, _ ->
                                switchMotion.rebound = value
                            }
                        }
                    }
                }
                switchMotion.follow(
                    state?.first,
                    dragging = state?.second ?: false,
                    away = if (state != null && width > 0) abs(state.first) / width else 0f,
                )
            }
    }
    Box(
        modifier
            .onGloballyPositioned {
                width = it.size.width
                windowTop = it.positionInWindow().y
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type == PointerEventType.Press) {
                            event.changes.firstOrNull()?.let {
                                CosSwitchMotion.fingerY = windowTop + it.position.y
                            }
                        }
                    }
                }
            }
    ) {
      CompositionLocalProvider(
          LocalCosSwitchMotion provides switchMotion,
          LocalLunarisSwitchArc provides lunarisArc,
      ) {
        if (cornerBackdrop) {
            val visibility = remember(layoutState, contentKey) {
                { overlayShown(this@OverlayShade) * com.android.systemui.penguin.ShadeLaunchFade.alpha }
            }
            CornerGlassBackdrop(panel = { panelBounds }, visibility = visibility)
        }
        OverlayScrim(
            // The COS backdrop behind both shades is the same glass, so neither dims it further;
            // otherwise a Quick Settings style without the COS panel darkens its shade alone.
            showBackgroundColor =
                enableTransparency &&
                    !cosPanel &&
                    !cornerBackdrop &&
                    !rememberCosFeature(CosFeature.ShadeLook),
            onClicked = onScrimClicked,
        )

        Box(
            modifier =
                Modifier.fillMaxSize()
                    .panelContainerPadding(
                        isFullWidth,
                        if (spanWide) Alignment.CenterHorizontally else alignmentOnWideScreens,
                        statusBarHeightPx,
                        panelWidth,
                    ),
            contentAlignment = panelAlignment,
        ) {
            Panel(
                enableTransparency = enableTransparency,
                cosPanel = cosPanel || bareCorner,
                solidTone =
                    if (enableTransparency || bareCorner) Color.Transparent else solidTone,
                spec = panelSpec,
                modifier =
                    Modifier.overscroll(verticalOverscrollEffect)
                        .element(panelElement)
                        .thenIf(TileRevealFlag.isEnabled) {
                            Modifier.motionDriver(
                                contentScope = this@OverlayShade,
                                label = "OverlayShade",
                            )
                        }
                        .then(
                            if (spanWide) Modifier.fillMaxWidth()
                            else Modifier.width(panelWidth ?: Dimensions.PanelWidth)
                        )
                        .thenIf(isFullWidth) {
                            Modifier.fillMaxHeight().clickable(
                                interactionSource = null,
                                indication = null,
                                onClick = onScrimClicked,
                            )
                        }
                        // TODO(440566878): Investigate if this can be optimized by replacing with
                        // onLayoutRectChanged.
                        .onPlaced { coordinates ->
                            val bounds = coordinates.boundsInWindow()
                            if (cornerBackdrop) panelBounds = bounds
                            val isTopRounded = panelSpec.isFloating
                            val bottomCornerRadius: Float =
                                if (isTopRounded) {
                                    min(panelCornerRadiusPx, bounds.height / 2)
                                } else {
                                    min(panelCornerRadiusPx, bounds.height)
                                }
                            val topCornerRadius = if (isTopRounded) bottomCornerRadius else 0f
                            onBackgroundPlaced(bounds, topCornerRadius, bottomCornerRadius)
                        },
                header = header.takeIf { isFullWidth },
                content = {
                    // No approach layout: the lookahead width would misplace the content while the
                    // panel moves.
                    Box { content() }
                },
            )
        }

        if (!isFullWidth) {
            header()
        }
      }
    }
}

/** How far [scope]'s overlay is shown, with the glass leading the panel in and out. */
private fun overlayShown(scope: ContentScope): Float {
    val state = scope.layoutState
    val key = scope.contentKey
    val transition = state.currentTransition
    val shown =
        when {
            transition?.toContent == key -> transition!!.progress
            transition?.fromContent == key -> 1f - transition!!.progress
            state.transitionState.currentOverlays.any { it == key } -> 1f
            else -> 0f
        }
    return androidx.compose.animation.core.LinearOutSlowInEasing.transform(
        (shown / CORNER_GLASS_LEAD).coerceIn(0f, 1f)
    )
}

private const val CORNER_GLASS_LEAD = 0.35f

@Composable
private fun ContentScope.Panel(
    enableTransparency: Boolean,
    cosPanel: Boolean = false,
    solidTone: Color = Color.Transparent,
    spec: VerticalExpandContainerSpec,
    modifier: Modifier = Modifier,
    header: (@Composable () -> Unit)?,
    content: @Composable () -> Unit,
) {
    // The shade background only fades while the panel's content slides over it.
    // bowing past the panel are not cut.
    val switchMotion = LocalCosSwitchMotion.current
    val switching = switchMotion?.active == true
    var panelWidth by remember { mutableIntStateOf(0) }
    val switchAlpha =
        if (switching && panelWidth > 0) {
            val moved = (kotlin.math.abs(switchMotion!!.offset) / panelWidth).coerceIn(0f, 1f)
            1f - com.android.systemui.qs.LunarisQsMotion.panelSwipeAlpha(moved)
        } else {
            1f
        }
    val color =
        when {
            // The lock wallpaper behind the shade stays clear, see ShadeLockWallpaperLayer.
            rememberShadeLockWallpaper() -> Color.Transparent
            cosPanel -> solidTone
            else -> Colors.panelBackground(enableTransparency)
        }
    val background =
        if (color.alpha == 0f) Modifier
        else
            Modifier.verticalExpandContainerBackground(
                color.copy(alpha = color.alpha * switchAlpha),
                spec,
            )
    // A full-width panel fills the screen with square corners, which the screen's own corners
    // hide only at full size: scaled while it reveals or switches, it showed as a box. Round it
    // like the screen so it shrinks into a card instead.
    val context = LocalContext.current
    val screenCorner =
        remember(context, spec.isFloating) {
            if (spec.isFloating) 0f
            else
                com.android.internal.policy.ScreenDecorationsUtils.getWindowCornerRadius(context)
        }
    Box(
        modifier =
            modifier
                .disableSwipesWhenScrolling()
                .onSizeChanged { panelWidth = it.width }
                .thenIf(screenCorner > 0f) {
                    Modifier.clip(
                        androidx.compose.foundation.shape.RoundedCornerShape(screenCorner)
                    )
                }
                .then(background)
    ) {
        Column(
            Modifier.offset {
                    androidx.compose.ui.unit.IntOffset(
                        Math.round(switchMotion?.position ?: 0f),
                        0,
                    )
                }
        ) {
            header?.let {
                Box(Modifier.lunarisSwitchRow(LocalLunarisSwitchArc.current)) { it() }
            }
            content()
        }
    }
}

private const val ARRIVED_PX = 0.5f
private const val REBOUND_LEAD_SECONDS = 0.008f
private val SwitchRowHeight = 88.dp

/** Tablets switch between their side-by-side COS panels by fading instead of sliding. */
@Composable
fun isTabletPanelSwitch(): Boolean =
    !LocalSceneContainerPreloadedResources.current.isFullWidthShade &&
        LocalConfiguration.current.smallestScreenWidthDp >= 600

@Composable
fun isLandscapeSplitShade(): Boolean {
    val configuration = LocalConfiguration.current
    return !LocalSceneContainerPreloadedResources.current.isFullWidthShade &&
        configuration.orientation == Configuration.ORIENTATION_LANDSCAPE &&
        configuration.smallestScreenWidthDp < 600
}

@Composable
@ReadOnlyComposable
@SuppressLint("ConfigurationScreenWidthHeight")
private fun getHalfScreenWidth() = LocalConfiguration.current.screenWidthDp.dp / 2

@Composable
private fun Modifier.panelContainerPadding(
    isFullWidthPanel: Boolean,
    alignment: Alignment.Horizontal,
    statusBarHeightPx: Int,
    panelWidth: Dp?,
): Modifier {
    if (isFullWidthPanel) {
        return this
    }
    // Half the screen on wide screens, unless the panel asks for more.
    val edge = Dimensions.PanelPaddingHorizontal
    val halfScreenWidth =
        if (panelWidth == null) getHalfScreenWidth()
        else {
            minOf(getHalfScreenWidth(), getHalfScreenWidth() * 2 - edge - panelWidth)
                .coerceAtLeast(edge)
        }
    val (startPadding, endPadding) =
        when (alignment) {
            Alignment.Start -> Dimensions.PanelPaddingHorizontal to halfScreenWidth
            Alignment.End -> halfScreenWidth to Dimensions.PanelPaddingHorizontal
            else -> Dimensions.PanelPaddingHorizontal to Dimensions.PanelPaddingHorizontal
        }
    val paddings = PaddingValues(start = startPadding, end = endPadding)
    val layoutDirection = LocalLayoutDirection.current
    return windowInsetsPadding(
        WindowInsets.safeDrawing
            .union(WindowInsets(top = statusBarHeightPx))
            .union(
                WindowInsets(
                    left = paddings.calculateLeftPadding(layoutDirection),
                    right = paddings.calculateRightPadding(layoutDirection),
                )
            )
    )
}

object OverlayShade {
    object Elements {
        val Scrim = ElementKey("OverlayShadeScrim", contentPicker = LowestZIndexContentPicker)
    }

    object Colors {
        val ScrimBackground: Color
            @Composable
            @ReadOnlyComposable
            get() = Color(shadePanelScrimBehind(LocalContext.current))

        @Composable
        @ReadOnlyComposable
        fun panelBackground(transparencyEnabled: Boolean): Color {
            return Color(
                shadePanel(
                    context = LocalContext.current,
                    blurSupported = transparencyEnabled,
                    withScrim = false,
                )
            )
        }
    }

    object Dimensions {
        val PanelCornerRadius: Dp
            @Composable
            @ReadOnlyComposable
            get() = dimensionResource(R.dimen.overlay_shade_panel_shape_radius)

        val PanelPaddingHorizontal: Dp
            @Composable
            @ReadOnlyComposable
            get() = dimensionResource(R.dimen.shade_panel_margin_horizontal)

        val PanelWidth: Dp
            @Composable @ReadOnlyComposable get() = dimensionResource(R.dimen.shade_panel_width)
    }

    @Composable
    fun rememberShadeExpansionMotion(isFullWidth: Boolean): VerticalExpandContainerSpec {
        val radius = if (isFullWidth) 0.dp else Dimensions.PanelCornerRadius
        return remember(radius, isFullWidth) {
            VerticalExpandContainerSpec(isFloating = !isFullWidth, radius = radius)
        }
    }
}
