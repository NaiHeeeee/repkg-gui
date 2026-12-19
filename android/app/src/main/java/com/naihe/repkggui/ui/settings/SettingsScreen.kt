package com.naihe.repkggui.ui.settings

import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.core.net.toUri
import android.content.Intent
import android.text.format.Formatter
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationEndReason
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.FolderCopy
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Update
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.naihe.repkggui.BuildConfig
import com.naihe.repkggui.R
import com.naihe.repkggui.core.AppLanguage
import com.naihe.repkggui.core.AppPermissions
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
import com.naihe.repkggui.ui.components.SettingsGroupCard
import com.naihe.repkggui.ui.components.SettingsGroupDivider
import com.naihe.repkggui.ui.components.SettingsNavRow
import com.naihe.repkggui.ui.components.SettingsSwitchRow
import com.naihe.repkggui.ui.components.computePredictiveBackTransform
import com.naihe.repkggui.ui.components.easePredictiveBackProgress
import com.naihe.repkggui.ui.theme.LocalIsDarkTheme
import com.naihe.repkggui.ui.theme.findThemeColorPreset
import com.naihe.repkggui.ui.theme.formatHexRgb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: MainViewModel,
    bottomInset: Dp,
    page: SettingsPage?,
    onNavigate: (SettingsPage?) -> Unit,
    isActive: Boolean,
    onRequestNotificationPermission: () -> Unit = {},
    onRequestMediaPermission: () -> Unit = {}
) {
    val context = LocalContext.current
    val managedPickerUnsupported = stringResource(R.string.managed_picker_unsupported)
    val managedOpenUnavailable = stringResource(R.string.managed_open_unavailable)
    val linkOpenFailed = stringResource(R.string.settings_link_open_failed)
    val openPermSettingsFailed = stringResource(R.string.perm_open_settings_failed)
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val liveAccentPreviewArgb by viewModel.liveAccentPreviewArgb.collectAsStateWithLifecycle()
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
    val density = LocalDensity.current
    val backMaxCornerPx = with(density) { 28.dp.toPx() }
    val backEdgeMarginPx = with(density) { 8.dp.toPx() }
    val backMaxVerticalShiftPx = with(density) { 24.dp.toPx() }
    val backShadowPx = with(density) { 16.dp.toPx() }
    val backExitSlidePx = with(density) { 56.dp.toPx() }

    val scope = rememberCoroutineScope()
    val latestPage by rememberUpdatedState(page)
    var renderedPage by remember { mutableStateOf(page) }
    val subpageTransition = remember { Animatable(if (page != null) 1f else 0f, visibilityThreshold = 0.001f) }
    val backProgress = remember { Animatable(0f, visibilityThreshold = 0.001f) }
    var backSwipeEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }
    var backTouchDeltaY by remember { mutableFloatStateOf(0f) }
    var isPredictiveBackActive by remember { mutableStateOf(false) }
    var closingFromPredictiveBack by remember { mutableStateOf(false) }

    LaunchedEffect(page) {
        if (page != null) {
            val isSamePageCatch = renderedPage == page
            val isSwitchingFromOther = renderedPage != null && renderedPage != page
            renderedPage = page
            if (isSwitchingFromOther) {
                closingFromPredictiveBack = false
                backProgress.snapTo(0f)
                backTouchDeltaY = 0f
                subpageTransition.snapTo(0f)
            } else if (!isSamePageCatch) {
                closingFromPredictiveBack = false
                backProgress.snapTo(0f)
                backTouchDeltaY = 0f
            } else if (backProgress.value > 0.001f) {
                // Mid-exit catch of same page: unwind predictive-back scale/corner concurrently with slide-in
                launch {
                    backProgress.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(dampingRatio = 0.86f, stiffness = 440f)
                    )
                    backTouchDeltaY = 0f
                }
            }
            if (subpageTransition.value < 0.999f) {
                subpageTransition.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = 0.94f,
                        stiffness = 460f,
                        visibilityThreshold = 0.001f
                    )
                )
            }
            if (latestPage == page && backProgress.value <= 0.001f) {
                closingFromPredictiveBack = false
            }
        } else if (renderedPage != null) {
            isPredictiveBackActive = false
            val exitStiffness = if (closingFromPredictiveBack) 520f else 460f
            val result = subpageTransition.animateTo(
                targetValue = 0f,
                animationSpec = spring(
                    dampingRatio = 0.94f,
                    stiffness = exitStiffness,
                    visibilityThreshold = 0.001f
                )
            )
            if (result.endReason == AnimationEndReason.Finished && latestPage == null) {
                renderedPage = null
                closingFromPredictiveBack = false
                backProgress.snapTo(0f)
                backTouchDeltaY = 0f
            }
        }
    }

    PredictiveBackHandler(enabled = isActive && page != null) { backEvents ->
        var initialTouchY: Float? = null
        var interruptedEnter = false
        try {
            backEvents.collect { event ->
                if (!isPredictiveBackActive) {
                    isPredictiveBackActive = true
                    if (subpageTransition.isRunning && subpageTransition.value < 0.99f) {
                        subpageTransition.stop()
                        interruptedEnter = true
                    }
                }
                if (initialTouchY == null) initialTouchY = event.touchY
                backSwipeEdge = event.swipeEdge
                backTouchDeltaY = event.touchY - initialTouchY
                backProgress.snapTo(event.progress.coerceIn(0f, 1f))
            }
            isPredictiveBackActive = false
            closingFromPredictiveBack = backProgress.value > 0.01f
            onNavigate(null)
        } catch (_: CancellationException) {
            isPredictiveBackActive = false
            if (latestPage != null) {
                scope.launch {
                    launch {
                        backProgress.animateTo(
                            targetValue = 0f,
                            animationSpec = spring(dampingRatio = 0.84f, stiffness = 440f)
                        )
                        backTouchDeltaY = 0f
                    }
                    if (interruptedEnter || subpageTransition.value < 0.999f) {
                        launch {
                            subpageTransition.animateTo(
                                targetValue = 1f,
                                animationSpec = spring(
                                    dampingRatio = 0.94f,
                                    stiffness = 460f,
                                    visibilityThreshold = 0.001f
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        // Base layer: Settings home stays mounted behind active subpage for zero-jank predictive back preview
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val t = subpageTransition.value.coerceIn(0f, 1f)
                    val bp = backProgress.value.coerceIn(0f, 1f)
                    if (renderedPage != null && (bp > 0.001f || closingFromPredictiveBack)) {
                        val backEased = easePredictiveBackProgress(bp)
                        val homeReveal = if (closingFromPredictiveBack) lerp(1f, backEased, t) else backEased
                        val s = lerp(0.96f, 1f, homeReveal)
                        scaleX = s
                        scaleY = s
                        translationX = 0f
                        alpha = 1f
                    } else if (renderedPage != null) {
                        translationX = -size.width * 0.25f * t
                        alpha = lerp(1f, 0.72f, t)
                    }
                }
        ) {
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
                            val modeLabel = when (settings.themeMode) {
                                ThemeMode.SYSTEM -> stringResource(R.string.settings_theme_system)
                                ThemeMode.LIGHT -> stringResource(R.string.settings_theme_light)
                                ThemeMode.DARK -> stringResource(R.string.settings_theme_dark)
                            }
                            val customAccent = settings.customAccentArgb
                            val activePreset = findThemeColorPreset(customAccent)
                            val accentLabel = when {
                                settings.useDynamicColor -> stringResource(R.string.settings_dynamic_color_badge)
                                activePreset != null -> stringResource(activePreset.labelRes)
                                customAccent != null -> formatHexRgb(customAccent)
                                else -> stringResource(R.string.settings_accent_claude)
                            }
                            val appearanceSummary = buildList {
                                add(modeLabel)
                                add(accentLabel)
                                if (LocalIsDarkTheme.current && settings.amoledDark) {
                                    add(stringResource(R.string.settings_amoled_badge))
                                }
                            }.joinToString(" · ")
                            SettingsNavRow(
                                icon = Icons.Rounded.ColorLens,
                                title = stringResource(R.string.settings_appearance_title),
                                subtitle = appearanceSummary,
                                trailingContent = {
                                    Box(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary)
                                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                                    )
                                },
                                onClick = { onNavigate(SettingsPage.APPEARANCE) }
                            )
                            SettingsGroupDivider()
                            SettingsNavRow(
                                icon = Icons.Rounded.Language,
                                title = stringResource(R.string.settings_language),
                                trailingText = currentLanguageLabel,
                                onClick = { showLanguageSheet = true }
                            )
                        }
                    }

                    // Group 1.5: Permissions
                    item {
                        SettingsGroupCard(title = stringResource(R.string.settings_sec_permissions)) {
                            val missingStorage = !permissions.allFilesAccessGranted
                            SettingsNavRow(
                                icon = Icons.Rounded.Security,
                                title = stringResource(R.string.settings_permissions_title),
                                subtitle = if (missingStorage) {
                                    stringResource(R.string.settings_permissions_missing_storage)
                                } else {
                                    stringResource(
                                        R.string.settings_permissions_summary_fmt,
                                        permissions.grantedManagedCount,
                                        permissions.totalManagedCount
                                    )
                                },
                                iconTint = if (missingStorage) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                iconBg = if (missingStorage) {
                                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
                                } else {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                                },
                                onClick = { onNavigate(SettingsPage.PERMISSIONS) }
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

        val destination = renderedPage
        if (destination != null) {
            val isSubpageOpen = page == destination
            // Scrim & tap shield — active only while open so exiting immediately unlocks Settings home underneath
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val t = subpageTransition.value.coerceIn(0f, 1f)
                        val bp = backProgress.value.coerceIn(0f, 1f)
                        alpha = if (bp > 0.001f || closingFromPredictiveBack) {
                            val backEased = easePredictiveBackProgress(bp)
                            val homeReveal = if (closingFromPredictiveBack) lerp(1f, backEased, t) else backEased
                            0.18f * (1f - homeReveal)
                        } else {
                            0.12f * t
                        }
                    }
                    .background(Color.Black)
                    .then(
                        if (isSubpageOpen) {
                            Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {}
                            )
                        } else Modifier
                    )
            )

            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val t = subpageTransition.value.coerceIn(0f, 1f)
                        val bp = backProgress.value.coerceIn(0f, 1f)
                        if (bp > 0.001f || closingFromPredictiveBack) {
                            val bt = computePredictiveBackTransform(
                                widthPx = size.width,
                                heightPx = size.height,
                                rawProgress = bp,
                                swipeEdge = backSwipeEdge,
                                touchDeltaYPx = backTouchDeltaY,
                                minScale = 0.88f,
                                maxCornerPx = backMaxCornerPx,
                                edgeMarginPx = backEdgeMarginPx,
                                maxVerticalShiftPx = backMaxVerticalShiftPx
                            )
                            val exitFraction = if (closingFromPredictiveBack) 1f - t else 0f
                            val direction = if (backSwipeEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f
                            val finalScale = lerp(bt.scale, bt.scale * 0.94f, exitFraction)
                            scaleX = finalScale
                            scaleY = finalScale
                            translationX = bt.translationX + direction * backExitSlidePx * exitFraction
                            translationY = bt.translationY
                            alpha = if (closingFromPredictiveBack) t else 1f
                            clip = bt.cornerRadiusPx > 0.5f
                            shape = RoundedCornerShape(bt.cornerRadiusPx)
                            shadowElevation = backShadowPx * bt.easedProgress * t
                        } else {
                            translationX = size.width * (1f - t)
                            shadowElevation = backShadowPx * (1f - t) * t * 4f
                        }
                    }
            ) {
                key(destination) {
                    SettingsSubpage(
                        page = destination,
                        bottomInset = bottomInset,
                        onBack = { onNavigate(null) },
                        isInteractive = isSubpageOpen
                    ) {
                        when (destination) {
                            SettingsPage.APPEARANCE -> AppearanceSettingsPage(
                                settings = settings,
                                liveAccentPreviewArgb = liveAccentPreviewArgb,
                                onUpdateSettings = viewModel::updateSettings,
                                onLiveAccentPreview = viewModel::setLiveAccentPreview,
                                onCommitCustomAccent = viewModel::commitCustomAccent
                            )
                            SettingsPage.PERMISSIONS -> PermissionsSettingsPage(
                                snapshot = permissions,
                                rootModeEnabled = settings.rootModeEnabled,
                                rootSubtitle = rootSubtitle,
                                onRefreshPermissions = viewModel::refreshPermissions,
                                onRequestAllFilesAccess = {
                                    if (!AppPermissions.openAllFilesAccessSettings(context)) {
                                        viewModel.showMessage(openPermSettingsFailed)
                                    }
                                },
                                onRequestMediaAccess = onRequestMediaPermission,
                                onRequestNotifications = onRequestNotificationPermission,
                                onRequestPromotedNotifications = {
                                    if (!AppPermissions.openPromotedNotificationSettings(context)) {
                                        viewModel.showMessage(openPermSettingsFailed)
                                    }
                                },
                                onRequestInstallPackages = {
                                    if (!AppPermissions.openInstallUnknownAppsSettings(context)) {
                                        viewModel.showMessage(openPermSettingsFailed)
                                    }
                                },
                                onRootModeChange = viewModel::setRootModeEnabled,
                                onOpenAppDetails = {
                                    if (!AppPermissions.openAppDetailsSettings(context)) {
                                        viewModel.showMessage(openPermSettingsFailed)
                                    }
                                }
                            )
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
                                deleteSourceOnLibraryImport = settings.deleteSourceOnLibraryImport,
                                onDeleteSourceOnLibraryImportChange = { enabled ->
                                    viewModel.updateSettings { it.copy(deleteSourceOnLibraryImport = enabled) }
                                },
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
        }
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
