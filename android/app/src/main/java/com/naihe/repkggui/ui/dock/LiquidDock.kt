/*
 * Adapted from Kyant0/AndroidLiquidGlass (https://github.com/Kyant0/AndroidLiquidGlass)
 * Copyright 2025 Kyant
 * Licensed under the Apache License, Version 2.0 (see android/THIRD_PARTY_LICENSES/AndroidLiquidGlass-LICENSE).
 */
package com.naihe.repkggui.ui.dock

import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.fastRoundToInt
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import com.naihe.repkggui.ui.theme.LocalIsDarkTheme
import kotlin.math.abs
import kotlin.math.sign
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

data class DockDestination(
    val icon: ImageVector,
    val label: String
)

private val LocalDockTabScale = staticCompositionLocalOf { { 1f } }

/**
 * Floating capsule tab bar with icons and labels built on Kyant0/AndroidLiquidGlass (`backdrop:1.0.6`).
 *
 * - Android 13+ (API 33+): full AGSL vibrancy + blur + refractive lens + chromatic aberration.
 * - Android 12 (API 31-32): `lens()` safely no-ops inside `backdrop`, yielding smooth hardware
 *   `RenderEffect` vibrancy + blur + frosted neutral surface tint.
 */
@Composable
fun LiquidGlassDock(
    destinations: List<DockDestination>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    previewIndex: Float? = null
) {
    val tabsCount = destinations.size
    if (tabsCount == 0) return

    val isDark = LocalIsDarkTheme.current
    val accentColor = MaterialTheme.colorScheme.primary
    val inactiveIconColor = MaterialTheme.colorScheme.onSurface.copy(alpha = if (isDark) 0.78f else 0.72f)
    val containerColor = if (isDark) {
        MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.56f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.62f)
    }

    val tabsBackdrop = rememberLayerBackdrop()

    BoxWithConstraints(
        modifier = modifier.widthIn(max = if (tabsCount >= 4) 340.dp else 280.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        val density = LocalDensity.current
        val tabWidth = with(density) {
            (constraints.maxWidth.toFloat() - 8f.dp.toPx()) / tabsCount
        }

        val containerWidth by rememberUpdatedState(constraints.maxWidth)
        val currentItemWidth by rememberUpdatedState(tabWidth)
        val offsetAnimation = remember { Animatable(0f) }
        val panelOffset by remember(density) {
            derivedStateOf {
                val fraction = (offsetAnimation.value / containerWidth.coerceAtLeast(1))
                    .fastCoerceIn(-1f, 1f)
                with(density) {
                    4f.dp.toPx() * fraction.sign * EaseOut.transform(abs(fraction))
                }
            }
        }

        val isLtr by rememberUpdatedState(LocalLayoutDirection.current == LayoutDirection.Ltr)
        val animationScope = rememberCoroutineScope()
        var currentIndex by remember { mutableIntStateOf(selectedIndex) }

        var dragStartIndex by remember { mutableIntStateOf(currentIndex) }
        val dampedDragAnimation = remember(animationScope, tabsCount) {
            DampedDragAnimation(
                animationScope = animationScope,
                initialValue = selectedIndex.toFloat(),
                valueRange = 0f..(tabsCount - 1).toFloat(),
                visibilityThreshold = 0.001f,
                initialScale = 1f,
                pressedScale = 64f / 50f,
                onDragStarted = { dragStartIndex = currentIndex },
                onDragStopped = { cancelled ->
                    val targetIndex = if (cancelled) dragStartIndex
                        else targetValue.fastRoundToInt().fastCoerceIn(0, tabsCount - 1)
                    if (!cancelled) currentIndex = targetIndex
                    updateValue(targetIndex.toFloat())
                    animationScope.launch {
                        offsetAnimation.animateTo(0f, spring(1f, 300f, 0.5f))
                    }
                },
                onDrag = { _, dragAmount ->
                    if (currentItemWidth > 0f) {
                        updateValue(
                            (targetValue + dragAmount.x / currentItemWidth * if (isLtr) 1f else -1f)
                                .fastCoerceIn(0f, (tabsCount - 1).toFloat())
                        )
                    }
                    animationScope.launch {
                        offsetAnimation.snapTo(offsetAnimation.value + dragAmount.x)
                    }
                }
            )
        }

        val latestOnSelect by rememberUpdatedState(onSelect)

        LaunchedEffect(selectedIndex) {
            if (currentIndex != selectedIndex) {
                currentIndex = selectedIndex
            }
        }

        LaunchedEffect(previewIndex, currentIndex) {
            if (previewIndex != null) {
                dampedDragAnimation.updateValue(previewIndex)
            } else if (dampedDragAnimation.targetValue != currentIndex.toFloat()) {
                dampedDragAnimation.animateToValue(currentIndex.toFloat())
            }
        }

        LaunchedEffect(dampedDragAnimation) {
            snapshotFlow { currentIndex }
                .drop(1)
                .collectLatest { index ->
                    if (dampedDragAnimation.targetValue != index.toFloat()) {
                        dampedDragAnimation.animateToValue(index.toFloat())
                    }
                    latestOnSelect(index)
                }
        }

        val interactiveHighlight = remember(animationScope, dampedDragAnimation) {
            InteractiveHighlight(
                animationScope = animationScope,
                position = { size, _ ->
                    Offset(
                        if (isLtr) (dampedDragAnimation.value + 0.5f) * currentItemWidth + panelOffset
                        else size.width - (dampedDragAnimation.value + 0.5f) * currentItemWidth + panelOffset,
                        size.height / 2f
                    )
                }
            )
        }

        val tabsContent: @Composable RowScope.() -> Unit = {
            destinations.forEachIndexed { index, dest ->
                DockIconTab(
                    icon = dest.icon,
                    label = dest.label,
                    selected = index == currentIndex,
                    tint = inactiveIconColor,
                    onClick = { currentIndex = index }
                )
            }
        }

        // Base frosted liquid-glass capsule dock (keeps exact unshifted coordinates aligned with tabsBackdrop)
        Row(
            modifier = Modifier
                .graphicsLayer { translationX = panelOffset }
                .drawBackdrop(
                    backdrop = backdrop,
                    shape = { Capsule() },
                    effects = {
                        vibrancy()
                        blur(10f.dp.toPx())
                        lens(22f.dp.toPx(), 22f.dp.toPx())
                    },
                    highlight = { Highlight.Default.copy(alpha = if (isDark) 0.55f else 0.85f) },
                    shadow = { Shadow(radius = 18f.dp, alpha = if (isDark) 0.45f else 0.18f) },
                    onDrawSurface = { drawRect(containerColor) }
                )
                .then(interactiveHighlight.modifier)
                .height(62f.dp)
                .fillMaxWidth()
                .padding(4f.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = tabsContent
        )

        // Hidden tinted accent layer captured into tabsBackdrop for refractive water-drop magnification
        CompositionLocalProvider(
            LocalDockTabScale provides { lerp(1f, 1.12f, dampedDragAnimation.pressProgress) }
        ) {
            Row(
                modifier = Modifier
                    .clearAndSetSemantics {}
                    .alpha(0f)
                    .layerBackdrop(tabsBackdrop)
                    .graphicsLayer { translationX = panelOffset }
                    .drawBackdrop(
                        backdrop = backdrop,
                        shape = { Capsule() },
                        effects = {
                            vibrancy()
                            blur(10f.dp.toPx())
                            lens(22f.dp.toPx(), 22f.dp.toPx())
                        },
                        highlight = {
                            val progress = dampedDragAnimation.pressProgress
                            Highlight.Default.copy(alpha = progress)
                        },
                        onDrawSurface = { drawRect(containerColor) }
                    )
                    .then(interactiveHighlight.modifier)
                    .height(54f.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 4f.dp)
                    .graphicsLayer(colorFilter = ColorFilter.tint(accentColor)),
                verticalAlignment = Alignment.CenterVertically,
                content = tabsContent
            )
        }

        // Draggable refractive liquid-glass water-drop active pill with subtle optical dispersion on press/drag
        Box(
            modifier = Modifier
                .padding(horizontal = 4f.dp)
                .graphicsLayer {
                    translationX = if (isLtr) {
                        dampedDragAnimation.value * tabWidth + panelOffset
                    } else {
                        size.width - (dampedDragAnimation.value + 1f) * tabWidth + panelOffset
                    }
                }
                .then(interactiveHighlight.gestureModifier)
                .then(dampedDragAnimation.modifier)
                .drawBackdrop(
                    backdrop = rememberCombinedBackdrop(backdrop, tabsBackdrop),
                    shape = { Capsule() },
                    effects = {
                        val progress = dampedDragAnimation.pressProgress
                        lens(
                            refractionHeight = 8f.dp.toPx() * progress,
                            refractionAmount = 11f.dp.toPx() * progress,
                            chromaticAberration = true
                        )
                    },
                    highlight = {
                        val progress = dampedDragAnimation.pressProgress
                        Highlight.Default.copy(alpha = progress)
                    },
                    shadow = {
                        val progress = dampedDragAnimation.pressProgress
                        Shadow(alpha = progress)
                    },
                    innerShadow = {
                        val progress = dampedDragAnimation.pressProgress
                        InnerShadow(radius = 8f.dp * progress, alpha = progress)
                    },
                    layerBlock = {
                        scaleX = dampedDragAnimation.scaleX
                        scaleY = dampedDragAnimation.scaleY
                        val velocity = dampedDragAnimation.velocity / 10f
                        scaleX /= 1f - (velocity * 0.75f).fastCoerceIn(-0.2f, 0.2f)
                        scaleY *= 1f - (velocity * 0.25f).fastCoerceIn(-0.2f, 0.2f)
                    },
                    onDrawSurface = {
                        val progress = dampedDragAnimation.pressProgress
                        drawRect(
                            color = accentColor.copy(alpha = if (isDark) 0.20f else 0.14f),
                            alpha = 1f - progress
                        )
                        drawRect(Color.Black.copy(alpha = 0.03f * progress))
                    }
                )
                .height(54f.dp)
                .fillMaxWidth(1f / tabsCount)
        )
    }
}

@Composable
private fun RowScope.DockIconTab(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    tint: Color,
    onClick: () -> Unit
) {
    val scale = LocalDockTabScale.current
    Column(
        modifier = Modifier
            .semantics {
                this.selected = selected
            }
            .clip(Capsule())
            .clickable(
                interactionSource = null,
                indication = null,
                role = Role.Tab,
                onClick = onClick
            )
            .fillMaxHeight()
            .weight(1f)
            .graphicsLayer {
                val s = scale()
                scaleX = s
                scaleY = s
            },
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(21.dp)
        )
        Text(
            text = label,
            color = tint,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Compact Liquid Glass segmented bar matching the bottom Dock's refractive water-drop physics,
 * resized (full-width × 46dp) for filter & sort option selection.
 */
@Composable
fun LiquidGlassSegmentedSelector(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    icons: List<ImageVector?>? = null
) {
    val tabsCount = options.size
    if (tabsCount == 0) return

    val isDark = LocalIsDarkTheme.current
    val accentColor = MaterialTheme.colorScheme.primary
    val inactiveTextColor = MaterialTheme.colorScheme.onSurface.copy(alpha = if (isDark) 0.78f else 0.74f)
    val containerColor = if (isDark) {
        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.56f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.66f)
    }

    val segmentsBackdrop = rememberLayerBackdrop()

    BoxWithConstraints(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.CenterStart
    ) {
        val density = LocalDensity.current
        val segmentWidth = with(density) {
            (constraints.maxWidth.toFloat() - 8f.dp.toPx()) / tabsCount
        }

        val containerWidth by rememberUpdatedState(constraints.maxWidth)
        val currentItemWidth by rememberUpdatedState(segmentWidth)
        val offsetAnimation = remember { Animatable(0f) }
        val panelOffset by remember(density) {
            derivedStateOf {
                val fraction = (offsetAnimation.value / containerWidth.coerceAtLeast(1))
                    .fastCoerceIn(-1f, 1f)
                with(density) {
                    3f.dp.toPx() * fraction.sign * EaseOut.transform(abs(fraction))
                }
            }
        }

        val isLtr by rememberUpdatedState(LocalLayoutDirection.current == LayoutDirection.Ltr)
        val animationScope = rememberCoroutineScope()
        var currentIndex by remember { mutableIntStateOf(selectedIndex.coerceIn(0, tabsCount - 1)) }

        var dragStartIndex by remember { mutableIntStateOf(currentIndex) }
        val dampedDragAnimation = remember(animationScope, tabsCount) {
            DampedDragAnimation(
                animationScope = animationScope,
                initialValue = selectedIndex.coerceIn(0, tabsCount - 1).toFloat(),
                valueRange = 0f..(tabsCount - 1).toFloat(),
                visibilityThreshold = 0.001f,
                initialScale = 1f,
                pressedScale = 44f / 38f,
                onDragStarted = { dragStartIndex = currentIndex },
                onDragStopped = { cancelled ->
                    val targetIndex = if (cancelled) dragStartIndex
                        else targetValue.fastRoundToInt().fastCoerceIn(0, tabsCount - 1)
                    if (!cancelled) currentIndex = targetIndex
                    updateValue(targetIndex.toFloat())
                    animationScope.launch {
                        offsetAnimation.animateTo(0f, spring(1f, 300f, 0.5f))
                    }
                },
                onDrag = { _, dragAmount ->
                    if (currentItemWidth > 0f) {
                        updateValue(
                            (targetValue + dragAmount.x / currentItemWidth * if (isLtr) 1f else -1f)
                                .fastCoerceIn(0f, (tabsCount - 1).toFloat())
                        )
                    }
                    animationScope.launch {
                        offsetAnimation.snapTo(offsetAnimation.value + dragAmount.x)
                    }
                }
            )
        }

        val latestOnSelect by rememberUpdatedState(onSelect)

        LaunchedEffect(selectedIndex) {
            val clamped = selectedIndex.coerceIn(0, tabsCount - 1)
            if (currentIndex != clamped) {
                currentIndex = clamped
            }
        }

        LaunchedEffect(dampedDragAnimation) {
            snapshotFlow { currentIndex }
                .drop(1)
                .collectLatest { index ->
                    if (dampedDragAnimation.targetValue != index.toFloat()) {
                        dampedDragAnimation.animateToValue(index.toFloat())
                    }
                    latestOnSelect(index)
                }
        }

        val interactiveHighlight = remember(animationScope, dampedDragAnimation) {
            InteractiveHighlight(
                animationScope = animationScope,
                position = { size, _ ->
                    Offset(
                        if (isLtr) (dampedDragAnimation.value + 0.5f) * currentItemWidth + panelOffset
                        else size.width - (dampedDragAnimation.value + 0.5f) * currentItemWidth + panelOffset,
                        size.height / 2f
                    )
                }
            )
        }

        val segmentsContent: @Composable RowScope.() -> Unit = {
            options.forEachIndexed { index, label ->
                val icon = icons?.getOrNull(index)
                Row(
                    modifier = Modifier
                        .semantics {
                            contentDescription = label
                            selected = index == currentIndex
                        }
                        .clip(Capsule())
                        .clickable(
                            interactionSource = null,
                            indication = null,
                            role = Role.Tab,
                            onClick = { currentIndex = index }
                        )
                        .fillMaxHeight()
                        .weight(1f)
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    if (icon != null) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = inactiveTextColor,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = inactiveTextColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Base liquid-glass pill track (aligned unscaled coordinates with segmentsBackdrop)
        Row(
            modifier = Modifier
                .graphicsLayer { translationX = panelOffset }
                .drawBackdrop(
                    backdrop = backdrop,
                    shape = { Capsule() },
                    effects = {
                        vibrancy()
                        blur(8f.dp.toPx())
                        lens(16f.dp.toPx(), 16f.dp.toPx())
                    },
                    highlight = { Highlight.Default.copy(alpha = if (isDark) 0.45f else 0.75f) },
                    shadow = { Shadow(radius = 12f.dp, alpha = if (isDark) 0.35f else 0.12f) },
                    onDrawSurface = { drawRect(containerColor) }
                )
                .then(interactiveHighlight.modifier)
                .height(46f.dp)
                .fillMaxWidth()
                .padding(4f.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = segmentsContent
        )

        // Hidden accent-tinted layer captured for active pill refractive magnification
        Row(
            modifier = Modifier
                .clearAndSetSemantics {}
                .alpha(0f)
                .layerBackdrop(segmentsBackdrop)
                .graphicsLayer { translationX = panelOffset }
                .drawBackdrop(
                    backdrop = backdrop,
                    shape = { Capsule() },
                    effects = {
                        vibrancy()
                        blur(8f.dp.toPx())
                        lens(16f.dp.toPx(), 16f.dp.toPx())
                    },
                    highlight = {
                        val progress = dampedDragAnimation.pressProgress
                        Highlight.Default.copy(alpha = progress)
                    },
                    onDrawSurface = { drawRect(containerColor) }
                )
                .then(interactiveHighlight.modifier)
                .height(38f.dp)
                .fillMaxWidth()
                .padding(horizontal = 4f.dp)
                .graphicsLayer(colorFilter = ColorFilter.tint(accentColor)),
            verticalAlignment = Alignment.CenterVertically,
            content = segmentsContent
        )

        // Draggable refractive liquid-glass water-drop indicator
        Box(
            modifier = Modifier
                .padding(horizontal = 4f.dp)
                .graphicsLayer {
                    translationX = if (isLtr) {
                        dampedDragAnimation.value * segmentWidth + panelOffset
                    } else {
                        size.width - (dampedDragAnimation.value + 1f) * segmentWidth + panelOffset
                    }
                }
                .then(interactiveHighlight.gestureModifier)
                .then(dampedDragAnimation.modifier)
                .drawBackdrop(
                    backdrop = rememberCombinedBackdrop(backdrop, segmentsBackdrop),
                    shape = { Capsule() },
                    effects = {
                        val progress = dampedDragAnimation.pressProgress
                        lens(
                            refractionHeight = 7f.dp.toPx() * progress,
                            refractionAmount = 9f.dp.toPx() * progress,
                            chromaticAberration = true
                        )
                    },
                    highlight = {
                        val progress = dampedDragAnimation.pressProgress
                        Highlight.Default.copy(alpha = progress)
                    },
                    shadow = {
                        val progress = dampedDragAnimation.pressProgress
                        Shadow(alpha = progress)
                    },
                    innerShadow = {
                        val progress = dampedDragAnimation.pressProgress
                        InnerShadow(radius = 6f.dp * progress, alpha = progress)
                    },
                    layerBlock = {
                        scaleX = dampedDragAnimation.scaleX
                        scaleY = dampedDragAnimation.scaleY
                        val velocity = dampedDragAnimation.velocity / 10f
                        scaleX /= 1f - (velocity * 0.75f).fastCoerceIn(-0.2f, 0.2f)
                        scaleY *= 1f - (velocity * 0.25f).fastCoerceIn(-0.2f, 0.2f)
                    },
                    onDrawSurface = {
                        val progress = dampedDragAnimation.pressProgress
                        drawRect(
                            color = accentColor.copy(alpha = if (isDark) 0.22f else 0.15f),
                            alpha = 1f - progress
                        )
                        drawRect(Color.Black.copy(alpha = 0.03f * progress))
                    }
                )
                .height(38f.dp)
                .fillMaxWidth(1f / tabsCount)
        )
    }
}

/**
 * Floating Liquid Glass capsule action button backed by Kyant0/AndroidLiquidGlass,
 * refracting underlying scrollable content in real time.
 */
@Composable
fun LiquidGlassFloatingButton(
    text: String,
    icon: ImageVector,
    backdrop: Backdrop,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tintColor: Color = MaterialTheme.colorScheme.primary,
    contentColor: Color = MaterialTheme.colorScheme.onPrimary
) {
    val isDark = LocalIsDarkTheme.current
    val scope = rememberCoroutineScope()
    val interactiveHighlight = remember(scope) { InteractiveHighlight(scope) }

    Row(
        modifier = modifier
            .height(54.dp)
            .drawBackdrop(
                backdrop = backdrop,
                shape = { Capsule() },
                effects = {
                    vibrancy()
                    blur(10f.dp.toPx())
                    lens(11f.dp.toPx(), 13f.dp.toPx(), chromaticAberration = true)
                },
                highlight = { Highlight.Default.copy(alpha = if (isDark) 0.65f else 0.9f) },
                shadow = { Shadow(radius = 18f.dp, alpha = if (isDark) 0.45f else 0.22f) },
                innerShadow = { InnerShadow(radius = 6f.dp, alpha = 0.25f) },
                onDrawSurface = {
                    drawRect(
                        color = tintColor.copy(alpha = if (enabled) 0.78f else 0.36f)
                    )
                }
            )
            .then(interactiveHighlight.modifier)
            .clip(Capsule())
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor.copy(alpha = if (enabled) 1f else 0.6f),
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = contentColor.copy(alpha = if (enabled) 1f else 0.6f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

internal data class LiquidGlassAction(
    val icon: ImageVector,
    val description: String,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    val destructive: Boolean = false
)

@Composable
internal fun LiquidGlassActionGroup(
    backdrop: Backdrop,
    action: LiquidGlassAction,
    modifier: Modifier = Modifier,
    leadingAction: LiquidGlassAction? = null,
    showLeading: Boolean = leadingAction != null
) {
    val isDark = LocalIsDarkTheme.current
    val surfaceColor = MaterialTheme.colorScheme.surfaceContainerLow
    Box(modifier) {
        Box(
            Modifier.matchParentSize()
                .padding(horizontal = 2.dp, vertical = 2.dp)
                .drawBackdrop(
                    backdrop = backdrop,
                    shape = { Capsule() },
                    effects = {
                        vibrancy()
                        blur(8.dp.toPx())
                        lens(7.dp.toPx(), 9.dp.toPx(), chromaticAberration = true)
                    },
                    highlight = { Highlight.Default.copy(alpha = if (isDark) 0.45f else 0.65f) },
                    shadow = { Shadow(radius = 8.dp, alpha = if (isDark) 0.28f else 0.08f) },
                    onDrawSurface = { drawRect(surfaceColor.copy(alpha = if (isDark) 0.65f else 0.58f)) }
                )
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (leadingAction != null) {
                val expandSpec = remember {
                    spring<androidx.compose.ui.unit.IntSize>(dampingRatio = 0.86f, stiffness = 480f)
                }
                AnimatedVisibility(
                    visible = showLeading,
                    enter = expandHorizontally(expandSpec, expandFrom = Alignment.End) + fadeIn(tween(140)),
                    exit = shrinkHorizontally(expandSpec, shrinkTowards = Alignment.End) + fadeOut(tween(110))
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GlassActionButton(leadingAction.copy(enabled = showLeading && leadingAction.enabled))
                        Box(
                            Modifier.size(width = 0.5.dp, height = 18.dp)
                                .background(MaterialTheme.colorScheme.outlineVariant)
                        )
                    }
                }
            }
            GlassActionButton(action)
        }
    }
}

@Composable
private fun GlassActionButton(action: LiquidGlassAction) {
    val tint = if (action.destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Box(
        Modifier.size(44.dp)
            .clickable(enabled = action.enabled, role = Role.Button, onClick = action.onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = action.icon,
            contentDescription = action.description,
            tint = tint.copy(alpha = if (action.enabled) 1f else 0.45f),
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
fun LiquidGlassCircleIconButton(
    icon: ImageVector,
    contentDescription: String,
    backdrop: Backdrop,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tintColor: Color = MaterialTheme.colorScheme.errorContainer,
    iconTint: Color = MaterialTheme.colorScheme.error,
    enabled: Boolean = true,
    size: Dp = 54.dp,
    label: String? = null
) {
    val isDark = LocalIsDarkTheme.current
    Row(
        modifier = modifier
            .height(size)
            .widthIn(min = size)
            .semantics { this.contentDescription = contentDescription }
            .drawBackdrop(
                backdrop = backdrop,
                shape = { Capsule() },
                effects = {
                    vibrancy()
                    blur(10f.dp.toPx())
                    lens(9f.dp.toPx(), 11f.dp.toPx(), chromaticAberration = true)
                },
                highlight = { Highlight.Default.copy(alpha = if (isDark) 0.55f else 0.85f) },
                shadow = { Shadow(radius = 16f.dp, alpha = if (isDark) 0.4f else 0.18f) },
                onDrawSurface = { drawRect(tintColor.copy(alpha = 0.72f)) }
            )
            .clip(Capsule())
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (label == null) 0.dp else 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint.copy(alpha = if (enabled) 1f else 0.45f),
            modifier = Modifier.size(22.dp)
        )
        if (label != null) {
            Spacer(Modifier.width(4.dp))
            Text(
                label,
                color = iconTint.copy(alpha = if (enabled) 1f else 0.45f),
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clearAndSetSemantics {}
            )
        }
    }
}

/**
 * Top floating Liquid Glass notification pill refracting live content behind the status-bar area.
 * Supports tap or swipe-up to dismiss without obstructing bottom navigation or thumb action bars.
 */
@Composable
fun LiquidGlassNotificationPill(
    message: String,
    isError: Boolean,
    backdrop: Backdrop,
    dismissDescription: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    val pillShape = RoundedCornerShape(24.dp)
    val surfaceTint = if (isError) {
        MaterialTheme.colorScheme.errorContainer.copy(alpha = if (isDark) 0.72f else 0.78f)
    } else if (isDark) {
        MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.68f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.74f)
    }
    val badgeBg = if (isError) {
        MaterialTheme.colorScheme.error.copy(alpha = 0.18f)
    } else {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (isDark) 0.85f else 0.92f)
    }
    val iconTint = if (isError) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.primary
    }
    val textColor = if (isError) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val latestOnDismiss by rememberUpdatedState(onDismiss)

    Row(
        modifier = modifier
            .widthIn(min = 180.dp, max = 360.dp)
            .semantics { contentDescription = "$message ($dismissDescription)" }
            .drawBackdrop(
                backdrop = backdrop,
                shape = { pillShape },
                effects = {
                    vibrancy()
                    blur(12f.dp.toPx())
                    lens(8f.dp.toPx(), 10f.dp.toPx(), chromaticAberration = true)
                },
                highlight = { Highlight.Default.copy(alpha = if (isDark) 0.55f else 0.85f) },
                shadow = { Shadow(radius = 18f.dp, alpha = if (isDark) 0.42f else 0.16f) },
                innerShadow = { InnerShadow(radius = 4f.dp, alpha = 0.16f) },
                onDrawSurface = { drawRect(surfaceTint) }
            )
            .clip(pillShape)
            .pointerInput(Unit) {
                var draggedY = 0f
                detectVerticalDragGestures(
                    onDragStart = { draggedY = 0f },
                    onVerticalDrag = { _, dragAmount ->
                        draggedY += dragAmount
                        if (draggedY < -28f) {
                            latestOnDismiss()
                        }
                    }
                )
            }
            .clickable(role = Role.Button, onClick = onDismiss)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(badgeBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isError) Icons.Rounded.ErrorOutline else Icons.Rounded.NotificationsNone,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(16.dp)
            )
        }
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = textColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}
