package com.naihe.repkggui.ui.extract

import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.WindowInsets
import com.naihe.repkggui.ui.dock.LiquidGlassActionGroup
import com.naihe.repkggui.ui.dock.LiquidGlassAction
import com.naihe.repkggui.ui.components.IosActionGroupTitleInset
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.naihe.repkggui.R
import com.naihe.repkggui.core.AppSettings
import com.naihe.repkggui.core.StorageAccess
import com.naihe.repkggui.ui.MainViewModel
import com.naihe.repkggui.ui.QueueFileItem
import com.naihe.repkggui.ui.components.AllFilesPermissionCard
import com.naihe.repkggui.ui.components.IosLargeTitle
import com.naihe.repkggui.ui.components.IosNavigationBar
import com.naihe.repkggui.ui.components.IosSheet
import com.naihe.repkggui.ui.components.SettingsGroupCard
import com.naihe.repkggui.ui.components.SettingsGroupDivider
import com.naihe.repkggui.ui.components.SettingsNavRow
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExtractScreen(
    viewModel: MainViewModel,
    bottomInset: Dp
) {
    val context = LocalContext.current
    val noSupportedFiles = stringResource(R.string.extract_no_supported_found)
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val queue by viewModel.extractQueue.collectAsStateWithLifecycle()
    val extractionState by viewModel.extractionState.collectAsStateWithLifecycle()
    val hasAllFiles by viewModel.hasAllFilesAccess.collectAsStateWithLifecycle()

    var showAddSourceSheet by rememberSaveable { mutableStateOf(false) }

    val pickFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.addUrisToQueue(uris, fromPicker = true)
        }
    }

    val scanFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            val resolved = StorageAccess.resolveTreeUriToPath(treeUri)
            if (resolved != null) {
                viewModel.scanFolderIntoQueue(resolved)
            } else {
                viewModel.showMessage(noSupportedFiles)
            }
        }
    }

    val outputFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            val resolved = StorageAccess.resolveTreeUriToPath(treeUri)
            if (resolved != null) {
                viewModel.updateSettings { it.copy(outputDir = resolved) }
            }
        }
    }

    val listState = rememberLazyListState()
    val latestBg by rememberUpdatedState(MaterialTheme.colorScheme.background)
    val screenBackdrop = rememberLayerBackdrop {
        drawRect(latestBg)
        drawContent()
    }
    val collapseDistance = with(LocalDensity.current) { 44.dp.toPx() }
    val collapse by remember(listState, collapseDistance) {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 1f
            else (listState.firstVisibleItemScrollOffset / collapseDistance).coerceIn(0f, 1f)
        }
    }
    val title = stringResource(R.string.extract_title)
    val statusBarsTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().layerBackdrop(screenBackdrop),
            state = listState,
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = statusBarsTop + 8.dp,
                bottom = bottomInset
            )
        ) {
            item {
                IosLargeTitle(title, collapse, endInset = IosActionGroupTitleInset)
                Spacer(Modifier.height(10.dp))
            }
            item {
                SettingsGroupCard(title = stringResource(R.string.extract_output_dir_label)) {
                    SettingsNavRow(
                        icon = Icons.Rounded.FolderOpen,
                        title = stringResource(R.string.extract_change_output),
                        subtitle = settings.outputDir,
                        onClick = { outputFolderLauncher.launch(null) }
                    )
                }
            }

            if (!hasAllFiles) {
                item {
                    Spacer(Modifier.height(12.dp))
                    AllFilesPermissionCard(
                        onGrantClick = {
                            context.startActivity(StorageAccess.createAllFilesAccessIntent(context))
                        }
                    )
                }
            }

            if (queue.isEmpty()) {
                item {
                    Spacer(Modifier.height(14.dp))
                    SettingsGroupCard(title = stringResource(R.string.extract_queue_header_fmt, 0)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(R.string.extract_queue_empty_title), style = MaterialTheme.typography.titleMedium)
                            Text(
                                stringResource(R.string.extract_queue_empty_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(onClick = { showAddSourceSheet = true }, enabled = !extractionState.isRunning) {
                                Text(stringResource(R.string.extract_add_sheet_title))
                            }
                        }
                    }
                }
            } else {
                item {
                    Text(
                        stringResource(R.string.extract_queue_header_fmt, queue.size),
                        Modifier.padding(start = 14.dp, top = 14.dp, bottom = 7.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                itemsIndexed(queue, key = { _, item -> item.path }) { index, item ->
                    val top = if (index == 0) 22.dp else 0.dp
                    val bottom = if (index == queue.lastIndex) 22.dp else 0.dp
                    Surface(
                        shape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom),
                        color = MaterialTheme.colorScheme.surfaceContainerLow
                    ) {
                        Column {
                            if (index > 0) SettingsGroupDivider(indent = 72.dp)
                            QueueItemRow(
                                item = item,
                                canRemove = !extractionState.isRunning,
                                onBrowse = {
                                    viewModel.resourceJob.value = com.naihe.repkggui.service.ExtractionJobItem(
                                        item.path, item.name, java.io.File(item.name).nameWithoutExtension
                                    )
                                },
                                onRemove = { viewModel.removeQueueItem(item.path) }
                            )
                        }
                    }
                }
            }
        }
        IosNavigationBar(
            title, collapse, screenBackdrop,
            actionsInset = IosActionGroupTitleInset,
            scrollState = listState
        ) {
            LiquidGlassActionGroup(
                backdrop = screenBackdrop,
                leadingAction = LiquidGlassAction(
                    icon = Icons.Rounded.DeleteSweep,
                    description = stringResource(R.string.extract_clear_queue),
                    destructive = true,
                    onClick = { viewModel.clearQueue() }
                ),
                showLeading = queue.isNotEmpty() && !extractionState.isRunning,
                action = LiquidGlassAction(
                    icon = Icons.Rounded.Add,
                    description = stringResource(R.string.extract_add_sheet_title),
                    enabled = !extractionState.isRunning,
                    onClick = { showAddSourceSheet = true }
                )
            )
        }
    }

    if (showAddSourceSheet) {
        IosSheet(
            title = stringResource(R.string.extract_add_sheet_title),
            onDismissRequest = { showAddSourceSheet = false }
        ) {
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp)
            ) {
                SettingsGroupCard {
                        SettingsNavRow(
                            icon = Icons.Rounded.Description,
                            title = stringResource(R.string.extract_pick_files),
                            subtitle = stringResource(R.string.extract_add_files_desc),
                            onClick = {
                                showAddSourceSheet = false
                                pickFilesLauncher.launch(arrayOf("*/*"))
                            }
                        )
                        SettingsGroupDivider()
                        SettingsNavRow(
                            icon = Icons.Rounded.CreateNewFolder,
                            title = stringResource(R.string.extract_pick_folder),
                            subtitle = stringResource(R.string.extract_add_folder_desc),
                            onClick = {
                                showAddSourceSheet = false
                                scanFolderLauncher.launch(null)
                            }
                        )
                        SettingsGroupDivider()
                        SettingsNavRow(
                            icon = Icons.Rounded.AdminPanelSettings,
                            title = stringResource(R.string.extract_scan_we_root),
                            subtitle = stringResource(R.string.extract_add_we_desc),
                            onClick = {
                                showAddSourceSheet = false
                                if (!settings.rootModeEnabled) {
                                    viewModel.setRootModeEnabled(true)
                                } else {
                                    viewModel.scanFolderIntoQueue(
                                        AppSettings.WALLPAPER_ENGINE_DOWNLOADS_DIR
                                    )
                                }
                            }
                        )
                }
            }
        }
    }
}

@Composable
private fun QueueItemRow(
    item: QueueFileItem,
    canRemove: Boolean,
    onBrowse: () -> Unit,
    onRemove: () -> Unit
) {
    val ext = item.name.substringAfterLast('.', "PKG").uppercase(Locale.ROOT).take(4)
    val isTex = ext == "TEX"
    val badgeBg = if (isTex) {
        MaterialTheme.colorScheme.tertiaryContainer
    } else {
        MaterialTheme.colorScheme.secondaryContainer
    }
    val badgeFg = if (isTex) {
        MaterialTheme.colorScheme.onTertiaryContainer
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, top = 9.dp, bottom = 9.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val thumbShape = RoundedCornerShape(12.dp)
        Surface(
            modifier = Modifier.size(48.dp),
            shape = thumbShape,
            color = if (item.previewPath != null) MaterialTheme.colorScheme.surfaceContainerHigh else badgeBg,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (item.previewPath != null) {
                    AsyncImage(
                        model = File(item.previewPath),
                        contentDescription = item.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(thumbShape)
                    )
                    Text(
                        text = ext,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(3.dp)
                            .background(Color.Black.copy(alpha = 0.62f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                } else {
                    Text(
                        text = ext,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = badgeFg
                    )
                }
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            val subtitle = listOfNotNull(
                StorageAccess.formatFileSize(item.sizeBytes),
                item.detailLabel
            ).joinToString(" · ")
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (ext == "PKG" || ext == "MPKG") {
            androidx.compose.material3.TextButton(onClick = onBrowse) {
                Text(stringResource(R.string.resources_browse))
            }
        }
        if (canRemove) {
            IconButton(onClick = onRemove) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.extract_remove_from_queue, item.name),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
