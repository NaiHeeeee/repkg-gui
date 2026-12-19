package com.naihe.repkggui.ui.components

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import com.naihe.repkggui.ui.theme.LocalIsDarkTheme
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.Stroke
import android.view.RoundedCorner
import androidx.activity.BackEventCompat
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp

/**
 * Material 3 decelerated interpolator for predictive back pre-commit gestures.
 * Matches Android's standard predictive back easing curve so small initial drags feel responsive.
 */
private val PredictiveBackDecelerate = CubicBezierEasing(0.1f, 0.1f, 0f, 1f)

internal const val SLIDE_BACK_MAX_REVEAL_FRACTION = 0.80f
internal const val SETTINGS_BACK_MAX_REVEAL_FRACTION = SLIDE_BACK_MAX_REVEAL_FRACTION
internal const val SELECTION_BACK_MAX_DOCK_PEEK = 0.72f

internal data class PredictiveBackTransform(
    val easedProgress: Float,
    val scale: Float,
    val translationX: Float,
    val translationY: Float,
    val cornerRadiusPx: Float,
    val rect: Rect
)

internal data class TabBackTransform(
    val easedProgress: Float,
    val revealFraction: Float,
    val foregroundTranslationX: Float,
    val backgroundTranslationX: Float,
    val backgroundAlpha: Float,
    val scrimAlpha: Float,
    val dockPreviewIndex: Float
)

internal data class DialogBackTransform(
    val easedProgress: Float,
    val scale: Float,
    val translationY: Float,
    val alpha: Float
)

internal fun easePredictiveBackProgress(rawProgress: Float): Float =
    PredictiveBackDecelerate.transform(rawProgress.coerceIn(0f, 1f))

/**
 * Balanced 1:1 finger-tracking curve for full-page slide-reveal gestures (Settings subpages and
 * top-level Tab back). Responsive on initial touch without feeling front-loaded across wide
 * screen travel so users can smoothly inspect the complete destination page underneath.
 */
internal fun easeSlideRevealProgress(rawProgress: Float): Float {
    val linear = rawProgress.coerceIn(0f, 1f)
    return lerp(linear, easePredictiveBackProgress(linear), 0.28f)
}

internal fun resolveDisplayCornerRadiusPx(
    detectedCornerPx: Float?,
    fallbackPx: Float
): Float {
    val safeFallback = fallbackPx.coerceAtLeast(0f)
    val detected = detectedCornerPx?.takeIf { it.isFinite() && it > 0f } ?: return safeFallback
    return detected.coerceIn(safeFallback * 0.5f, safeFallback * 1.85f)
}

internal fun computeDetachedCornerRadiusPx(
    easedProgress: Float,
    startCornerPx: Float,
    targetCornerPx: Float
): Float {
    val eased = easedProgress.coerceIn(0f, 1f)
    if (eased <= 0.001f) return 0f
    return lerp(startCornerPx.coerceAtLeast(0f), targetCornerPx.coerceAtLeast(0f), eased)
}

@Composable
internal fun rememberDisplayCornerRadiusPx(fallbackDp: Dp = 28.dp): Float {
    val view = LocalView.current
    val density = LocalDensity.current
    val fallbackPx = with(density) { fallbackDp.toPx() }
    return remember(view, fallbackPx) {
        val insets = view.rootWindowInsets
        val corners = listOfNotNull(
            insets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius,
            insets?.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)?.radius,
            insets?.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT)?.radius,
            insets?.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_RIGHT)?.radius
        ).filter { it > 0 }
        resolveDisplayCornerRadiusPx(corners.maxOrNull()?.toFloat(), fallbackPx)
    }
}

/**
 * Computes Material 3 predictive back pre-commit container geometry for a full-screen surface.
 *
 * The surface scales down toward [minScale], rounds its corners from [startCornerPx] (or 0 when
 * unset) toward [maxCornerPx], shifts horizontally away from the swiped screen edge while
 * maintaining [edgeMarginPx] clearance, and subtly tracks vertical finger movement within
 * ±[maxVerticalShiftPx].
 */
internal fun computePredictiveBackTransform(
    widthPx: Float,
    heightPx: Float,
    rawProgress: Float,
    swipeEdge: Int,
    touchDeltaYPx: Float = 0f,
    minScale: Float = 0.78f,
    maxCornerPx: Float = 0f,
    edgeMarginPx: Float = 0f,
    maxVerticalShiftPx: Float = 0f,
    startCornerPx: Float = 0f
): PredictiveBackTransform {
    val safeW = widthPx.coerceAtLeast(1f)
    val safeH = heightPx.coerceAtLeast(1f)
    val eased = easePredictiveBackProgress(rawProgress)
    val scale = lerp(1f, minScale.coerceIn(0.5f, 1f), eased)
    val scaledW = safeW * scale
    val scaledH = safeH * scale

    val horizontalSlack = ((safeW - scaledW) * 0.5f - edgeMarginPx).coerceAtLeast(0f)
    val direction = if (swipeEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f
    val shiftX = direction * horizontalSlack * eased

    val verticalSlack = ((safeH - scaledH) * 0.5f - edgeMarginPx).coerceAtLeast(0f)
    val verticalCap = minOf(maxVerticalShiftPx.coerceAtLeast(0f), verticalSlack)
    val shiftY = if (verticalCap > 0f && eased > 0f) {
        (touchDeltaYPx * 0.25f).coerceIn(-verticalCap, verticalCap) * eased
    } else {
        0f
    }

    val left = (safeW - scaledW) * 0.5f + shiftX
    val top = (safeH - scaledH) * 0.5f + shiftY
    val cornerPx = if (startCornerPx > 0f) {
        computeDetachedCornerRadiusPx(eased, startCornerPx, maxCornerPx)
    } else {
        maxCornerPx.coerceAtLeast(0f) * eased
    }
    return PredictiveBackTransform(
        easedProgress = eased,
        scale = scale,
        translationX = shiftX,
        translationY = shiftY,
        cornerRadiusPx = cornerPx,
        rect = Rect(left, top, left + scaledW, top + scaledH)
    )
}

/**
 * Unified slide-reveal progress for full-screen horizontal back transitions.
 * Maps both enter/exit [transitionProgress] (0 = dismissed, 1 = fully open) and predictive
 * [backProgress] (0 = idle, 1 = max pre-commit drag) onto a single continuous [0, 1] axis so
 * releasing a swipe hands off to the exit spring with zero discontinuity.
 */
internal fun computeSettingsSlideRevealProgress(
    transitionProgress: Float,
    backProgress: Float,
    maxRevealFraction: Float = SLIDE_BACK_MAX_REVEAL_FRACTION
): Float {
    val t = transitionProgress.coerceIn(0f, 1f)
    val backEased = easeSlideRevealProgress(backProgress)
    val reveal = (backEased * maxRevealFraction.coerceIn(0f, 1f)).coerceIn(0f, 1f)
    return (t * (1f - reveal)).coerceIn(0f, 1f)
}

/**
 * Computes continuous scrim alpha for [WallpaperDetailOverlay], preventing a dark flash when
 * transitioning from predictive back or pull-to-dismiss into the closing animation.
 */
internal fun computeDetailScrimAlpha(
    openProgress: Float,
    dragFraction: Float,
    backProgress: Float,
    capturedCloseScrimScale: Float,
    isOpen: Boolean,
    maxAlpha: Float = 0.36f
): Float {
    val p = openProgress.coerceIn(0f, 1f)
    val interactiveScale = if (isOpen) {
        (1f - dragFraction.coerceIn(0f, 1f)) * (1f - easePredictiveBackProgress(backProgress) * 0.68f)
    } else {
        capturedCloseScrimScale.coerceIn(0f, 1f)
    }
    return (maxAlpha * p * interactiveScale).coerceIn(0f, 1f)
}

/**
 * Subtle depth scale for the underlying library layer when a foreground detail overlay is open.
 */
internal fun computeBackgroundDepthScale(
    foregroundProgress: Float,
    minScale: Float = 0.96f
): Float = lerp(1f, minScale.coerceIn(0.9f, 1f), foregroundProgress.coerceIn(0f, 1f))

/**
 * Subtle outline alpha that keeps detached predictive-back surfaces legible against Dark / AMOLED
 * backgrounds without cluttering idle full-screen layouts.
 */
internal fun predictiveBackEdgeOutlineAlpha(
    activityFraction: Float,
    isDarkTheme: Boolean
): Float {
    val f = activityFraction.coerceIn(0f, 1f)
    if (f <= 0.001f) return 0f
    val maxAlpha = if (isDarkTheme) 0.55f else 0.18f
    return maxAlpha * (f * 3f).coerceAtMost(1f)
}

/**
 * Full-page slide-reveal geometry for predictive back from non-home top-level tabs (Extract /
 * Settings) to the live Library screen underneath, plus synced Liquid Glass Dock lens preview.
 */
internal fun computeTabBackTransform(
    widthPx: Float,
    selectedTab: Int,
    rawProgress: Float,
    maxRevealFraction: Float = SLIDE_BACK_MAX_REVEAL_FRACTION,
    backgroundParallaxFraction: Float = 0.22f,
    dockPreviewFraction: Float = 0.85f
): TabBackTransform {
    val eased = easeSlideRevealProgress(rawProgress)
    val safeWidth = widthPx.coerceAtLeast(1f)
    val reveal = (eased * maxRevealFraction.coerceIn(0f, 1f)).coerceIn(0f, 1f)
    val foregroundPresence = (1f - reveal).coerceIn(0f, 1f)
    val startTab = selectedTab.coerceAtLeast(0).toFloat()
    return TabBackTransform(
        easedProgress = eased,
        revealFraction = reveal,
        foregroundTranslationX = safeWidth * reveal,
        backgroundTranslationX = -safeWidth * backgroundParallaxFraction.coerceIn(0f, 0.5f) * foregroundPresence,
        backgroundAlpha = lerp(1f, 0.78f, foregroundPresence),
        scrimAlpha = 0.14f * foregroundPresence,
        dockPreviewIndex = lerp(startTab, 0f, eased * dockPreviewFraction.coerceIn(0f, 1f))
    )
}

/**
 * Pre-commit scale, vertical drift, and fade for confirmation dialogs during predictive back.
 */
internal fun computeDialogBackTransform(
    rawProgress: Float,
    maxTranslationYPx: Float,
    minScale: Float = 0.90f,
    minAlpha: Float = 0.72f
): DialogBackTransform {
    val eased = easePredictiveBackProgress(rawProgress)
    return DialogBackTransform(
        easedProgress = eased,
        scale = lerp(1f, minScale.coerceIn(0.75f, 1f), eased),
        translationY = maxTranslationYPx.coerceAtLeast(0f) * eased,
        alpha = lerp(1f, minAlpha.coerceIn(0.3f, 1f), eased)
    )
}

internal fun Modifier.slideRevealBackground(progress: () -> Float) = graphicsLayer {
    val effective = progress()
    translationX = -size.width * 0.22f * effective
    alpha = lerp(1f, 0.78f, effective)
}

@Composable
internal fun Modifier.slideRevealForeground(progress: () -> Float): Modifier {
    val density = LocalDensity.current
    val isDarkTheme = LocalIsDarkTheme.current
    val outlineColor = MaterialTheme.colorScheme.outlineVariant
    val displayCornerPx = rememberDisplayCornerRadiusPx(fallbackDp = 28.dp)
    val backShadowPx = with(density) { 18.dp.toPx() }
    val outlineStrokePx = with(density) { 1.dp.toPx() }
    return this
        .graphicsLayer {
            val effective = progress()
            val reveal = (1f - effective).coerceIn(0f, 1f)
            val cornerPx = computeDetachedCornerRadiusPx(reveal, displayCornerPx, displayCornerPx)
            translationX = size.width * reveal
            clip = cornerPx > 0.5f
            if (clip) {
                shape = RoundedCornerShape(cornerPx)
            }
            shadowElevation = backShadowPx * (reveal * effective * 4f).coerceIn(0f, 1f)
        }
        .drawWithContent {
            drawContent()
            val effective = progress()
            val reveal = (1f - effective).coerceIn(0f, 1f)
            val edgeAlpha = predictiveBackEdgeOutlineAlpha(
                activityFraction = (reveal * effective * 4f).coerceIn(0f, 1f),
                isDarkTheme = isDarkTheme
            )
            if (edgeAlpha > 0.001f) {
                val cornerPx = computeDetachedCornerRadiusPx(reveal, displayCornerPx, displayCornerPx)
                drawRoundRect(
                    color = outlineColor.copy(alpha = edgeAlpha),
                    cornerRadius = CornerRadius(cornerPx, cornerPx),
                    style = Stroke(width = outlineStrokePx)
                )
            }
        }
}
