package com.naihe.repkggui.ui.components

import com.naihe.repkggui.ui.dock.LiquidGlassActionGroup
import com.naihe.repkggui.ui.dock.LiquidGlassAction
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.vibrancy
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.kyant.backdrop.Backdrop
import com.naihe.repkggui.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal val IosNavigationBarHeight = 54.dp
internal val IosActionGroupTitleInset = 96.dp

@Composable
fun IosNavigationBar(
    title: String,
    collapse: Float,
    backdrop: Backdrop,
    onBack: (() -> Unit)? = null,
    actionsInset: Dp = 0.dp,
    scrollState: ScrollableState? = null,
    actions: @Composable BoxScope.() -> Unit = {}
) {
    val background = MaterialTheme.colorScheme.background
    val overlayInput = if (collapse > 0f) {
        val scrollInput = if (scrollState != null) {
            Modifier.scrollable(
                state = scrollState,
                orientation = Orientation.Vertical,
                reverseDirection = true
            )
        } else Modifier
        scrollInput.pointerInput(Unit) { detectTapGestures { } }
    } else Modifier
    Box(Modifier.fillMaxWidth()) {
        if (collapse > 0f) {
            Box(
                Modifier.matchParentSize()
                    .graphicsLayer { alpha = collapse }
                    .drawBackdrop(
                        backdrop = backdrop,
                        shape = { RoundedCornerShape(0.dp) },
                        effects = {
                            vibrancy()
                            blur(12.dp.toPx())
                        },
                        onDrawSurface = {
                            drawRect(
                                Brush.verticalGradient(
                                    listOf(
                                        background,
                                        background.copy(alpha = 0.94f),
                                        background.copy(alpha = 0.78f)
                                    )
                                )
                            )
                        }
                    )
            )
        }
        Box(
            Modifier.fillMaxWidth().statusBarsPadding().height(IosNavigationBarHeight).then(overlayInput),
            contentAlignment = Alignment.Center
        ) {
            if (collapse > 0f) {
                val titleInset = maxOf(actionsInset, if (onBack != null) 64.dp else 16.dp)
                Text(
                    title,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = titleInset),
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = collapse),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (onBack != null) {
                LiquidGlassActionGroup(
                    backdrop = backdrop,
                    action = LiquidGlassAction(
                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                        description = stringResource(R.string.action_back),
                        onClick = onBack
                    ),
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 16.dp)
                )
            }
            Box(Modifier.align(Alignment.CenterEnd).padding(end = 16.dp), content = actions)
        }
    }
}

@Composable
fun IosLargeTitle(title: String, collapse: Float, endInset: Dp = 0.dp) {
    Text(
        title,
        modifier = Modifier
            .padding(end = endInset)
            .heightIn(min = 38.dp)
            .wrapContentHeight(Alignment.CenterVertically)
            .graphicsLayer { alpha = 1f - collapse },
        style = MaterialTheme.typography.headlineMedium.copy(lineHeight = 38.sp),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IosSheet(
    title: String,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = null
    ) {
        Box(Modifier.fillMaxWidth().heightIn(min = 58.dp), contentAlignment = Alignment.Center) {
            Text(
                title,
                Modifier.padding(horizontal = 60.dp, vertical = 12.dp),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center
            )
            IconButton(
                onClick = onDismissRequest,
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 12.dp)
            ) {
                Box(
                    Modifier.size(32.dp).background(MaterialTheme.colorScheme.surfaceVariant, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.action_close), Modifier.size(18.dp))
                }
            }
        }
        content()
    }
}

@Composable
fun IosConfirmation(
    title: String,
    message: String,
    confirm: String,
    cancel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = false,
    alternative: Pair<String, () -> Unit>? = null
) {
    Dialog(onDismissRequest = onDismiss) {
        val backProgress = remember { Animatable(0f, visibilityThreshold = 0.001f) }
        val scope = rememberCoroutineScope()
        val latestOnDismiss by rememberUpdatedState(onDismiss)
        val maxShiftPx = with(LocalDensity.current) { 14.dp.toPx() }
        PredictiveBackHandler { backEvents ->
            try {
                backEvents.collect { event ->
                    backProgress.snapTo(event.progress.coerceIn(0f, 1f))
                }
                latestOnDismiss()
            } catch (_: CancellationException) {
                scope.launch {
                    backProgress.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(dampingRatio = 0.84f, stiffness = 460f)
                    )
                }
            }
        }
        Surface(
            modifier = Modifier.graphicsLayer {
                val transform = computeDialogBackTransform(backProgress.value, maxShiftPx)
                scaleX = transform.scale
                scaleY = transform.scale
                translationY = transform.translationY
                alpha = transform.alpha
            },
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            Column(Modifier.widthIn(max = 340.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(
                    Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(title, Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                    Text(message, Modifier.padding(horizontal = 20.dp, vertical = 14.dp), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                }
                HorizontalDivider(thickness = 0.5.dp)
                if (alternative != null) {
                    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).height(IntrinsicSize.Min)) {
                        ConfirmationAction(alternative.first, MaterialTheme.colorScheme.primary, alternative.second, Modifier.fillMaxWidth())
                    }
                    HorizontalDivider(thickness = 0.5.dp)
                }
                Row(Modifier.height(IntrinsicSize.Min)) {
                    ConfirmationAction(cancel, MaterialTheme.colorScheme.primary, onDismiss, Modifier.weight(1f))
                    VerticalDivider(thickness = 0.5.dp)
                    ConfirmationAction(
                        confirm,
                        if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        onConfirm,
                        Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun ConfirmationAction(label: String, color: Color, action: () -> Unit, modifier: Modifier) {
    Box(modifier.fillMaxHeight().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = action).padding(10.dp),
        contentAlignment = Alignment.Center) {
        Text(label, color = color, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
    }
}
