package com.naihe.repkggui.ui.pack

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.naihe.repkggui.R
import com.naihe.repkggui.core.PackFormatting
import com.naihe.repkggui.core.StorageAccess
import com.naihe.repkggui.ui.MainViewModel
import com.naihe.repkggui.ui.components.AllFilesPermissionCard
import com.naihe.repkggui.ui.components.IosActionGroupTitleInset
import com.naihe.repkggui.ui.components.IosLargeTitle
import com.naihe.repkggui.ui.components.IosNavigationBar
import com.naihe.repkggui.ui.components.SettingsGroupCard
import com.naihe.repkggui.ui.components.SettingsGroupDivider
import com.naihe.repkggui.ui.components.SettingsNavRow
import com.naihe.repkggui.ui.components.SettingsSwitchRow
import com.naihe.repkggui.ui.dock.LiquidGlassAction
import com.naihe.repkggui.ui.dock.LiquidGlassActionGroup
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PackScreen(
    viewModel: MainViewModel,
    bottomInset: Dp,
    onOpenOutput: (String) -> Unit
) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val hasAllFiles by viewModel.hasAllFilesAccess.collectAsStateWithLifecycle()
    val packState by viewModel.packState.collectAsStateWithLifecycle()
    val mediaItems by viewModel.packMediaItems.collectAsStateWithLifecycle()
    val inputDir by viewModel.packInputDir.collectAsStateWithLifecycle()
    val dirInfo by viewModel.packDirInfo.collectAsStateWithLifecycle()

    var mode by rememberSaveable { mutableIntStateOf(0) } // 0 = media -> tex, 1 = dir -> pkg/mpkg
    var pixelFormat by rememberSaveable { mutableIntStateOf(0) }
    var lz4 by rememberSaveable { mutableStateOf(true) }
    var noGif by rememberSaveable { mutableStateOf(false) }
    var conflict by rememberSaveable { mutableStateOf("skip") }
    var packageFormat by rememberSaveable { mutableStateOf("pkg") }
    var outputFileName by rememberSaveable { mutableStateOf("") }
    var outputDirOverride by rememberSaveable { mutableStateOf("") }
    val activeOutputDir = outputDirOverride.ifBlank { settings.outputDir }

    val noMediaMessage = stringResource(R.string.pack_no_media)
    val pickMediaLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.addPackMediaUris(uris)
    }
    val scanMediaFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            val resolved = StorageAccess.resolveTreeUriToPath(treeUri)
            if (resolved != null) viewModel.scanPackMediaFolder(resolved)
            else viewModel.showMessage(noMediaMessage)
        }
    }
    val pickInputDirLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            val resolved = StorageAccess.resolveTreeUriToPath(treeUri)
            if (resolved != null) {
                viewModel.selectPackInputDirectory(resolved)
                outputFileName = File(resolved).name.ifBlank { "packed" }
            }
        }
    }
    val pickOutputDirLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            val resolved = StorageAccess.resolveTreeUriToPath(treeUri)
            if (resolved != null) outputDirOverride = resolved
        }
    }
    val verifyPackageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.verifyPackageUri(uri)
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
    val title = stringResource(R.string.pack_title)
    val statusBarsTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val preset = PackFormatting.presetFor(pixelFormat, lz4, noGif)
    val hasGif = remember(mediaItems) { mediaItems.any { it.name.endsWith(".gif", ignoreCase = true) } }
    val dirValid = dirInfo != null && dirInfo!!.fileCount > 0 && dirInfo!!.totalBytes <= PackFormatting.MAX_PACKAGE_BYTES

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().layerBackdrop(screenBackdrop),
            state = listState,
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = statusBarsTop + 8.dp,
                bottom = bottomInset
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                IosLargeTitle(title, collapse, endInset = IosActionGroupTitleInset)
            }

            if (!hasAllFiles) {
                item {
                    AllFilesPermissionCard(
                        onGrantClick = {
                            context.startActivity(StorageAccess.createAllFilesAccessIntent(context))
                        }
                    )
                }
            }

            item {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf(R.string.pack_media_tab, R.string.pack_directory_tab).forEachIndexed { index, labelRes ->
                        SegmentedButton(
                            selected = mode == index,
                            onClick = { if (!packState.isRunning) mode = index },
                            enabled = !packState.isRunning,
                            shape = SegmentedButtonDefaults.itemShape(index, 2)
                        ) {
                            Text(stringResource(labelRes), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }

            if (mode == 0) {
                item {
                    SettingsGroupCard {
                        SettingsNavRow(
                            icon = Icons.Rounded.AddPhotoAlternate,
                            title = stringResource(R.string.pack_add_media),
                            subtitle = "PNG · JPG · WebP · BMP · GIF · MP4",
                            enabled = !packState.isRunning,
                            onClick = { pickMediaLauncher.launch(arrayOf("image/*", "video/mp4")) }
                        )
                        SettingsGroupDivider()
                        SettingsNavRow(
                            icon = Icons.Rounded.CreateNewFolder,
                            title = stringResource(R.string.pack_add_folder),
                            enabled = !packState.isRunning,
                            onClick = { scanMediaFolderLauncher.launch(null) }
                        )
                    }
                }

                if (mediaItems.isNotEmpty()) {
                    itemsIndexed(mediaItems, key = { _, item -> item.path }) { index, item ->
                        val top = if (index == 0) 18.dp else 0.dp
                        val bottom = if (index == mediaItems.lastIndex) 18.dp else 0.dp
                        Surface(
                            shape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom),
                            color = MaterialTheme.colorScheme.surfaceContainerLow
                        ) {
                            Column {
                                if (index > 0) SettingsGroupDivider(hasIcon = false)
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(item.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            PackFormatting.formatSize(item.sizeBytes),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(
                                        enabled = !packState.isRunning,
                                        onClick = { viewModel.removePackMediaItem(item.path) }
                                    ) {
                                        Icon(Icons.Rounded.Close, contentDescription = null)
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    SettingsGroupCard(title = stringResource(R.string.pack_preset)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(
                                    "lossless" to R.string.pack_preset_lossless,
                                    "raw" to R.string.pack_preset_raw,
                                    "rgb" to R.string.pack_preset_rgb,
                                    "custom" to R.string.pack_preset_custom
                                ).forEach { (key, labelRes) ->
                                    FilterChip(
                                        selected = preset == key,
                                        enabled = !packState.isRunning,
                                        onClick = {
                                            PackFormatting.applyPreset(key)?.let { (f, l, g) ->
                                                pixelFormat = f
                                                lz4 = l
                                                noGif = g
                                            }
                                        },
                                        label = { Text(stringResource(labelRes)) }
                                    )
                                }
                            }
                            Text(stringResource(R.string.pack_pixel_format), style = MaterialTheme.typography.labelMedium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(0 to "RGBA8888", 1 to "RGB888", 8 to "RG88", 9 to "R8").forEach { (code, name) ->
                                    FilterChip(
                                        selected = pixelFormat == code,
                                        enabled = !packState.isRunning,
                                        onClick = { pixelFormat = code },
                                        label = { Text(name) }
                                    )
                                }
                            }
                        }
                        SettingsGroupDivider(hasIcon = false)
                        SettingsSwitchRow(
                            title = stringResource(R.string.pack_lz4),
                            checked = lz4,
                            enabled = !packState.isRunning,
                            onCheckedChange = { lz4 = it }
                        )
                        if (hasGif) {
                            SettingsGroupDivider(hasIcon = false)
                            SettingsSwitchRow(
                                title = stringResource(R.string.pack_first_frame),
                                checked = noGif,
                                enabled = !packState.isRunning,
                                onCheckedChange = { noGif = it }
                            )
                        }
                        SettingsGroupDivider(hasIcon = false)
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(R.string.pack_conflicts), style = MaterialTheme.typography.labelMedium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(
                                    "skip" to R.string.pack_conflict_skip,
                                    "overwrite" to R.string.pack_conflict_overwrite,
                                    "rename" to R.string.pack_conflict_rename
                                ).forEach { (policy, labelRes) ->
                                    FilterChip(
                                        selected = conflict == policy,
                                        enabled = !packState.isRunning,
                                        onClick = { conflict = policy },
                                        label = { Text(stringResource(labelRes)) }
                                    )
                                }
                            }
                            Text(
                                stringResource(R.string.pack_limitations),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                item {
                    SettingsGroupCard {
                        SettingsNavRow(
                            icon = Icons.Rounded.FolderOpen,
                            title = stringResource(R.string.pack_select_directory),
                            subtitle = inputDir.ifBlank { stringResource(R.string.pack_no_directory) },
                            enabled = !packState.isRunning,
                            onClick = { pickInputDirLauncher.launch(null) }
                        )
                        dirInfo?.let { info ->
                            SettingsGroupDivider(hasIcon = false)
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    stringResource(R.string.pack_directory_files, info.fileCount, PackFormatting.formatSize(info.totalBytes)),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    "scene.json ${if (info.hasSceneJson) "✓" else "—"} · project.json ${if (info.hasProjectJson) "✓" else "—"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (!dirValid) {
                                    Text(
                                        stringResource(R.string.pack_invalid_directory),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }

                item {
                    SettingsGroupCard(title = stringResource(R.string.pack_format)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("pkg" to "PKG · PKGV0005", "mpkg" to "MPKG · PKGM0019").forEach { (fmt, label) ->
                                    FilterChip(
                                        selected = packageFormat == fmt,
                                        enabled = !packState.isRunning,
                                        onClick = { packageFormat = fmt },
                                        label = { Text(label) }
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = outputFileName,
                                onValueChange = { outputFileName = it },
                                enabled = !packState.isRunning,
                                singleLine = true,
                                label = { Text(stringResource(R.string.pack_output_name)) },
                                suffix = { Text(".$packageFormat") },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }

            item {
                SettingsGroupCard(title = stringResource(R.string.extract_output_dir_label)) {
                    SettingsNavRow(
                        icon = Icons.Rounded.FolderOpen,
                        title = stringResource(R.string.extract_change_output),
                        subtitle = activeOutputDir,
                        enabled = !packState.isRunning,
                        onClick = { pickOutputDirLauncher.launch(null) }
                    )
                }
            }

            item {
                if (packState.isRunning) {
                    SettingsGroupCard {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val progress = if (packState.total > 0) (packState.current.toFloat() / packState.total.toFloat()).coerceIn(0f, 1f) else null
                            if (progress != null) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                            else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            if (packState.entryPath.isNotBlank()) {
                                Text(packState.entryPath, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(onClick = { viewModel.cancelPacking() }, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.action_cancel))
                            }
                        }
                    }
                } else {
                    val canStart = if (mode == 0) mediaItems.isNotEmpty() else inputDir.isNotBlank() && dirValid
                    Button(
                        enabled = canStart,
                        onClick = {
                            if (mode == 0) {
                                viewModel.startPackMedia(activeOutputDir, pixelFormat, lz4, noGif, conflict)
                            } else {
                                viewModel.startPackDirectory(inputDir, activeOutputDir, outputFileName.ifBlank { File(inputDir).name }, packageFormat)
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Text(stringResource(R.string.pack_start))
                    }
                }
            }

            if (packState.error != null || packState.resultSummary.isNotBlank()) {
                item {
                    SettingsGroupCard {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            packState.error?.let { err ->
                                Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                            if (packState.resultSummary.isNotBlank()) {
                                Text(packState.resultSummary, style = MaterialTheme.typography.bodySmall)
                            }
                            if (packState.lastOutputDir.isNotBlank()) {
                                OutlinedButton(
                                    onClick = { onOpenOutput(packState.lastOutputDir) },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(stringResource(R.string.extract_open_folder))
                                }
                            }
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
                    description = stringResource(R.string.pack_clear_list),
                    destructive = true,
                    onClick = { viewModel.clearPackMediaItems() }
                ),
                showLeading = mode == 0 && mediaItems.isNotEmpty() && !packState.isRunning,
                action = LiquidGlassAction(
                    icon = Icons.Rounded.VerifiedUser,
                    description = stringResource(R.string.pack_verify),
                    enabled = !packState.isRunning,
                    onClick = { verifyPackageLauncher.launch(arrayOf("*/*")) }
                )
            )
        }
    }
}
