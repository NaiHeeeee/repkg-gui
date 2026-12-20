package com.naihe.repkggui.ui.library

import com.naihe.repkggui.ui.dock.LiquidGlassActionGroup
import com.naihe.repkggui.ui.dock.LiquidGlassAction
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationEndReason
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import coil3.compose.AsyncImage
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.naihe.repkggui.R
import com.naihe.repkggui.core.StorageAccess
import com.naihe.repkggui.core.WallpaperItem
import com.naihe.repkggui.ui.components.IosConfirmation
import com.naihe.repkggui.ui.components.SettingsGroupCard
import com.naihe.repkggui.ui.components.SettingsGroupDivider
import com.naihe.repkggui.ui.components.SettingsNavRow
import com.naihe.repkggui.ui.components.computeDetailScrimAlpha
import com.naihe.repkggui.ui.components.computePredictiveBackTransform
import com.naihe.repkggui.ui.components.easePredictiveBackProgress
import com.naihe.repkggui.ui.components.predictiveBackEdgeOutlineAlpha
import com.naihe.repkggui.ui.components.rememberDisplayCornerRadiusPx
import com.naihe.repkggui.ui.dock.LiquidGlassCircleIconButton
import com.naihe.repkggui.ui.dock.LiquidGlassFloatingButton
import com.naihe.repkggui.ui.theme.LocalIsDarkTheme
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal data class WallpaperDetailSession<T>(
    val id: Long,
    val origin: T,
    val isOpen: Boolean = true
)

internal fun <T> openOrReopenDetailSession(
    sessions: List<WallpaperDetailSession<T>>,
    itemId: String,
    origin: T,
    nextId: () -> Long,
    idOf: (T) -> String,
    maxClosingSessions: Int = 4
): List<WallpaperDetailSession<T>> {
    val existingClosing = sessions.lastOrNull { idOf(it.origin) == itemId }
    val othersClosing = sessions
        .filterNot { it.id == existingClosing?.id }
        .map { if (it.isOpen) it.copy(isOpen = false) else it }
        .takeLast(maxClosingSessions)
    val reopenedOrNew = if (existingClosing != null) {
        existingClosing.copy(origin = origin, isOpen = true)
    } else {
        WallpaperDetailSession(id = nextId(), origin = origin, isOpen = true)
    }
    return othersClosing + reopenedOrNew
}

internal fun <T> markDetailSessionClosing(
    sessions: List<WallpaperDetailSession<T>>,
    sessionId: Long
): List<WallpaperDetailSession<T>> =
    sessions.map { if (it.id == sessionId) it.copy(isOpen = false) else it }

internal fun <T> removeDetailSession(
    sessions: List<WallpaperDetailSession<T>>,
    sessionId: Long
): List<WallpaperDetailSession<T>> =
    sessions.filterNot { it.id == sessionId }

data class WallpaperLaunchOrigin(
    val item: WallpaperItem,
    val boundsInRoot: Rect,
    val currentBoundsInRoot: () -> Rect?
)

/**
 * Full-screen Hero Container Transform overlay for Wallpaper Detail.
 * Expands directly from the clicked 1:1 grid card's exact `(left, top, width, height)` bounds
 * and shrinks smoothly back into that card when tapping the top-left Back button or using
 * Android's system back gesture.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WallpaperDetailOverlay(
    origin: WallpaperLaunchOrigin,
    isOpen: Boolean,
    extractedDir: String?,
    isExtracting: Boolean,
    onCloseStarted: () -> Unit,
    onDismissFinished: () -> Unit,
    onPathCopied: () -> Unit,
    onOpenExtractedFolder: (String) -> Unit,
    onBrowse: (WallpaperItem) -> Unit,
    onExtract: (WallpaperItem) -> Unit,
    onDeleteManaged: (WallpaperItem) -> Unit,
    isImportBusy: Boolean = false,
    deleteSourceOnImport: Boolean = false,
    onImportToManaged: (WallpaperItem, Boolean) -> Unit = { _, _ -> },
    collection: com.naihe.repkggui.core.WallpaperCollection = com.naihe.repkggui.core.WallpaperCollection(),
    onToggleFavorite: () -> Unit = {},
    onSetGroup: (String) -> Unit = {},
    onDepthProgressChange: (Float) -> Unit = {}
) {
    val item = origin.item
    val context = LocalContext.current
    var descriptionExpanded by remember(item.description) { mutableStateOf(false) }
    var descriptionOverflows by remember(item.description) { mutableStateOf(false) }
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    val latestOrigin by rememberUpdatedState(origin)
    val latestIsOpen by rememberUpdatedState(isOpen)
    val latestOnCloseStarted by rememberUpdatedState(onCloseStarted)
    val latestOnDismissFinished by rememberUpdatedState(onDismissFinished)
    val latestOnDepthProgressChange by rememberUpdatedState(onDepthProgressChange)
    val isDarkTheme = LocalIsDarkTheme.current
    val outlineColor = MaterialTheme.colorScheme.outlineVariant

    val progress = remember { Animatable(0f, visibilityThreshold = 0.001f) }
    val backProgress = remember { Animatable(0f, visibilityThreshold = 0.001f) }
    val closeStartWeight = remember { Animatable(0f, visibilityThreshold = 0.001f) }
    var backSwipeEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }
    var backTouchDeltaY by remember { mutableFloatStateOf(0f) }
    var isPredictiveBackActive by remember { mutableStateOf(false) }
    var showDeleteConfirmation by remember(item.id) { mutableStateOf(false) }
    var showImportDeleteConfirmation by remember(item.id) { mutableStateOf(false) }
    var actionDispatched by remember(item.id) { mutableStateOf(false) }
    var closeStartRect by remember { mutableStateOf<Rect?>(null) }
    var closeStartCornerPx by remember { mutableFloatStateOf(0f) }
    var closeStartScrimScale by remember { mutableFloatStateOf(1f) }
    var pendingCloseVelocity by remember { mutableFloatStateOf(0f) }
    var lastKnownSlot by remember { mutableStateOf(origin.boundsInRoot) }
    var overlayPosition by remember { mutableStateOf(Offset.Zero) }
    var containerSizePx by remember { mutableStateOf(Size.Zero) }

    var dragDistance by remember { mutableFloatStateOf(0f) }
    var dragReboundJob by remember { mutableStateOf<Job?>(null) }
    val pullThreshold = with(density) { 104.dp.toPx() }
    val flingThreshold = with(density) { 1100.dp.toPx() }
    val flingMinimum = with(density) { 18.dp.toPx() }
    val cardCornerPx = with(density) { 20.dp.toPx() }
    val pulledMaxCornerPx = with(density) { 28.dp.toPx() }
    val displayCornerPx = rememberDisplayCornerRadiusPx(fallbackDp = 28.dp)
    val backMaxCornerPx = maxOf(displayCornerPx, pulledMaxCornerPx)
    val outlineStrokePx = with(density) { 1.dp.toPx() }
    val backEdgeMarginPx = with(density) { 8.dp.toPx() }
    val backMaxVerticalShiftPx = with(density) { 28.dp.toPx() }
    val shadowMinPx = with(density) { 4.dp.toPx() }
    val shadowMaxPx = with(density) { 18.dp.toPx() }
    val metadataShiftPx = with(density) { 18.dp.toPx() }
    val topChromeShiftPx = with(density) { 8.dp.toPx() }
    val bottomChromeShiftPx = with(density) { 18.dp.toPx() }

    LaunchedEffect(progress, backProgress) {
        snapshotFlow {
            val p = progress.value.coerceIn(0f, 1f)
            val backLift = easePredictiveBackProgress(backProgress.value) * 0.55f
            val dragLift = (dragDistance / (pullThreshold * 2f)).coerceIn(0f, 1f) * 0.55f
            (p * (1f - backLift) * (1f - dragLift)).coerceIn(0f, 1f)
        }.collect { depth ->
            latestOnDepthProgressChange(depth)
        }
    }
    DisposableEffect(Unit) {
        onDispose { latestOnDepthProgressChange(0f) }
    }

    fun pulledGeometry(rootW: Float, rootH: Float, drag: Float): Pair<Rect, Float> {
        val pullFraction = (drag / (pullThreshold * 2f)).coerceIn(0f, 1f)
        val pullScale = 1f - 0.14f * pullFraction
        val w = rootW * pullScale
        val h = rootH * pullScale
        val left = (rootW - w) * 0.5f
        val top = drag * 0.52f + (rootH - h) * 0.12f
        val corner = if (pullFraction > 0.001f) {
            lerp(displayCornerPx, backMaxCornerPx, pullFraction)
        } else {
            0f
        }
        return Rect(left, top, left + w, top + h) to corner
    }

    fun predictiveBackGeometry(rootW: Float, rootH: Float): Pair<Rect, Float> {
        val transform = computePredictiveBackTransform(
            widthPx = rootW,
            heightPx = rootH,
            rawProgress = backProgress.value,
            swipeEdge = backSwipeEdge,
            touchDeltaYPx = backTouchDeltaY,
            minScale = 0.78f,
            maxCornerPx = backMaxCornerPx,
            edgeMarginPx = backEdgeMarginPx,
            maxVerticalShiftPx = backMaxVerticalShiftPx,
            startCornerPx = displayCornerPx
        )
        return transform.rect to transform.cornerRadiusPx
    }

    fun triggerClose() {
        if (!latestIsOpen) return
        dragReboundJob?.cancel()
        closeStartScrimScale = 1f
        pendingCloseVelocity = 0f
        latestOnCloseStarted()
    }

    val dismissOnPull = remember(scrollState, pullThreshold, flingThreshold, flingMinimum) {
        object : NestedScrollConnection {
            private var canPull: Boolean? = null

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || !latestIsOpen || progress.value < 0.15f || isPredictiveBackActive) {
                    return Offset.Zero
                }
                if (canPull == null && available.y != 0f) {
                    canPull = (scrollState.value == 0 && available.y > 0f) || dragDistance > 0.5f
                }
                if (canPull != true || (scrollState.value != 0 && dragDistance <= 0.5f)) return Offset.Zero
                if (dragReboundJob?.isActive == true) {
                    dragReboundJob?.cancel()
                }
                val previous = dragDistance
                dragDistance = (dragDistance + available.y).coerceAtLeast(0f)
                return Offset(0f, dragDistance - previous)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                canPull = null
                if (dragDistance <= 0.5f) return Velocity.Zero
                if (dragDistance >= pullThreshold || (dragDistance >= flingMinimum && available.y >= flingThreshold)) {
                    val pullFraction = (dragDistance / (pullThreshold * 2f)).coerceIn(0f, 1f)
                    closeStartScrimScale = (1f - pullFraction).coerceIn(0f, 1f)
                    if (containerSizePx.width > 1f && containerSizePx.height > 1f) {
                        val (pulledRect, pulledCorner) = pulledGeometry(containerSizePx.width, containerSizePx.height, dragDistance)
                        closeStartRect = pulledRect
                        closeStartCornerPx = pulledCorner
                        closeStartWeight.snapTo(1f)
                    }
                    dragDistance = 0f
                    pendingCloseVelocity = if (available.y > 0f && containerSizePx.height > 1f) {
                        -((available.y / containerSizePx.height).coerceIn(0f, 4.2f))
                    } else {
                        0f
                    }
                    latestOnCloseStarted()
                } else {
                    dragReboundJob?.cancel()
                    val startDrag = dragDistance
                    dragReboundJob = scope.launch {
                        Animatable(startDrag).animateTo(
                            targetValue = 0f,
                            animationSpec = spring(dampingRatio = 0.84f, stiffness = 420f)
                        ) {
                            dragDistance = value.coerceAtLeast(0f)
                        }
                    }
                }
                return Velocity(0f, available.y)
            }
        }
    }

    LaunchedEffect(isOpen) {
        if (isOpen) {
            actionDispatched = false
            pendingCloseVelocity = 0f
            closeStartScrimScale = 1f
            dragReboundJob?.cancel()
            if (closeStartWeight.value > 0.001f) {
                launch {
                    closeStartWeight.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(dampingRatio = 0.88f, stiffness = 420f)
                    )
                    if (latestIsOpen) closeStartRect = null
                }
            } else {
                closeStartRect = null
            }
            if (dragDistance > 0.5f) {
                val startDrag = dragDistance
                dragReboundJob = launch {
                    Animatable(startDrag).animateTo(
                        targetValue = 0f,
                        animationSpec = spring(dampingRatio = 0.86f, stiffness = 420f)
                    ) {
                        dragDistance = value.coerceAtLeast(0f)
                    }
                }
            }
            if (backProgress.value > 0.001f && !isPredictiveBackActive) {
                launch {
                    backProgress.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(dampingRatio = 0.86f, stiffness = 420f)
                    )
                    backTouchDeltaY = 0f
                }
            }
            progress.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.88f,
                    stiffness = 380f,
                    visibilityThreshold = 0.001f
                )
            )
        } else {
            isPredictiveBackActive = false
            showDeleteConfirmation = false
            showImportDeleteConfirmation = false
            dragReboundJob?.cancel()
            val initialVelocity = if (pendingCloseVelocity != 0f) {
                pendingCloseVelocity.also { pendingCloseVelocity = 0f }
            } else {
                progress.velocity.coerceAtMost(0f)
            }
            if (scrollState.value > 0) {
                launch {
                    scrollState.animateScrollTo(
                        value = 0,
                        animationSpec = spring(dampingRatio = 1f, stiffness = 560f)
                    )
                }
            }
            val result = progress.animateTo(
                targetValue = 0f,
                initialVelocity = initialVelocity,
                animationSpec = spring(
                    dampingRatio = 0.94f,
                    stiffness = 460f,
                    visibilityThreshold = 0.001f
                )
            )
            if (result.endReason == AnimationEndReason.Finished && !latestIsOpen) {
                latestOnDismissFinished()
            }
        }
    }

    PredictiveBackHandler(enabled = isOpen) { backEvents ->
        var initialTouchY: Float? = null
        var interruptedOpen = false
        try {
            backEvents.collect { event ->
                if (!isPredictiveBackActive) {
                    isPredictiveBackActive = true
                    dragReboundJob?.cancel()
                    dragDistance = 0f
                    if (progress.isRunning && progress.value < 0.99f) {
                        progress.stop()
                        interruptedOpen = true
                    }
                }
                if (initialTouchY == null) initialTouchY = event.touchY
                backSwipeEdge = event.swipeEdge
                backTouchDeltaY = event.touchY - initialTouchY
                backProgress.snapTo(event.progress.coerceIn(0f, 1f))
            }
            isPredictiveBackActive = false
            val committedBack = backProgress.value.coerceIn(0f, 1f)
            closeStartScrimScale = (1f - easePredictiveBackProgress(committedBack) * 0.68f).coerceIn(0f, 1f)
            if (committedBack > 0.001f && containerSizePx.width > 1f && containerSizePx.height > 1f) {
                val (backRect, backCorner) = predictiveBackGeometry(containerSizePx.width, containerSizePx.height)
                closeStartRect = backRect
                closeStartCornerPx = backCorner
                closeStartWeight.snapTo(1f)
                backProgress.snapTo(0f)
            }
            pendingCloseVelocity = 0f
            latestOnCloseStarted()
        } catch (_: CancellationException) {
            isPredictiveBackActive = false
            if (latestIsOpen) {
                scope.launch {
                    launch {
                        backProgress.animateTo(
                            targetValue = 0f,
                            animationSpec = spring(dampingRatio = 0.84f, stiffness = 420f)
                        )
                        backTouchDeltaY = 0f
                    }
                    if (interruptedOpen || progress.value < 0.999f) {
                        launch {
                            progress.animateTo(
                                targetValue = 1f,
                                animationSpec = spring(
                                    dampingRatio = 0.88f,
                                    stiffness = 380f,
                                    visibilityThreshold = 0.001f
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    val isInteractive by remember {
        derivedStateOf { latestIsOpen && progress.value > 0.55f && backProgress.value < 0.01f }
    }

    val pageBg = MaterialTheme.colorScheme.background
    val latestPageBg by rememberUpdatedState(pageBg)
    val detailBackdrop = rememberLayerBackdrop {
        drawRect(latestPageBg)
        drawContent()
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().onGloballyPositioned {
        overlayPosition = it.localToRoot(Offset.Zero)
        containerSizePx = Size(it.size.width.toFloat(), it.size.height.toFloat())
    }) {
        val rootWidthDp = maxWidth
        val rootWidthPx = with(density) { maxWidth.toPx() }
        val rootHeightPx = with(density) { maxHeight.toPx() }

        // Dimmed backdrop scrim — consumes taps only while open so closing lets users immediately interact with the library
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val pull = (dragDistance / (pullThreshold * 2f)).coerceIn(0f, 1f)
                    alpha = computeDetailScrimAlpha(
                        openProgress = progress.value,
                        dragFraction = pull,
                        backProgress = backProgress.value,
                        capturedCloseScrimScale = closeStartScrimScale,
                        isOpen = latestIsOpen
                    )
                }
                .background(Color.Black)
                .then(
                    if (isOpen) {
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { /* consume background taps while detail is open */ }
                        )
                    } else Modifier
                )
        )

        // Full-screen Hero container transformed purely in GPU graphicsLayer; completely touch-transparent while closing
        // so users can immediately scroll the library, open another wallpaper concurrently, or tap the card slot to catch & reopen.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val animP = progress.value.coerceIn(0f, 1f)
                    val liveSlot = if (!latestIsOpen) latestOrigin.currentBoundsInRoot() else latestOrigin.boundsInRoot
                    if (liveSlot != null && liveSlot.width > 1f && liveSlot.height > 1f) {
                        lastKnownSlot = liveSlot
                    }
                    val slotOffscreenWhileClosing = !latestIsOpen && liveSlot == null
                    val src = lastKnownSlot
                        .takeIf { it.width > 1f && it.height > 1f }
                        ?.translate(-overlayPosition)
                        ?: Rect(
                            left = rootWidthPx * 0.25f,
                            top = rootHeightPx * 0.35f,
                            right = rootWidthPx * 0.75f,
                            bottom = rootHeightPx * 0.35f + rootWidthPx * 0.5f
                        )

                    val fullRect = Rect(0f, 0f, rootWidthPx, rootHeightPx)
                    val capturedRect = closeStartRect
                    val capturedWeight = closeStartWeight.value.coerceIn(0f, 1f)
                    val (targetRect, targetCornerPx) = when {
                        backProgress.value > 0.001f -> predictiveBackGeometry(rootWidthPx, rootHeightPx)
                        dragDistance > 0.5f -> pulledGeometry(rootWidthPx, rootHeightPx, dragDistance)
                        capturedRect != null && capturedWeight > 0.001f -> {
                            lerpRect(fullRect, capturedRect, capturedWeight) to (closeStartCornerPx * capturedWeight)
                        }
                        else -> fullRect to 0f
                    }

                    val currentLeft = lerp(src.left, targetRect.left, animP)
                    val currentTop = lerp(src.top, targetRect.top, animP)
                    val currentWidth = lerp(src.width, targetRect.width, animP)
                    val currentHeight = lerp(src.height, targetRect.height, animP)
                    val currentCorner = lerp(cardCornerPx, targetCornerPx, animP)
                    val scale = (currentWidth / rootWidthPx).coerceAtLeast(0.01f)
                    val clipHeight = (currentHeight / scale).coerceIn(1f, rootHeightPx)
                    val unscaledCorner = (currentCorner / scale).coerceAtLeast(0f)

                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = scale
                    scaleY = scale
                    translationX = currentLeft
                    translationY = currentTop
                    alpha = if (slotOffscreenWhileClosing) animP else 1f
                    clip = true
                    shape = RoundedClipShape(clipHeight, unscaledCorner)
                    shadowElevation = lerp(shadowMinPx, shadowMaxPx, animP)
                }
                .background(pageBg)
                .drawWithContent {
                    drawContent()
                    val backEased = easePredictiveBackProgress(backProgress.value)
                    val pullFraction = (dragDistance / (pullThreshold * 2f)).coerceIn(0f, 1f)
                    val closingActivity = if (!latestIsOpen) progress.value.coerceIn(0f, 1f) else 0f
                    val edgeAlpha = predictiveBackEdgeOutlineAlpha(
                        activityFraction = maxOf(backEased, pullFraction, closingActivity),
                        isDarkTheme = isDarkTheme
                    )
                    if (edgeAlpha > 0.001f) {
                        val animP = progress.value.coerceIn(0f, 1f)
                        val src = lastKnownSlot
                            .takeIf { it.width > 1f && it.height > 1f }
                            ?.translate(-overlayPosition)
                            ?: Rect(
                                left = rootWidthPx * 0.25f,
                                top = rootHeightPx * 0.35f,
                                right = rootWidthPx * 0.75f,
                                bottom = rootHeightPx * 0.35f + rootWidthPx * 0.5f
                            )
                        val fullRect = Rect(0f, 0f, rootWidthPx, rootHeightPx)
                        val capturedRect = closeStartRect
                        val capturedWeight = closeStartWeight.value.coerceIn(0f, 1f)
                        val (targetRect, targetCornerPx) = when {
                            backProgress.value > 0.001f -> predictiveBackGeometry(rootWidthPx, rootHeightPx)
                            dragDistance > 0.5f -> pulledGeometry(rootWidthPx, rootHeightPx, dragDistance)
                            capturedRect != null && capturedWeight > 0.001f -> {
                                lerpRect(fullRect, capturedRect, capturedWeight) to (closeStartCornerPx * capturedWeight)
                            }
                            else -> fullRect to 0f
                        }
                        val currentWidth = lerp(src.width, targetRect.width, animP)
                        val currentHeight = lerp(src.height, targetRect.height, animP)
                        val currentCorner = lerp(cardCornerPx, targetCornerPx, animP)
                        val scale = (currentWidth / rootWidthPx).coerceAtLeast(0.01f)
                        val clipHeight = (currentHeight / scale).coerceIn(1f, rootHeightPx)
                        val unscaledCorner = (currentCorner / scale).coerceAtLeast(0f)
                        drawRoundRect(
                            color = outlineColor.copy(alpha = edgeAlpha),
                            topLeft = Offset.Zero,
                            size = Size(size.width, clipHeight),
                            cornerRadius = CornerRadius(unscaledCorner, unscaledCorner),
                            style = Stroke(width = outlineStrokePx / scale)
                        )
                    }
                }
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Scrollable detail content recorded once at stable full-screen dimensions for Liquid Glass refraction.
                // Pointer scroll modifiers are detached while closing so touches pass straight through to the library grid.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .layerBackdrop(detailBackdrop)
                        .background(pageBg)
                        .then(
                            if (isOpen) {
                                Modifier
                                    .nestedScroll(dismissOnPull)
                                    .verticalScroll(scrollState, enabled = isInteractive)
                            } else {
                                Modifier.graphicsLayer {
                                    translationY = -scrollState.value.toFloat()
                                }
                            }
                        )
                ) {
                    // Metadata body revealed cleanly below the 1:1 cover as the container expands
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = rootWidthDp)
                            .graphicsLayer {
                                val p = progress.value.coerceIn(0f, 1f)
                                val reveal = ((p - 0.30f) / 0.58f).coerceIn(0f, 1f)
                                alpha = reveal
                                translationY = (1f - reveal) * metadataShiftPx
                            }
                            .navigationBarsPadding()
                            .padding(horizontal = 20.dp)
                            .padding(top = 18.dp, bottom = 104.dp)
                    ) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold
                        )

                        if (!item.description.isNullOrBlank()) {
                            Spacer(Modifier.height(8.dp))
                            val canToggle = descriptionOverflows || descriptionExpanded
                            Column(
                                Modifier.animateContentSize(
                                    animationSpec = spring(dampingRatio = 0.92f, stiffness = 420f)
                                )
                            ) {
                                Text(
                                    text = item.description,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = if (descriptionExpanded) Int.MAX_VALUE else 3,
                                    overflow = TextOverflow.Ellipsis,
                                    onTextLayout = {
                                        if (!descriptionExpanded) descriptionOverflows = it.hasVisualOverflow
                                    },
                                    modifier = if (isOpen && canToggle) {
                                        Modifier.clickable {
                                            descriptionExpanded = !descriptionExpanded
                                        }
                                    } else Modifier
                                )
                                if (canToggle) {
                                    Text(
                                        stringResource(
                                            if (descriptionExpanded) R.string.wallpaper_description_collapse
                                            else R.string.wallpaper_description_expand
                                        ),
                                        color = MaterialTheme.colorScheme.primary,
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier
                                            .then(
                                                if (isOpen) {
                                                    Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button) {
                                                        descriptionExpanded = !descriptionExpanded
                                                    }
                                                } else Modifier
                                            )
                                            .padding(vertical = 10.dp)
                                    )
                                }
                            }
                        }

                        if (item.tags.isNotEmpty()) {
                            Spacer(Modifier.height(12.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                item.tags.take(12).forEach { tag ->
                                    Text(
                                        tag,
                                        Modifier.background(MaterialTheme.colorScheme.secondaryContainer, CircleShape)
                                            .padding(horizontal = 10.dp, vertical = 5.dp),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(16.dp))

                        SettingsGroupCard {
                            var groupName by remember(item.id, collection.group) { mutableStateOf(collection.group) }
                            var editGroup by remember(item.id) { mutableStateOf(false) }
                            androidx.compose.material3.TextButton(onClick = onToggleFavorite, enabled = isOpen, modifier = Modifier.fillMaxWidth()) {
                                Text((if (collection.favorite) "★ " else "☆ ") + stringResource(if (collection.favorite) R.string.collection_unfavorite else R.string.collection_favorite))
                            }
                            androidx.compose.material3.TextButton(onClick = { groupName = collection.group; editGroup = true }, enabled = isOpen, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.collection_group) + if (collection.group.isBlank()) "" else " · ${collection.group}")
                            }
                            if (editGroup) androidx.compose.material3.AlertDialog(
                                onDismissRequest = { editGroup = false },
                                title = { Text(stringResource(R.string.collection_group)) },
                                text = { androidx.compose.material3.OutlinedTextField(value = groupName, onValueChange = { groupName = it.take(80) }, singleLine = true) },
                                confirmButton = { androidx.compose.material3.TextButton(onClick = { onSetGroup(groupName); editGroup = false }) { Text(stringResource(R.string.collection_save)) } },
                                dismissButton = { androidx.compose.material3.TextButton(onClick = { editGroup = false }) { Text(stringResource(R.string.action_cancel)) } }
                            )
                            SettingsGroupDivider(hasIcon = false)
                            DetailSpecRow(
                                label = stringResource(R.string.detail_extracted_status),
                                value = stringResource(
                                    if (extractedDir != null) R.string.detail_extracted_yes
                                    else R.string.detail_extracted_no
                                ),
                                valueColor = if (extractedDir != null) {
                                    MaterialTheme.colorScheme.tertiary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                            if (extractedDir != null) {
                                SettingsGroupDivider(hasIcon = false)
                                Column(
                                    Modifier.fillMaxWidth().then(
                                        if (isOpen) {
                                            Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button) {
                                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                clipboard.setPrimaryClip(ClipData.newPlainText(item.title, extractedDir))
                                                onPathCopied()
                                            }
                                        } else Modifier
                                    ).padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        stringResource(R.string.detail_extracted_path),
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Text(
                                        extractedDir,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                SettingsGroupDivider(hasIcon = false)
                                SettingsNavRow(
                                    icon = Icons.Rounded.FolderOpen,
                                    title = stringResource(R.string.detail_open_extracted_folder),
                                    enabled = isOpen,
                                    onClick = { onOpenExtractedFolder(extractedDir) }
                                )
                            }
                            SettingsGroupDivider(hasIcon = false)
                            DetailSpecRow(
                                label = stringResource(R.string.detail_storage_source),
                                value = stringResource(
                                    when {
                                        item.isManaged -> R.string.detail_source_managed
                                        item.requiresRoot -> R.string.detail_source_root
                                        else -> R.string.detail_source_local
                                    }
                                ),
                                valueColor = if (item.isManaged) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                            SettingsGroupDivider(hasIcon = false)
                            DetailSpecRow(stringResource(R.string.detail_size), StorageAccess.formatFileSize(item.fileSize))
                            if (item.isTex) {
                                if (item.texWidth != null && item.texHeight != null) {
                                    SettingsGroupDivider(hasIcon = false)
                                    DetailSpecRow(
                                        stringResource(R.string.detail_resolution),
                                        "${item.texWidth} × ${item.texHeight}"
                                    )
                                }
                                if (!item.texFormat.isNullOrBlank()) {
                                    SettingsGroupDivider(hasIcon = false)
                                    DetailSpecRow(
                                        stringResource(R.string.detail_tex_format),
                                        item.texFormat
                                    )
                                }
                            } else {
                                SettingsGroupDivider(hasIcon = false)
                                DetailSpecRow(
                                    stringResource(R.string.detail_entries),
                                    stringResource(R.string.detail_entries_fmt, item.entryCount, item.texCount)
                                )
                                androidx.compose.material3.TextButton(onClick = { onBrowse(item) }, enabled = isOpen) {
                                    Text(stringResource(R.string.resources_browse))
                                }
                            }
                            SettingsGroupDivider(hasIcon = false)
                            DetailSpecRow(stringResource(R.string.detail_type), item.type ?: stringResource(R.string.detail_unknown))
                            SettingsGroupDivider(hasIcon = false)
                            DetailSpecRow(stringResource(R.string.detail_rating), item.contentRating)
                            SettingsGroupDivider(hasIcon = false)
                            Column(
                                Modifier.fillMaxWidth().then(
                                    if (isOpen) {
                                        Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button) {
                                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            clipboard.setPrimaryClip(ClipData.newPlainText(item.title, item.filePath))
                                            onPathCopied()
                                        }
                                    } else Modifier
                                ).padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(stringResource(R.string.detail_path), style = MaterialTheme.typography.titleMedium)
                                Text(
                                    item.filePath,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }

                    // 1:1 Hero Cover Image — grows seamlessly from clicked card size to full screen width
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        contentAlignment = Alignment.Center
                    ) {
                        if (item.previewPath != null) {
                            AsyncImage(
                                model = File(item.previewPath),
                                contentDescription = item.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Image,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                                modifier = Modifier.size(48.dp)
                            )
                        }

                        // Subtle top status-bar scrim so status bar & Back button remain legible over bright artwork
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .height(108.dp)
                                .graphicsLayer {
                                    alpha = ((progress.value - 0.45f) / 0.45f).coerceIn(0f, 1f)
                                }
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            Color.Black.copy(alpha = 0.34f),
                                            Color.Transparent
                                        )
                                    )
                                )
                        )
                    }
                }

                if (isOpen) {
                    // Top-left Liquid Glass Back button — detached while closing so top-left library area receives touches immediately
                    LiquidGlassActionGroup(
                        backdrop = detailBackdrop,
                        action = LiquidGlassAction(
                            icon = Icons.AutoMirrored.Rounded.ArrowBack,
                            description = stringResource(R.string.action_back),
                            enabled = true,
                            onClick = { triggerClose() }
                        ),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .statusBarsPadding()
                            .padding(start = 16.dp, top = 5.dp)
                            .graphicsLayer {
                                val c = ((progress.value - 0.55f) / 0.40f).coerceIn(0f, 1f)
                                alpha = c
                                translationY = (1f - c) * (-topChromeShiftPx)
                            }
                    )

                    // Soft bottom fade + Floating Liquid Glass "Extract Wallpaper" capsule button
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(92.dp)
                            .graphicsLayer {
                                alpha = ((progress.value - 0.62f) / 0.38f).coerceIn(0f, 1f)
                            }
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        pageBg.copy(alpha = 0.78f)
                                    )
                                )
                            )
                    )

                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 16.dp)
                            .graphicsLayer {
                                val c = ((progress.value - 0.62f) / 0.38f).coerceIn(0f, 1f)
                                alpha = c
                                translationY = (1f - c) * bottomChromeShiftPx
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)
                    ) {
                        if (item.isManaged) {
                            LiquidGlassCircleIconButton(
                                icon = Icons.Rounded.DeleteOutline,
                                contentDescription = stringResource(R.string.detail_delete_managed),
                                backdrop = detailBackdrop,
                                enabled = isInteractive && !isImportBusy,
                                onClick = { showDeleteConfirmation = true }
                            )
                        } else {
                            LiquidGlassCircleIconButton(
                                icon = Icons.Rounded.Inventory2,
                                contentDescription = stringResource(R.string.detail_import_to_managed),
                                backdrop = detailBackdrop,
                                tintColor = MaterialTheme.colorScheme.secondaryContainer,
                                iconTint = MaterialTheme.colorScheme.secondary,
                                enabled = isInteractive && !isImportBusy,
                                onClick = {
                                    if (actionDispatched) return@LiquidGlassCircleIconButton
                                    if (deleteSourceOnImport) {
                                        showImportDeleteConfirmation = true
                                    } else if (isOpen) {
                                        actionDispatched = true
                                        triggerClose()
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        onImportToManaged(item, false)
                                    }
                                }
                            )
                        }
                        if (extractedDir != null) {
                            LiquidGlassCircleIconButton(
                                icon = Icons.Rounded.FolderOpen,
                                contentDescription = stringResource(R.string.detail_open_extracted_folder),
                                backdrop = detailBackdrop,
                                tintColor = MaterialTheme.colorScheme.tertiaryContainer,
                                iconTint = MaterialTheme.colorScheme.tertiary,
                                enabled = isInteractive,
                                onClick = { onOpenExtractedFolder(extractedDir) }
                            )
                        }
                        LiquidGlassFloatingButton(
                            text = stringResource(
                                if (extractedDir != null) R.string.library_extract_reextract_action
                                else R.string.detail_extract_now
                            ),
                            icon = Icons.Rounded.Download,
                            backdrop = detailBackdrop,
                            enabled = !isExtracting && isInteractive,
                            onClick = {
                                if (isOpen) {
                                    triggerClose()
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onExtract(item)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }

    if (showDeleteConfirmation) {
        IosConfirmation(
            title = stringResource(R.string.detail_delete_confirm_title),
            message = stringResource(R.string.detail_delete_confirm_message, item.title.ifBlank { item.fileName }),
            confirm = stringResource(R.string.action_delete),
            cancel = stringResource(R.string.action_cancel),
            onConfirm = {
                if (!showDeleteConfirmation || actionDispatched) return@IosConfirmation
                showDeleteConfirmation = false
                if (isOpen && !isImportBusy) {
                    actionDispatched = true
                    triggerClose()
                    onDeleteManaged(item)
                }
            },
            onDismiss = { showDeleteConfirmation = false },
            destructive = true
        )
    }

    if (showImportDeleteConfirmation) {
        IosConfirmation(
            title = stringResource(R.string.import_delete_confirm_title),
            message = stringResource(
                R.string.import_delete_single_confirm_message,
                item.title.ifBlank { item.fileName }
            ),
            confirm = stringResource(R.string.import_delete_confirm_action),
            cancel = stringResource(R.string.action_cancel),
            onConfirm = {
                if (!showImportDeleteConfirmation || actionDispatched) return@IosConfirmation
                showImportDeleteConfirmation = false
                if (isOpen && !isImportBusy) {
                    actionDispatched = true
                    triggerClose()
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onImportToManaged(item, true)
                }
            },
            onDismiss = { showImportDeleteConfirmation = false },
            destructive = true
        )
    }
}

private fun lerpRect(start: Rect, stop: Rect, fraction: Float): Rect = Rect(
    left = lerp(start.left, stop.left, fraction),
    top = lerp(start.top, stop.top, fraction),
    right = lerp(start.right, stop.right, fraction),
    bottom = lerp(start.bottom, stop.bottom, fraction)
)

private class RoundedClipShape(
    private val clipHeightPx: Float,
    private val cornerRadiusPx: Float
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val height = clipHeightPx.coerceIn(1f, size.height)
        val radius = cornerRadiusPx.coerceAtLeast(0f)
        return Outline.Rounded(
            RoundRect(
                left = 0f,
                top = 0f,
                right = size.width,
                bottom = height,
                cornerRadius = CornerRadius(radius, radius)
            )
        )
    }
}

@Composable
private fun DetailSpecRow(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurfaceVariant
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, Modifier.padding(end = 12.dp), style = MaterialTheme.typography.bodyMedium)
        Text(
            value,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = valueColor,
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
