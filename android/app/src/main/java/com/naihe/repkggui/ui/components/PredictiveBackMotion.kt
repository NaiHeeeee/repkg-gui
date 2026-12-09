package com.naihe.repkggui.ui.components

import androidx.activity.BackEventCompat
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.util.lerp

/**
 * Material 3 decelerated interpolator for predictive back pre-commit gestures.
 * Matches Android's standard predictive back easing curve so small initial drags feel responsive.
 */
private val PredictiveBackDecelerate = CubicBezierEasing(0.1f, 0.1f, 0f, 1f)

internal data class PredictiveBackTransform(
    val easedProgress: Float,
    val scale: Float,
    val translationX: Float,
    val translationY: Float,
    val cornerRadiusPx: Float,
    val rect: Rect
)

internal fun easePredictiveBackProgress(rawProgress: Float): Float =
    PredictiveBackDecelerate.transform(rawProgress.coerceIn(0f, 1f))

/**
 * Computes Material 3 predictive back pre-commit container geometry for a full-screen surface.
 *
 * The surface scales down toward [minScale], rounds its corners up to [maxCornerPx], shifts
 * horizontally away from the swiped screen edge while maintaining [edgeMarginPx] clearance,
 * and subtly tracks vertical finger movement within ±[maxVerticalShiftPx].
 */
internal fun computePredictiveBackTransform(
    widthPx: Float,
    heightPx: Float,
    rawProgress: Float,
    swipeEdge: Int,
    touchDeltaYPx: Float = 0f,
    minScale: Float = 0.85f,
    maxCornerPx: Float = 0f,
    edgeMarginPx: Float = 0f,
    maxVerticalShiftPx: Float = 0f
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
    return PredictiveBackTransform(
        easedProgress = eased,
        scale = scale,
        translationX = shiftX,
        translationY = shiftY,
        cornerRadiusPx = maxCornerPx.coerceAtLeast(0f) * eased,
        rect = Rect(left, top, left + scaledW, top + scaledH)
    )
}
