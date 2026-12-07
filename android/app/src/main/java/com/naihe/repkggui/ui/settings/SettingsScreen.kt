package com.naihe.repkggui.ui.settings

import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.core.net.toUri
import android.content.Intent
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.FolderCopy
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Update
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.naihe.repkggui.BuildConfig
import com.naihe.repkggui.R
import com.naihe.repkggui.core.AppLanguage
import com.naihe.repkggui.core.AppSettings
import com.naihe.repkggui.core.ExtractFilterMode
import com.naihe.repkggui.core.StorageAccess
import com.naihe.repkggui.core.ThemeMode
import com.naihe.repkggui.core.UpdateChecker
import com.naihe.repkggui.core.UpdateDownloadState
import com.naihe.repkggui.root.RootStatus
import com.naihe.repkggui.ui.MainViewModel
import com.naihe.repkggui.ui.components.IosConfirmation
import com.naihe.repkggui.ui.components.IosLargeTitle
import com.naihe.repkggui.ui.components.IosNavigationBar
import com.naihe.repkggui.ui.components.SegmentedPillRow
import com.naihe.repkggui.ui.components.SettingsGroupCard
import com.naihe.repkggui.ui.components.SettingsGroupDivider
import com.naihe.repkggui.ui.components.SettingsNavRow
import com.naihe.repkggui.ui.components.SettingsSwitchRow
import com.naihe.repkggui.ui.theme.LocalIsDarkTheme
import com.naihe.repkggui.ui.theme.ThemeColorPresets
import com.naihe.repkggui.ui.theme.findThemeColorPreset
import com.naihe.repkggui.ui.theme.formatHexRgb

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: MainViewModel,
    bottomInset: Dp,
    page: SettingsPage?,
    onNavigate: (SettingsPage?) -> Unit,
    isActive: Boolean
) {
    val context = LocalContext.current
    val managedPickerUnsupported = stringResource(R.string.managed_picker_unsupported)
    val managedOpenUnavailable = stringResource(R.string.managed_open_unavailable)
    val linkOpenFailed = stringResource(R.string.settings_link_open_failed)
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val updateDownloadState by viewModel.updateDownloadState.collectAsStateWithLifecycle()
    val availableUpdate = updateState.available
    val rootStatus by viewModel.rootStatus.collectAsStateWithLifecycle()
    val managedStats by viewModel.managedLibraryStats.collectAsStateWithLifecycle()
    val managedBusy by viewModel.managedStorageBusy.collectAsStateWithLifecycle()
    val managedDirectoryChange by viewModel.managedDirectoryChange.collectAsStateWithLifecycle()
    val managedUsage = managedStats?.let { stats ->
        pluralStringResource(
            R.plurals.managed_wallpaper_count,
            stats.count,
            stats.count,
            Formatter.formatShortFileSize(context, stats.bytes)
        )
    } ?: stringResource(R.string.managed_stats_loading)
    LaunchedEffect(viewModel) { viewModel.refreshManagedLibraryStats() }

    var showLanguageSheet by rememberSaveable { mutableStateOf(false) }
    var showUpdateSheet by rememberSaveable { mutableStateOf(false) }
    var showColorPickerSheet by rememberSaveable { mutableStateOf(false) }
    var showResetDialog by rememberSaveable { mutableStateOf(false) }
    var showClearManagedDialog by rememberSaveable { mutableStateOf(false) }
    var editingPathTarget by rememberSaveable { mutableStateOf<PathEditTarget?>(null) }
    var editingPathText by rememberSaveable { mutableStateOf("") }

    val addScanDirPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        val path = uri?.let { StorageAccess.resolveTreeUriToPath(it) }
        if (!path.isNullOrBlank()) {
            viewModel.updateSettings {
                it.copy(scanDirectories = (it.scanDirectories + path).distinct())
            }
        }
    }

    val managedDirPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        val path = uri?.let { StorageAccess.resolveTreeUriToPath(it) }
        if (!path.isNullOrBlank()) {
            viewModel.requestManagedDirectoryChange(path)
        } else if (uri != null) {
            viewModel.showMessage(managedPickerUnsupported)
        }
    }

    val outputDirPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        val path = uri?.let { StorageAccess.resolveTreeUriToPath(it) }
        if (!path.isNullOrBlank()) {
            viewModel.updateSettings { it.copy(outputDir = path) }
        }
    }

    fun openUrl(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, url.toUri()).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.onFailure {
            viewModel.showMessage(linkOpenFailed)
        }
    }

    val currentLanguageLabel = when (settings.language) {
        AppLanguage.SYSTEM -> stringResource(R.string.settings_lang_system)
        AppLanguage.ZH_CN -> stringResource(R.string.settings_lang_zh_cn)
        AppLanguage.ZH_TW -> stringResource(R.string.settings_lang_zh_tw)
        AppLanguage.EN_US -> stringResource(R.string.settings_lang_en)
        AppLanguage.JA_JP -> stringResource(R.string.settings_lang_ja)
    }

    val rootSubtitle = when (rootStatus) {
        RootStatus.CONNECTED -> stringResource(R.string.settings_root_status_connected)
        RootStatus.CHECKING -> stringResource(R.string.settings_root_status_checking)
        RootStatus.DENIED_OR_UNAVAILABLE -> stringResource(R.string.settings_root_status_denied)
        RootStatus.DISABLED -> stringResource(R.string.settings_root_mode_desc)
    }

    val extractionSummary = buildExtractionSummary(settings)

    val updateSubtitle = when (val s = updateState) {
        is UpdateChecker.CheckResult.Checking -> stringResource(R.string.settings_checking_update)
        is UpdateChecker.CheckResult.UpToDate -> stringResource(R.string.settings_up_to_date_fmt, s.currentVersion)
        is UpdateChecker.CheckResult.UpdateAvailable -> stringResource(R.string.settings_update_available_fmt, s.displayVersion)
        is UpdateChecker.CheckResult.Failed -> stringResource(R.string.settings_update_failed_fmt, s.reason)
        UpdateChecker.CheckResult.Idle -> stringResource(R.string.settings_about_version_fmt, BuildConfig.VERSION_NAME)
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
    val title = stringResource(R.string.settings_title)
    val statusBarsTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    BackHandler(enabled = isActive && page != null) { onNavigate(null) }
    AnimatedContent(
        targetState = page,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            if (targetState != null) {
                slideInHorizontally { it } togetherWith (slideOutHorizontally { -it / 4 } + fadeOut())
            } else {
                ((slideInHorizontally { -it / 4 } + fadeIn()) togetherWith slideOutHorizontally { it }).apply {
                    targetContentZIndex = -1f
                }
            }
        },
        label = "settings-navigation"
    ) { destination ->
        if (destination == null) {
            Box(Modifier.fillMaxSize()) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .layerBackdrop(screenBackdrop),
                    state = listState,
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = statusBarsTop + 8.dp,
                        bottom = bottomInset
                    ),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    item { IosLargeTitle(title, collapse) }

                    // Group 1: Appearance & Language
                    item {
                        SettingsGroupCard(title = stringResource(R.string.settings_sec_appearance)) {
                            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp)) {
                                Text(
                                    text = stringResource(R.string.settings_theme),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(8.dp))
                                SegmentedPillRow(
                                    options = listOf(
                                        ThemeMode.SYSTEM to stringResource(R.string.settings_theme_system),
                                        ThemeMode.LIGHT to stringResource(R.string.settings_theme_light),
                                        ThemeMode.DARK to stringResource(R.string.settings_theme_dark)
                                    ),
                                    selected = settings.themeMode,
                                    onSelect = { mode ->
                                        viewModel.updateSettings { it.copy(themeMode = mode) }
                                    }
                                )
                            }
                            SettingsGroupDivider()
                            val isDark = LocalIsDarkTheme.current
                            val activePreset = findThemeColorPreset(settings.customAccentArgb)
                            val isCustomNonPreset = settings.customAccentArgb != null && activePreset == null
                            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_accent_color),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = activePreset?.let { stringResource(it.labelRes) }
                                            ?: settings.customAccentArgb?.let(::formatHexRgb)
                                            ?: stringResource(R.string.settings_accent_default_terracotta),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Spacer(Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    ThemeColorPresets.forEach { preset ->
                                        val tokens = preset.tokens(isDark)
                                        val isPresetSelected = activePreset?.id == preset.id
                                        val presetLabel = stringResource(preset.labelRes)
                                        Box(
                                            modifier = Modifier
                                                .size(38.dp)
                                                .clip(CircleShape)
                                                .semantics {
                                                    contentDescription = presetLabel
                                                    selected = isPresetSelected
                                                }
                                                .clickable(role = Role.RadioButton) {
                                                    viewModel.updateSettings { it.copy(customAccentArgb = preset.argb) }
                                                }
                                                .then(
                                                    if (isPresetSelected) {
                                                        Modifier.border(
                                                            width = 2.dp,
                                                            color = tokens.primary,
                                                            shape = CircleShape
                                                        )
                                                    } else {
                                                        Modifier
                                                    }
                                                )
                                                .padding(3.5.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .clip(CircleShape)
                                                    .background(tokens.primary)
                                                    .border(
                                                        width = 0.75.dp,
                                                        color = MaterialTheme.colorScheme.outlineVariant,
                                                        shape = CircleShape
                                                    ),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                if (isPresetSelected) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Check,
                                                        contentDescription = null,
                                                        tint = tokens.onPrimary,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    val customLabel = stringResource(R.string.settings_accent_custom_title)
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(CircleShape)
                                            .semantics {
                                                contentDescription = customLabel
                                                selected = isCustomNonPreset
                                            }
                                            .clickable(role = Role.Button) { showColorPickerSheet = true }
                                            .then(
                                                if (isCustomNonPreset) {
                                                    Modifier.border(
                                                        width = 2.dp,
                                                        color = MaterialTheme.colorScheme.primary,
                                                        shape = CircleShape
                                                    )
                                                } else {
                                                    Modifier
                                                }
                                            )
                                            .padding(3.5.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .clip(CircleShape)
                                                .background(
                                                    if (isCustomNonPreset) {
                                                        MaterialTheme.colorScheme.primary
                                                    } else {
                                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                                    }
                                                )
                                                .then(
                                                    if (isCustomNonPreset) {
                                                        Modifier.border(
                                                            width = 0.75.dp,
                                                            color = MaterialTheme.colorScheme.outlineVariant,
                                                            shape = CircleShape
                                                        )
                                                    } else {
                                                        Modifier.border(
                                                            width = 1.5.dp,
                                                            brush = Brush.sweepGradient(
                                                                listOf(
                                                                    Color(0xFFB8502E),
                                                                    Color(0xFFA65165),
                                                                    Color(0xFF67578D),
                                                                    Color(0xFF446A8E),
                                                                    Color(0xFF3E6F5E),
                                                                    Color(0xFFB8502E)
                                                                )
                                                            ),
                                                            shape = CircleShape
                                                        )
                                                    }
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.ColorLens,
                                                contentDescription = null,
                                                tint = if (isCustomNonPreset) {
                                                    MaterialTheme.colorScheme.onPrimary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                            SettingsGroupDivider()
                            SettingsNavRow(
                                icon = Icons.Rounded.Language,
                                title = stringResource(R.string.settings_language),
                                trailingText = currentLanguageLabel,
                                onClick = { showLanguageSheet = true }
                            )
                        }
                    }

                    // Group 2: Root & Directories
                    item {
                        SettingsGroupCard(title = stringResource(R.string.settings_sec_directories)) {
                            SettingsSwitchRow(
                                icon = Icons.Rounded.AdminPanelSettings,
                                title = stringResource(R.string.settings_root_mode),
                                subtitle = rootSubtitle,
                                checked = settings.rootModeEnabled,
                                onCheckedChange = { enabled ->
                                    viewModel.setRootModeEnabled(enabled)
                                }
                            )
                            SettingsGroupDivider()
                            SettingsSwitchRow(
                                icon = Icons.Rounded.FolderSpecial,
                                title = stringResource(R.string.settings_we_quick_toggle),
                                subtitle = stringResource(R.string.settings_we_quick_toggle_desc),
                                checked = settings.hasWallpaperEngineScanDir() && settings.rootModeEnabled,
                                onCheckedChange = { include ->
                                    viewModel.toggleWallpaperEngineScanDir(include)
                                }
                            )
                            SettingsGroupDivider()
                            SettingsNavRow(
                                icon = Icons.Rounded.FolderCopy,
                                title = stringResource(R.string.settings_scan_dirs),
                                subtitle = stringResource(
                                    R.string.settings_manage_dirs_count_fmt,
                                    settings.scanDirectories.size
                                ),
                                onClick = { onNavigate(SettingsPage.SCAN_DIRECTORIES) }
                            )
                            SettingsGroupDivider()
                            SettingsNavRow(
                                icon = Icons.Rounded.Inventory2,
                                title = stringResource(R.string.settings_managed_dir),
                                subtitle = if (managedStats?.count == 0) {
                                    stringResource(R.string.managed_stats_empty)
                                } else managedUsage,
                                onClick = { onNavigate(SettingsPage.MANAGED_DIRECTORY) }
                            )
                            SettingsGroupDivider()
                            SettingsNavRow(
                                icon = Icons.AutoMirrored.Rounded.DriveFileMove,
                                title = stringResource(R.string.settings_output_dir),
                                subtitle = settings.outputDir,
                                onClick = { onNavigate(SettingsPage.OUTPUT_DIRECTORY) }
                            )
                        }
                    }

                    // Group 3: Extraction Options (high-frequency inline + full progressive disclosure sheet)
                    item {
                        SettingsGroupCard(title = stringResource(R.string.settings_sec_extraction)) {
                            SettingsSwitchRow(
                                icon = Icons.Rounded.CreateNewFolder,
                                title = stringResource(R.string.settings_create_folder),
                                subtitle = stringResource(R.string.settings_create_folder_desc),
                                checked = settings.createFolderPerWallpaper,
                                onCheckedChange = { checked ->
                                    viewModel.updateSettings { it.copy(createFolderPerWallpaper = checked) }
                                }
                            )
                            SettingsGroupDivider()
                            SettingsSwitchRow(
                                icon = Icons.Rounded.PhotoLibrary,
                                title = stringResource(R.string.settings_copy_project),
                                subtitle = stringResource(R.string.settings_copy_project_desc),
                                checked = settings.copyProjectFiles,
                                onCheckedChange = { checked ->
                                    viewModel.updateSettings { it.copy(copyProjectFiles = checked) }
                                }
                            )
                            SettingsGroupDivider()
                            SettingsNavRow(
                                icon = Icons.Rounded.Tune,
                                title = stringResource(R.string.settings_advanced_extraction),
                                subtitle = extractionSummary,
                                onClick = { onNavigate(SettingsPage.EXTRACTION) }
                            )
                        }
                    }

                    // Group 4: Updates & About
                    item {
                        SettingsGroupCard(title = stringResource(R.string.settings_sec_updates)) {
                            SettingsSwitchRow(
                                icon = Icons.Rounded.Update,
                                title = stringResource(R.string.settings_auto_update),
                                checked = settings.autoCheckUpdates,
                                onCheckedChange = { checked ->
                                    viewModel.updateSettings { it.copy(autoCheckUpdates = checked) }
                                }
                            )
                            SettingsGroupDivider()
                            SettingsNavRow(
                                icon = Icons.Rounded.SystemUpdate,
                                title = stringResource(R.string.settings_check_update),
                                subtitle = updateSubtitle,
                                trailingText = availableUpdate?.let {
                                    when (val current = updateDownloadState) {
                                        is UpdateDownloadState.Ready, is UpdateDownloadState.PermissionRequired ->
                                            stringResource(R.string.update_install_short)
                                        is UpdateDownloadState.Installing ->
                                            stringResource(R.string.update_installing)
                                        is UpdateDownloadState.Downloading -> updateFraction(current)?.let { fraction ->
                                            stringResource(R.string.update_percent_fmt, (fraction * 100).toInt())
                                        } ?: stringResource(R.string.update_downloading)
                                        else -> stringResource(R.string.update_details)
                                    }
                                },
                                onClick = {
                                    if (availableUpdate != null) {
                                        showUpdateSheet = true
                                    } else {
                                        viewModel.checkForUpdates()
                                    }
                                }
                            )
                            SettingsGroupDivider()
                            SettingsNavRow(
                                icon = Icons.Rounded.Info,
                                title = stringResource(R.string.settings_about_title),
                                trailingText = "v${BuildConfig.VERSION_NAME}",
                                onClick = { onNavigate(SettingsPage.ABOUT) }
                            )
                        }
                    }

                    // Isolated destructive action card
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(22.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow
                        ) {
                            SettingsNavRow(
                                icon = Icons.Rounded.RestartAlt,
                                title = stringResource(R.string.settings_reset_defaults),
                                iconTint = MaterialTheme.colorScheme.error,
                                iconBg = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                                titleColor = MaterialTheme.colorScheme.error,
                                showChevron = false,
                                onClick = { showResetDialog = true }
                            )
                        }
                    }
                }
                IosNavigationBar(title, collapse, screenBackdrop, scrollState = listState)
            }

        } else {
            SettingsSubpage(destination, bottomInset, onBack = { onNavigate(null) }) {
                when (destination) {
                    SettingsPage.SCAN_DIRECTORIES -> ScanDirectoriesPage(
                        directories = settings.scanDirectories,
                        onRemove = { dir ->
                            viewModel.updateSettings { it.copy(scanDirectories = it.scanDirectories.filterNot { path -> path == dir }) }
                        },
                        onEdit = {
                            editingPathTarget = PathEditTarget.ADD_SCAN_DIR
                            editingPathText = ""
                        },
                        onPick = { addScanDirPicker.launch(null) }
                    )
                    SettingsPage.MANAGED_DIRECTORY -> ManagedDirectoryPage(
                        path = settings.managedLibraryDir,
                        usage = managedUsage,
                        isBusy = managedBusy,
                        canClear = (managedStats?.count ?: 0) > 0,
                        onOpen = {
                            if (!StorageAccess.openFolder(context, settings.managedLibraryDir)) {
                                viewModel.showMessage(managedOpenUnavailable)
                            }
                        },
                        onEdit = {
                            editingPathTarget = PathEditTarget.MANAGED_DIR
                            editingPathText = settings.managedLibraryDir
                        },
                        onPick = { managedDirPicker.launch(null) },
                        onRestore = { viewModel.requestManagedDirectoryChange(AppSettings.defaultManagedLibraryDir()) },
                        onClear = { showClearManagedDialog = true }
                    )
                    SettingsPage.OUTPUT_DIRECTORY -> OutputDirectoryPage(
                        path = settings.outputDir,
                        onEdit = {
                            editingPathTarget = PathEditTarget.OUTPUT_DIR
                            editingPathText = settings.outputDir
                        },
                        onPick = { outputDirPicker.launch(null) }
                    )
                    SettingsPage.EXTRACTION -> AdvancedExtractionContent(settings) { viewModel.updateSettings(it) }
                    SettingsPage.ABOUT -> AboutContent(::openUrl)
                }
            }
        }
    }

    if (showColorPickerSheet) {
        AccentColorSheet(settings, { viewModel.updateSettings(it) }) { showColorPickerSheet = false }
    }
    if (showUpdateSheet && availableUpdate != null) {
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshUpdateInstallPermission() }
        UpdateSheet(
            release = availableUpdate,
            state = updateDownloadState,
            checking = updateState is UpdateChecker.CheckResult.Checking,
            checkError = (updateState as? UpdateChecker.CheckResult.Failed)?.reason,
            onCheck = viewModel::checkForUpdates,
            onDownload = viewModel::startUpdateDownload,
            onCancel = viewModel::cancelUpdateDownload,
            onInstall = { viewModel.installDownloadedUpdate(context) },
            onPermission = { viewModel.requestUpdateInstallPermission(context) },
            onOpenRelease = { openUrl(availableUpdate.releaseUrl) },
            onDismiss = { showUpdateSheet = false }
        )
    }
    if (showLanguageSheet) {
        LanguageSheet(settings, { viewModel.updateSettings(it) }) { showLanguageSheet = false }
    }
    if (showResetDialog) {
        IosConfirmation(
            title = stringResource(R.string.settings_reset_confirm_title),
            message = stringResource(R.string.settings_reset_confirm_desc),
            confirm = stringResource(R.string.action_confirm),
            cancel = stringResource(R.string.action_cancel),
            onConfirm = {
                viewModel.resetSettings()
                showResetDialog = false
            },
            onDismiss = { showResetDialog = false },
            destructive = true
        )
    }
    if (showClearManagedDialog) {
        IosConfirmation(
            title = stringResource(R.string.managed_clear),
            message = stringResource(R.string.managed_clear_confirm),
            confirm = stringResource(R.string.managed_clear),
            cancel = stringResource(R.string.action_cancel),
            onConfirm = {
                showClearManagedDialog = false
                viewModel.clearManagedLibrary()
            },
            onDismiss = { showClearManagedDialog = false },
            destructive = true
        )
    }
    managedDirectoryChange?.let { change ->
        IosConfirmation(
            title = stringResource(R.string.managed_change),
            message = stringResource(R.string.managed_migrate_confirm, change.target),
            confirm = stringResource(R.string.managed_migrate),
            cancel = stringResource(R.string.action_cancel),
            onConfirm = { viewModel.confirmManagedDirectoryChange(migrate = true) },
            onDismiss = viewModel::cancelManagedDirectoryChange,
            alternative = stringResource(R.string.managed_switch_only) to
                { viewModel.confirmManagedDirectoryChange(migrate = false) }
        )
    }
    val target = editingPathTarget
    if (target != null) {
        EditPathSheet(
            title = stringResource(when (target) {
                PathEditTarget.MANAGED_DIR -> R.string.settings_managed_dir
                PathEditTarget.OUTPUT_DIR -> R.string.settings_output_dir
                PathEditTarget.ADD_SCAN_DIR -> R.string.settings_manual_path_title
            }),
            value = editingPathText,
            hint = if (target == PathEditTarget.ADD_SCAN_DIR) stringResource(R.string.settings_manual_path_hint) else null,
            onValueChange = { editingPathText = it },
            onSubmit = {
                val cleaned = editingPathText.trim().trimEnd('/')
                when (target) {
                    PathEditTarget.MANAGED_DIR -> viewModel.requestManagedDirectoryChange(editingPathText)
                    PathEditTarget.OUTPUT_DIR -> if (cleaned.isNotEmpty()) {
                        viewModel.updateSettings { it.copy(outputDir = cleaned) }
                    }
                    PathEditTarget.ADD_SCAN_DIR -> if (cleaned.isNotEmpty()) {
                        viewModel.updateSettings { it.copy(scanDirectories = (it.scanDirectories + cleaned).distinct()) }
                    }
                }
                editingPathTarget = null
            },
            onDismiss = { editingPathTarget = null }
        )
    }
}

@Composable
private fun buildExtractionSummary(settings: AppSettings): String {
    val filterLabel = when (settings.filterMode) {
        ExtractFilterMode.ALL -> stringResource(R.string.settings_filter_all)
        ExtractFilterMode.MEDIA -> stringResource(R.string.settings_filter_media)
        ExtractFilterMode.ONLY_EXTS -> stringResource(R.string.settings_filter_only_exts)
        ExtractFilterMode.IGNORE_EXTS -> stringResource(R.string.settings_filter_ignore_exts)
    }
    val parts = mutableListOf(filterLabel)
    if (settings.noTexConvert) {
        parts.add(stringResource(R.string.settings_no_tex_convert))
    }
    if (settings.ignoreDirStructure) {
        parts.add(stringResource(R.string.settings_ignore_dir_structure))
    }
    if (settings.overwriteFiles) {
        parts.add(stringResource(R.string.settings_overwrite))
    }
    return parts.joinToString(" · ")
}

private enum class PathEditTarget {
    MANAGED_DIR,
    OUTPUT_DIR,
    ADD_SCAN_DIR
}
