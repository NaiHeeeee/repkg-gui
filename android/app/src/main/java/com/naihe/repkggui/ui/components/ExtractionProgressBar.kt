package com.naihe.repkggui.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

@Composable
internal fun ExtractionProgressBar(progress: () -> Float, indeterminate: Boolean, running: Boolean) {
    val colors = MaterialTheme.colorScheme
    val phase = if (running) {
        val transition = rememberInfiniteTransition(label = "Extraction progress sheen")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(if (indeterminate) 1250 else 2000, easing = LinearEasing)),
            label = "Extraction progress sweep"
        )
    } else {
        null
    }
    Canvas(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape)) {
        drawRect(colors.primaryContainer)
        val width = size.width * if (indeterminate) 0.32f else progress().coerceIn(0f, 1f)
        if (width <= 0f) return@Canvas

        val sweep = phase?.value ?: 0f
        val start = if (indeterminate) (size.width + width) * sweep - width else 0f
        val radius = CornerRadius(minOf(size.height, width) / 2f)
        val fillSize = Size(width, size.height)
        scale(scaleX = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f, scaleY = 1f) {
            drawRoundRect(colors.primary, Offset(start, 0f), fillSize, radius)
            if (!indeterminate && phase != null) {
                val halfSheen = width * 0.26f
                val center = (width + 2 * halfSheen) * sweep - halfSheen
                val sheen = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, colors.onPrimary.copy(alpha = 0.22f), Color.Transparent),
                    startX = center - halfSheen,
                    endX = center + halfSheen
                )
                drawRoundRect(sheen, size = fillSize, cornerRadius = radius)
            }
        }
    }
}
