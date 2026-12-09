package com.naihe.repkggui.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.naihe.repkggui.R
import com.naihe.repkggui.service.ExtractionNotificationSpec
import com.naihe.repkggui.service.ExtractionState
import com.naihe.repkggui.service.LibraryImportState
import com.naihe.repkggui.service.formatLibraryImportSummary

@Composable
fun AllFilesPermissionCard(
    onGrantClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            IconBadge(
                icon = Icons.Rounded.Security,
                containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                iconTint = MaterialTheme.colorScheme.primary
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.perm_all_files_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.perm_all_files_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Button(
                onClick = onGrantClick,
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Text(
                    text = stringResource(R.string.perm_all_files_action),
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    }
}

@Composable
fun RootAccessHintCard(
    authFailed: Boolean,
    blockedPaths: List<String>,
    onEnableOrRetry: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = if (authFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(modifier = Modifier.padding(start = 14.dp, top = 10.dp, end = 6.dp, bottom = 14.dp)) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                IconBadge(
                    icon = Icons.Rounded.AdminPanelSettings,
                    containerColor = accent.copy(alpha = 0.14f),
                    iconTint = accent,
                    modifier = Modifier.padding(top = 4.dp)
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(top = 4.dp)
                ) {
                    Text(
                        text = stringResource(R.string.root_banner_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = if (authFailed) {
                            stringResource(R.string.root_banner_desc_failed)
                        } else {
                            stringResource(R.string.root_banner_desc_disabled)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.action_close),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            if (blockedPaths.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = blockedPaths.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(end = 8.dp)
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 8.dp),
                horizontalArrangement = Arrangement.End
            ) {
                FilledTonalButton(
                    onClick = onEnableOrRetry,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = if (authFailed) {
                            stringResource(R.string.root_banner_action_retry)
                        } else {
                            stringResource(R.string.root_banner_action_enable)
                        }
                    )
                }
            }
        }
    }
}

/**
 * Global floating extraction status capsule perched directly above the Liquid Glass Dock,
 * remaining visible across all tabs during extraction and completion.
 */
@Composable
fun FloatingExtractionPill(
    state: ExtractionState,
    modifier: Modifier = Modifier,
    backdrop: Backdrop,
    isPreparingShareZip: Boolean = false,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onOpenFolder: (String) -> Unit,
    onShareZip: (outputDir: String, files: List<String>) -> Unit
) {
    val tint = MaterialTheme.colorScheme.surfaceContainerLow
    Box(
        modifier
            .fillMaxWidth()
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
            .drawBackdrop(
                backdrop = backdrop,
                shape = { RoundedCornerShape(24.dp) },
                effects = {
                    vibrancy()
                    blur(10.dp.toPx())
                    lens(9.dp.toPx(), 11.dp.toPx())
                },
                onDrawSurface = { drawRect(tint.copy(alpha = 0.82f)) }
            )
    ) {
        AnimatedContent(
            targetState = state.isRunning,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            transitionSpec = {
                val pillScaleSpec = spring<Float>(dampingRatio = 0.88f, stiffness = 460f)
                (fadeIn(tween(150)) + scaleIn(pillScaleSpec, initialScale = 0.96f))
                    .togetherWith(fadeOut(tween(120)) + scaleOut(pillScaleSpec, targetScale = 0.98f))
                    .using(null)
            },
            label = "Extraction pill state"
        ) { isRunning ->
            if (isRunning) {
                Column {
                    val progress = ExtractionNotificationSpec.progress(
                        state.currentFileIndex, state.totalFiles, state.currentEntryIndex, state.totalEntries, ""
                    )
                    val percent = if (state.completed) 100 else progress.percent
                    val targetProgress = percent / 100f
                    val animatedProgress by animateFloatAsState(
                        targetValue = targetProgress,
                        animationSpec = spring(dampingRatio = 1f, stiffness = 280f, visibilityThreshold = 0.001f),
                        label = "Extraction batch progress"
                    )
                    val indeterminate = progress.indeterminate && !state.completed
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (!indeterminate) {
                            CircularProgressIndicator(
                                progress = { animatedProgress },
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.6.dp,
                                strokeCap = StrokeCap.Round
                            )
                        } else {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.6.dp
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = stringResource(
                                        R.string.extract_in_progress_fmt,
                                        state.currentFileIndex.coerceAtLeast(1),
                                        state.totalFiles.coerceAtLeast(1),
                                        state.currentFileName
                                    ),
                                    modifier = Modifier.weight(1f, fill = false),
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (!indeterminate) {
                                    val displayedPercent = if (animatedProgress == targetProgress) {
                                        percent
                                    } else {
                                        (animatedProgress * 100).toInt()
                                    }
                                    Text(
                                        text = "$displayedPercent%",
                                        modifier = Modifier
                                            .background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        maxLines = 1
                                    )
                                }
                            }
                            if (state.totalEntries > 0) {
                                Text(
                                    text = stringResource(
                                        R.string.extract_entry_progress_fmt,
                                        state.currentEntryIndex,
                                        state.totalEntries,
                                        state.currentEntryPath
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        TextButton(
                            onClick = onCancel,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.action_cancel),
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    ExtractionProgressBar(
                        progress = { animatedProgress },
                        indeterminate = indeterminate,
                        running = state.isRunning
                    )
                }
            } else {
                Column {
                    val hasError = state.failedCount > 0 || state.cancelled
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (hasError) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = if (hasError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (state.cancelled) {
                                    stringResource(R.string.extract_cancelled_msg)
                                } else {
                                    stringResource(R.string.extract_done_title)
                                },
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!state.cancelled || state.extractedFiles.isNotEmpty()) {
                                val summary = if (state.failedCount > 0) {
                                    stringResource(
                                        R.string.extract_done_with_errors_fmt,
                                        state.processedCount,
                                        state.failedCount,
                                        state.extractedFiles.size
                                    )
                                } else {
                                    stringResource(
                                        R.string.extract_done_summary_fmt,
                                        state.processedCount,
                                        state.extractedFiles.size
                                    )
                                }
                                Text(
                                    text = summary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (state.lastOutputDir.isNotBlank() && (!state.cancelled || state.extractedFiles.isNotEmpty())) {
                            IconButton(
                                onClick = { onOpenFolder(state.lastOutputDir) },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.FolderOpen,
                                    contentDescription = stringResource(R.string.extract_open_folder),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        if (state.extractedFiles.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    if (!isPreparingShareZip) {
                                        onShareZip(state.lastOutputDir, state.extractedFiles)
                                    }
                                },
                                enabled = !isPreparingShareZip,
                                modifier = Modifier.size(40.dp)
                            ) {
                                if (isPreparingShareZip) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.Share,
                                        contentDescription = stringResource(R.string.extract_share_zip),
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.extract_dismiss),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    if (state.errors.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = state.errors.first(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/**
 * Global floating library-import status capsule matching [FloatingExtractionPill],
 * remaining visible across all tabs during import and completion.
 */
@Composable
fun FloatingImportPill(
    state: LibraryImportState,
    modifier: Modifier = Modifier,
    backdrop: Backdrop,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onOpenFolder: (String) -> Unit
) {
    val context = LocalContext.current
    val tint = MaterialTheme.colorScheme.surfaceContainerLow
    Box(
        modifier
            .fillMaxWidth()
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
            .drawBackdrop(
                backdrop = backdrop,
                shape = { RoundedCornerShape(24.dp) },
                effects = {
                    vibrancy()
                    blur(10.dp.toPx())
                    lens(9.dp.toPx(), 11.dp.toPx())
                },
                onDrawSurface = { drawRect(tint.copy(alpha = 0.82f)) }
            )
    ) {
        AnimatedContent(
            targetState = state.isRunning,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            transitionSpec = {
                val pillScaleSpec = spring<Float>(dampingRatio = 0.88f, stiffness = 460f)
                (fadeIn(tween(150)) + scaleIn(pillScaleSpec, initialScale = 0.96f))
                    .togetherWith(fadeOut(tween(120)) + scaleOut(pillScaleSpec, targetScale = 0.98f))
                    .using(null)
            },
            label = "Import pill state"
        ) { isRunning ->
            if (isRunning) {
                Column {
                    val progress = ExtractionNotificationSpec.progress(
                        currentFileIndex = state.currentFileIndex,
                        totalFiles = state.totalFiles,
                        currentEntry = if (state.currentFileHasByteProgress) state.currentFileProgressPermille else 0,
                        totalEntries = if (state.currentFileHasByteProgress) 1000 else 0,
                        extractingLabel = ""
                    )
                    val percent = progress.percent
                    val targetProgress = percent / 100f
                    val animatedProgress by animateFloatAsState(
                        targetValue = targetProgress,
                        animationSpec = spring(dampingRatio = 1f, stiffness = 280f, visibilityThreshold = 0.001f),
                        label = "Import batch progress"
                    )
                    val indeterminate = progress.indeterminate
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (!indeterminate) {
                            CircularProgressIndicator(
                                progress = { animatedProgress },
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.6.dp,
                                strokeCap = StrokeCap.Round
                            )
                        } else {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.6.dp
                            )
                        }
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.library_importing_progress_fmt,
                                    state.currentFileIndex.coerceAtLeast(1),
                                    state.totalFiles.coerceAtLeast(1),
                                    state.currentFileName
                                ),
                                modifier = Modifier.weight(1f, fill = false),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!indeterminate) {
                                val displayedPercent = if (animatedProgress == targetProgress) {
                                    percent
                                } else {
                                    (animatedProgress * 100).toInt()
                                }
                                Text(
                                    text = "$displayedPercent%",
                                    modifier = Modifier
                                        .background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    maxLines = 1
                                )
                            }
                        }
                        TextButton(
                            onClick = onCancel,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.action_cancel),
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    ExtractionProgressBar(
                        progress = { animatedProgress },
                        indeterminate = indeterminate,
                        running = state.isRunning
                    )
                }
            } else {
                Column {
                    val hasError = state.hasErrors() || state.cancelled
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (hasError) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = if (hasError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(when {
                                    state.cancelled -> R.string.import_cancelled_msg
                                    state.batchError != null -> R.string.notif_title_import_failed
                                    else -> R.string.notif_title_import_done
                                }),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val summary = formatLibraryImportSummary(context, state)
                            if (summary.isNotEmpty()) {
                                Text(
                                    text = summary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (state.targetDir.isNotBlank() && state.importedCount > 0) {
                            IconButton(
                                onClick = { onOpenFolder(state.targetDir) },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.FolderOpen,
                                    contentDescription = stringResource(R.string.import_open_folder),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.action_close),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    if (state.errors.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = state.errors.first(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun IconBadge(
    icon: ImageVector,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
    iconTint: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(36.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(containerColor),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(20.dp)
        )
    }
}
