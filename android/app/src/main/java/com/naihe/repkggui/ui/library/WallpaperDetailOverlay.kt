package com.naihe.repkggui.ui.library

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.animation.animateContentSize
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
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import coil3.compose.AsyncImage
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.naihe.repkggui.R
import com.naihe.repkggui.core.StorageAccess
import com.naihe.repkggui.core.WallpaperItem
import com.naihe.repkggui.ui.dock.LiquidGlassCircleIconButton
import com.naihe.repkggui.ui.dock.LiquidGlassFloatingButton
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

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
    isExtracting: Boolean,
    onDismissFinished: () -> Unit,
    onExtract: (WallpaperItem) -> Unit,
    onDeleteManaged: (WallpaperItem) -> Unit
) {
    val item = origin.item
    var descriptionExpanded by remember(item.id) { mutableStateOf(false) }
    var descriptionOverflows by remember(item.id) { mutableStateOf(false) }
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    val progress = remember(origin.item.id) { Animatable(0f) }
    var isClosing by remember(origin.item.id) { mutableStateOf(false) }
    var closeBounds by remember(origin.item.id) { mutableStateOf<Rect?>(null) }
    var overlayPosition by remember { mutableStateOf(Offset.Zero) }

    fun triggerClose(afterClose: (() -> Unit)? = null) {
        if (isClosing) return
        closeBounds = origin.currentBoundsInRoot()
        isClosing = true
        scope.launch {
            if (scrollState.value > 0) {
                scrollState.scrollTo(0)
            }
            progress.animateTo(
                targetValue = 0f,
                animationSpec = spring(dampingRatio = 0.92f, stiffness = 480f)
            )
            afterClose?.invoke()
            onDismissFinished()
        }
    }

    LaunchedEffect(origin.item.id) {
        progress.animateTo(
            targetValue = 1f,
            animationSpec = spring(dampingRatio = 0.86f, stiffness = 360f)
        )
    }

    BackHandler {
        triggerClose()
    }

    val animationProgress = progress.value.coerceIn(0f, 1f)
    val fadeOut = isClosing && closeBounds == null
    val p = if (fadeOut) 1f else animationProgress
    val contentAlpha = ((p - 0.58f) / 0.42f).coerceIn(0f, 1f)
    val chromeAlpha = ((p - 0.50f) / 0.50f).coerceIn(0f, 1f)

    val pageBg = MaterialTheme.colorScheme.background
    val latestPageBg by rememberUpdatedState(pageBg)
    val detailBackdrop = rememberLayerBackdrop {
        drawRect(latestPageBg)
        drawContent()
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().onGloballyPositioned {
        overlayPosition = it.localToRoot(Offset.Zero)
    }) {
        val rootWidthDp = maxWidth
        val rootWidthPx = with(density) { maxWidth.toPx() }
        val rootHeightPx = with(density) { maxHeight.toPx() }

        val src = (closeBounds ?: origin.boundsInRoot)
            .takeIf { it.width > 1f && it.height > 1f }
            ?.translate(-overlayPosition)
            ?: Rect(
                left = rootWidthPx * 0.25f,
                top = rootHeightPx * 0.35f,
                right = rootWidthPx * 0.75f,
                bottom = rootHeightPx * 0.35f + rootWidthPx * 0.5f
            )

        val currentLeft = lerp(src.left, 0f, p)
        val currentTop = lerp(src.top, 0f, p)
        val currentWidthPx = lerp(src.width, rootWidthPx, p)
        val currentHeightPx = lerp(src.height, rootHeightPx, p)
        val currentWidthDp = with(density) { currentWidthPx.toDp() }
        val currentHeightDp = with(density) { currentHeightPx.toDp() }
        val cornerRadius = lerp(20f, 0f, p).dp

        // Dimmed backdrop scrim behind the expanding card
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.38f * animationProgress))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { /* consume background taps while detail is open */ }
                )
        )

        // Hero container interpolating directly from clicked card bounds -> full screen
        Surface(
            modifier = Modifier
                .align(AbsoluteAlignment.TopLeft)
                .absoluteOffset { IntOffset(currentLeft.roundToInt(), currentTop.roundToInt()) }
                .alpha(if (fadeOut) animationProgress else 1f)
                .width(currentWidthDp)
                .height(currentHeightDp),
            shape = RoundedCornerShape(cornerRadius),
            color = pageBg,
            shadowElevation = lerp(4f, 18f, p).dp
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Scrollable detail content recorded into detailBackdrop for top-left Back & bottom Extract glass refraction.
                // Metadata stays locked to full screen width and final screen position (zero reflow / zero slide during transform).
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .layerBackdrop(detailBackdrop)
                        .background(pageBg)
                        .verticalScroll(scrollState, enabled = p > 0.96f && !isClosing)
                ) {
                    // Metadata body pinned at its exact final full-screen geometry (screen x=0, y=rootWidthDp)
                    Column(
                        modifier = Modifier
                            .wrapContentWidth(align = AbsoluteAlignment.Left, unbounded = true)
                            .width(rootWidthDp)
                            .absoluteOffset {
                                if (p < 0.999f) {
                                    IntOffset((-currentLeft).roundToInt(), (-currentTop).roundToInt())
                                } else {
                                    IntOffset.Zero
                                }
                            }
                            .padding(top = rootWidthDp)
                            .alpha(contentAlpha)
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
                            Column(Modifier.animateContentSize()) {
                                Text(
                                    text = item.description,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = if (descriptionExpanded) Int.MAX_VALUE else 3,
                                    overflow = TextOverflow.Ellipsis,
                                    onTextLayout = {
                                        if (!descriptionExpanded) descriptionOverflows = it.hasVisualOverflow
                                    },
                                    modifier = if (canToggle) {
                                        Modifier.clickable(enabled = !isClosing) {
                                            descriptionExpanded = !descriptionExpanded
                                        }
                                    } else Modifier
                                )
                                if (canToggle) {
                                    TextButton(
                                        onClick = { descriptionExpanded = !descriptionExpanded },
                                        enabled = !isClosing
                                    ) {
                                        Text(stringResource(
                                            if (descriptionExpanded) R.string.wallpaper_description_collapse
                                            else R.string.wallpaper_description_expand
                                        ))
                                    }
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
                                    AssistChip(onClick = {}, enabled = !isClosing, label = { Text(tag) })
                                }
                            }
                        }

                        Spacer(Modifier.height(16.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            DetailSpecTile(
                                label = stringResource(R.string.detail_size),
                                value = StorageAccess.formatFileSize(item.fileSize),
                                modifier = Modifier.weight(1f)
                            )
                            DetailSpecTile(
                                label = stringResource(R.string.detail_entries),
                                value = stringResource(
                                    R.string.detail_entries_fmt,
                                    item.entryCount,
                                    item.texCount
                                ),
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            DetailSpecTile(
                                label = stringResource(R.string.detail_type),
                                value = item.type ?: stringResource(R.string.detail_unknown),
                                modifier = Modifier.weight(1f)
                            )
                            DetailSpecTile(
                                label = stringResource(R.string.detail_rating),
                                value = item.contentRating,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Spacer(Modifier.height(10.dp))
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text(
                                    text = stringResource(R.string.detail_path),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    text = item.filePath,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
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
                                .alpha(chromeAlpha)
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

                // Top-left Liquid Glass Back button
                if (chromeAlpha > 0.01f) {
                    LiquidGlassCircleIconButton(
                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.action_back),
                        backdrop = detailBackdrop,
                        tintColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        iconTint = MaterialTheme.colorScheme.onSurface,
                        enabled = !isClosing,
                        onClick = { triggerClose() },
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .statusBarsPadding()
                            .padding(start = 16.dp, top = 12.dp)
                            .size(46.dp)
                            .alpha(chromeAlpha)
                    )
                }

                // Soft bottom fade + Floating Liquid Glass "Extract Wallpaper" capsule button
                if (chromeAlpha > 0.01f) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(92.dp)
                            .alpha(chromeAlpha)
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
                            .alpha(chromeAlpha),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)
                    ) {
                        if (item.isManaged) {
                            LiquidGlassCircleIconButton(
                                icon = Icons.Rounded.DeleteOutline,
                                contentDescription = stringResource(R.string.detail_delete_managed),
                                backdrop = detailBackdrop,
                                enabled = !isClosing,
                                onClick = {
                                    triggerClose { onDeleteManaged(item) }
                                }
                            )
                        }
                        LiquidGlassFloatingButton(
                            text = stringResource(R.string.detail_extract_now),
                            icon = Icons.Rounded.Download,
                            backdrop = detailBackdrop,
                            enabled = !isExtracting && !isClosing,
                            onClick = {
                                if (!isClosing) {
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
}

@Composable
private fun DetailSpecTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
