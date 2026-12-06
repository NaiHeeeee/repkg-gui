package com.naihe.repkggui.ui.settings

import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Edit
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.naihe.repkggui.BuildConfig
import com.naihe.repkggui.R
import com.naihe.repkggui.core.AppLanguage
import com.naihe.repkggui.core.AppSettings
import com.naihe.repkggui.core.ExtractFilterMode
import com.naihe.repkggui.core.StorageAccess
import com.naihe.repkggui.core.ThemeMode
import com.naihe.repkggui.core.UpdateChecker
import com.naihe.repkggui.root.RootStatus
import com.naihe.repkggui.ui.MainViewModel
import com.naihe.repkggui.ui.components.SegmentedPillRow
import com.naihe.repkggui.ui.components.SettingsGroupCard
import com.naihe.repkggui.ui.components.SettingsGroupDivider
import com.naihe.repkggui.ui.components.SettingsNavRow
import com.naihe.repkggui.ui.components.SettingsSwitchRow
import com.naihe.repkggui.ui.theme.TerracottaLightAccent
import com.naihe.repkggui.ui.theme.ThemeColorPresets
import com.naihe.repkggui.ui.theme.formatHexRgb
import com.naihe.repkggui.ui.theme.hslToColor
import com.naihe.repkggui.ui.theme.parseHexColorOrNull
import com.naihe.repkggui.ui.theme.rgbToHsl

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: MainViewModel,
    extraBottomInset: Dp = 0.dp
) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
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

    var showLanguageSheet by remember { mutableStateOf(false) }
    var showColorPickerSheet by remember { mutableStateOf(false) }
    var showScanDirsSheet by remember { mutableStateOf(false) }
    var showExtractionSheet by remember { mutableStateOf(false) }
    var showAboutSheet by remember { mutableStateOf(false) }
    var showResetDialog by remember { mutableStateOf(false) }
    var showClearManagedDialog by remember { mutableStateOf(false) }
    var editingPathTarget by remember { mutableStateOf<PathEditTarget?>(null) }
    var editingPathText by remember { mutableStateOf("") }
    var activeDirSheetTarget by remember { mutableStateOf<SingleDirTarget?>(null) }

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
            viewModel.showMessage(context.getString(R.string.managed_picker_unsupported))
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
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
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
        is UpdateChecker.CheckResult.UpdateAvailable -> stringResource(R.string.settings_update_available_fmt, s.latestTag)
        is UpdateChecker.CheckResult.Failed -> stringResource(R.string.settings_update_failed_fmt, s.reason)
        UpdateChecker.CheckResult.Idle -> stringResource(R.string.settings_about_version_fmt, BuildConfig.VERSION_NAME)
    }


    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.settings_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding()),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 4.dp,
                bottom = 112.dp + extraBottomInset
            ),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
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
                    val isCustomNonPreset = settings.customAccentArgb != null &&
                        ThemeColorPresets.none { it.argb == settings.customAccentArgb }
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
                                text = settings.customAccentArgb?.let(::formatHexRgb)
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
                                val selected = settings.customAccentArgb == preset.argb
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(preset.previewColor)
                                        .then(
                                            if (selected) {
                                                Modifier.border(
                                                    width = 2.5.dp,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    shape = CircleShape
                                                )
                                            } else {
                                                Modifier.border(
                                                    width = 1.dp,
                                                    color = MaterialTheme.colorScheme.outlineVariant,
                                                    shape = CircleShape
                                                )
                                            }
                                        )
                                        .clickable {
                                            viewModel.updateSettings { it.copy(customAccentArgb = preset.argb) }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (selected) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isCustomNonPreset && settings.customAccentArgb != null) {
                                            Color(settings.customAccentArgb!! or 0xFF000000.toInt())
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerHigh
                                        }
                                    )
                                    .border(
                                        width = if (isCustomNonPreset) 2.5.dp else 1.5.dp,
                                        brush = Brush.sweepGradient(
                                            listOf(
                                                Color(0xFFE53935),
                                                Color(0xFFFB8C00),
                                                Color(0xFF43A047),
                                                Color(0xFF1E88E5),
                                                Color(0xFF8E24AA),
                                                Color(0xFFE53935)
                                            )
                                        ),
                                        shape = CircleShape
                                    )
                                    .clickable { showColorPickerSheet = true },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ColorLens,
                                    contentDescription = stringResource(R.string.settings_accent_custom_title),
                                    tint = if (isCustomNonPreset) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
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
                        onClick = { showScanDirsSheet = true }
                    )
                    SettingsGroupDivider()
                    SettingsNavRow(
                        icon = Icons.Rounded.Inventory2,
                        title = stringResource(R.string.settings_managed_dir),
                        subtitle = if (managedStats?.count == 0) {
                            stringResource(R.string.managed_stats_empty)
                        } else managedUsage,
                        onClick = { activeDirSheetTarget = SingleDirTarget.MANAGED_DIR }
                    )
                    SettingsGroupDivider()
                    SettingsNavRow(
                        icon = Icons.AutoMirrored.Rounded.DriveFileMove,
                        title = stringResource(R.string.settings_output_dir),
                        subtitle = settings.outputDir,
                        onClick = { activeDirSheetTarget = SingleDirTarget.OUTPUT_DIR }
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
                        onClick = { showExtractionSheet = true }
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
                        trailingText = if (updateState is UpdateChecker.CheckResult.UpdateAvailable) {
                            stringResource(R.string.settings_open_release)
                        } else {
                            null
                        },
                        onClick = {
                            val current = updateState
                            if (current is UpdateChecker.CheckResult.UpdateAvailable) {
                                openUrl(current.releaseUrl)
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
                        onClick = { showAboutSheet = true }
                    )
                }
            }

            // Isolated destructive action card
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.22f))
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
    }

    // BottomSheet 1: Language Picker
    if (showColorPickerSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val initialSeed = settings.customAccentArgb?.let { Color(it or 0xFF000000.toInt()) }
            ?: TerracottaLightAccent
        val initialHsl = remember(initialSeed) { rgbToHsl(initialSeed) }
        var hue by remember { mutableFloatStateOf(initialHsl[0]) }
        var saturation by remember { mutableFloatStateOf(initialHsl[1].coerceIn(0.25f, 1f)) }
        var hexInput by remember {
            mutableStateOf(formatHexRgb(initialSeed.toArgb()))
        }
        var hexError by remember { mutableStateOf(false) }
        val previewColor = hslToColor(hue, saturation, 0.48f)

        ModalBottomSheet(
            onDismissRequest = { showColorPickerSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp)
            ) {
                Text(
                    text = stringResource(R.string.settings_accent_custom_title),
                    style = MaterialTheme.typography.titleLarge
                )
                Spacer(Modifier.height(14.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(previewColor)
                                .border(1.5.dp, Color.White.copy(alpha = 0.45f), CircleShape)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = formatHexRgb(previewColor.toArgb()),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = stringResource(R.string.settings_accent_color),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = stringResource(R.string.settings_accent_hue),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    Color(0xFFFF3B30),
                                    Color(0xFFFFCC00),
                                    Color(0xFF34C759),
                                    Color(0xFF32ADE6),
                                    Color(0xFF5856D6),
                                    Color(0xFFFF2D55),
                                    Color(0xFFFF3B30)
                                )
                            )
                        )
                )
                Slider(
                    value = hue,
                    onValueChange = { next ->
                        hue = next
                        hexInput = formatHexRgb(hslToColor(hue, saturation, 0.48f).toArgb())
                        hexError = false
                    },
                    valueRange = 0f..360f
                )
                Text(
                    text = stringResource(R.string.settings_accent_saturation),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = saturation,
                    onValueChange = { next ->
                        saturation = next
                        hexInput = formatHexRgb(hslToColor(hue, saturation, 0.48f).toArgb())
                        hexError = false
                    },
                    valueRange = 0.25f..1f
                )
                OutlinedTextField(
                    value = hexInput,
                    onValueChange = { text ->
                        hexInput = text
                        val parsed = parseHexColorOrNull(text)
                        if (parsed != null) {
                            val parsedHsl = rgbToHsl(Color(parsed))
                            hue = parsedHsl[0]
                            saturation = parsedHsl[1].coerceIn(0.25f, 1f)
                            hexError = false
                        } else {
                            hexError = true
                        }
                    },
                    label = { Text(stringResource(R.string.settings_accent_hex_label)) },
                    isError = hexError,
                    supportingText = if (hexError) {
                        { Text(stringResource(R.string.settings_accent_hex_invalid)) }
                    } else null,
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            viewModel.updateSettings { it.copy(customAccentArgb = null) }
                            showColorPickerSheet = false
                        },
                        shape = CircleShape,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Text(stringResource(R.string.settings_accent_reset_default))
                    }
                    Button(
                        onClick = {
                            val chosen = parseHexColorOrNull(hexInput) ?: previewColor.toArgb()
                            viewModel.updateSettings { it.copy(customAccentArgb = chosen) }
                            showColorPickerSheet = false
                        },
                        enabled = !hexError,
                        shape = CircleShape,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Text(stringResource(R.string.settings_accent_apply))
                    }
                }
            }
        }
    }

    // BottomSheet 1: Language Picker
    if (showLanguageSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showLanguageSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            val languages = listOf(
                AppLanguage.SYSTEM to stringResource(R.string.settings_lang_system),
                AppLanguage.ZH_CN to stringResource(R.string.settings_lang_zh_cn),
                AppLanguage.ZH_TW to stringResource(R.string.settings_lang_zh_tw),
                AppLanguage.EN_US to stringResource(R.string.settings_lang_en),
                AppLanguage.JA_JP to stringResource(R.string.settings_lang_ja)
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp)
            ) {
                Text(
                    text = stringResource(R.string.settings_language),
                    style = MaterialTheme.typography.titleLarge
                )
                Spacer(Modifier.height(12.dp))
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f)
                ) {
                    Column {
                        languages.forEachIndexed { idx, (lang, label) ->
                            val selected = settings.language == lang
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 52.dp)
                                    .clickable {
                                        viewModel.updateSettings { it.copy(language = lang) }
                                        showLanguageSheet = false
                                    }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            if (idx < languages.lastIndex) {
                                SettingsGroupDivider()
                            }
                        }
                    }
                }
            }
        }
    }

    // BottomSheet 2: Scan Directories Manager
    if (showScanDirsSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showScanDirsSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp)
            ) {
                Text(
                    text = stringResource(R.string.settings_manage_dirs_title),
                    style = MaterialTheme.typography.titleLarge
                )
                Spacer(Modifier.height(12.dp))
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f)
                ) {
                    Column(modifier = Modifier.padding(vertical = 4.dp)) {
                        settings.scanDirectories.forEachIndexed { idx, dir ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 50.dp)
                                    .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = dir,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                if (settings.scanDirectories.size > 1) {
                                    IconButton(
                                        onClick = {
                                            viewModel.updateSettings {
                                                it.copy(scanDirectories = it.scanDirectories.filterNot { d -> d == dir })
                                            }
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                            if (idx < settings.scanDirectories.lastIndex) {
                                SettingsGroupDivider()
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            editingPathTarget = PathEditTarget.ADD_SCAN_DIR
                            editingPathText = ""
                        },
                        shape = CircleShape,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.settings_add_manual_path))
                    }
                    Button(
                        onClick = { addScanDirPicker.launch(null) },
                        shape = CircleShape,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.settings_add_scan_dir))
                    }
                }
            }
        }
    }

    val singleDirTarget = activeDirSheetTarget
    if (singleDirTarget != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val isManaged = singleDirTarget == SingleDirTarget.MANAGED_DIR
        var showPathOptions by remember(singleDirTarget) { mutableStateOf(!isManaged) }
        val currentPath = when (singleDirTarget) {
            SingleDirTarget.MANAGED_DIR -> settings.managedLibraryDir
            SingleDirTarget.OUTPUT_DIR -> settings.outputDir
        }
        ModalBottomSheet(
            onDismissRequest = { activeDirSheetTarget = null },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp)
            ) {
                Text(
                    text = when (singleDirTarget) {
                        SingleDirTarget.MANAGED_DIR -> stringResource(R.string.settings_managed_dir)
                        SingleDirTarget.OUTPUT_DIR -> stringResource(R.string.settings_output_dir)
                    },
                    style = MaterialTheme.typography.titleLarge
                )
                Spacer(Modifier.height(8.dp))
                if (isManaged) {
                    Text(
                        text = stringResource(R.string.managed_purpose),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(16.dp))
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(managedUsage, style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = currentPath,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    FilledTonalButton(
                        onClick = {
                            if (!StorageAccess.openFolder(context, currentPath)) {
                                viewModel.showMessage(context.getString(R.string.managed_open_unavailable))
                            }
                        }
                    ) {
                        Text(stringResource(R.string.managed_open))
                    }
                    OutlinedButton(
                        onClick = { showClearManagedDialog = true },
                        enabled = !managedBusy && (managedStats?.count ?: 0) > 0
                    ) {
                        Text(stringResource(R.string.managed_clear))
                    }
                    Spacer(Modifier.height(8.dp))
                    TextButton(
                        onClick = { showPathOptions = !showPathOptions },
                        enabled = !managedBusy
                    ) {
                        Text(stringResource(R.string.managed_change))
                    }
                } else {
                    Text(
                        text = currentPath,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(16.dp))
                }
                if (showPathOptions) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                editingPathTarget = when (singleDirTarget) {
                                    SingleDirTarget.MANAGED_DIR -> PathEditTarget.MANAGED_DIR
                                    SingleDirTarget.OUTPUT_DIR -> PathEditTarget.OUTPUT_DIR
                                }
                                editingPathText = currentPath
                                activeDirSheetTarget = null
                            },
                            enabled = !isManaged || !managedBusy,
                            shape = CircleShape,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.settings_edit_path))
                        }
                        Button(
                            onClick = {
                                when (singleDirTarget) {
                                    SingleDirTarget.MANAGED_DIR -> managedDirPicker.launch(null)
                                    SingleDirTarget.OUTPUT_DIR -> outputDirPicker.launch(null)
                                }
                                activeDirSheetTarget = null
                            },
                            enabled = !isManaged || !managedBusy,
                            shape = CircleShape,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Icon(Icons.Rounded.FolderCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.settings_pick_folder))
                        }
                    }
                }
                if (isManaged && currentPath != AppSettings.defaultManagedLibraryDir()) {
                    TextButton(
                        enabled = !managedBusy,
                        onClick = {
                            activeDirSheetTarget = null
                            viewModel.requestManagedDirectoryChange(AppSettings.defaultManagedLibraryDir())
                        }
                    ) {
                        Text(stringResource(R.string.managed_restore))
                    }
                }
            }
        }
    }

    // BottomSheet 4: Full Extraction Options (100% Desktop Parity)
    if (showExtractionSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showExtractionSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            AdvancedExtractionSheetContent(
                settings = settings,
                onUpdate = { viewModel.updateSettings(it) }
            )
        }
    }

    // BottomSheet 5: About & Open Source Libraries
    if (showAboutSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showAboutSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            AboutSheetContent(onOpenUrl = { openUrl(it) })
        }
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text(stringResource(R.string.settings_reset_confirm_title)) },
            text = { Text(stringResource(R.string.settings_reset_confirm_desc)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.resetSettings()
                        showResetDialog = false
                    }
                ) {
                    Text(
                        text = stringResource(R.string.action_confirm),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (showClearManagedDialog) {
        AlertDialog(
            onDismissRequest = { showClearManagedDialog = false },
            title = { Text(stringResource(R.string.managed_clear)) },
            text = { Text(stringResource(R.string.managed_clear_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    showClearManagedDialog = false
                    activeDirSheetTarget = null
                    viewModel.clearManagedLibrary()
                }) {
                    Text(stringResource(R.string.managed_clear))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearManagedDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    managedDirectoryChange?.let { change ->
        AlertDialog(
            onDismissRequest = viewModel::cancelManagedDirectoryChange,
            title = { Text(stringResource(R.string.managed_change)) },
            text = { Text(stringResource(R.string.managed_migrate_confirm, change.target)) },
            confirmButton = {
                TextButton(onClick = { viewModel.confirmManagedDirectoryChange(migrate = true) }) {
                    Text(stringResource(R.string.managed_migrate))
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::cancelManagedDirectoryChange) {
                    Text(stringResource(R.string.action_cancel))
                }
                TextButton(onClick = { viewModel.confirmManagedDirectoryChange(migrate = false) }) {
                    Text(stringResource(R.string.managed_switch_only))
                }
            }
        )
    }

    val target = editingPathTarget
    if (target != null) {
        AlertDialog(
            onDismissRequest = { editingPathTarget = null },
            title = {
                Text(
                    text = when (target) {
                        PathEditTarget.MANAGED_DIR -> stringResource(R.string.settings_managed_dir)
                        PathEditTarget.OUTPUT_DIR -> stringResource(R.string.settings_output_dir)
                        PathEditTarget.ADD_SCAN_DIR -> stringResource(R.string.settings_manual_path_title)
                    }
                )
            },
            text = {
                OutlinedTextField(
                    value = editingPathText,
                    onValueChange = { editingPathText = it },
                    placeholder = if (target == PathEditTarget.ADD_SCAN_DIR) {
                        { Text(stringResource(R.string.settings_manual_path_hint)) }
                    } else {
                        null
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val cleaned = editingPathText.trim().trimEnd('/')
                        when (target) {
                            PathEditTarget.MANAGED_DIR -> viewModel.requestManagedDirectoryChange(editingPathText)
                            PathEditTarget.OUTPUT_DIR -> if (cleaned.isNotEmpty()) {
                                viewModel.updateSettings { it.copy(outputDir = cleaned) }
                            }
                            PathEditTarget.ADD_SCAN_DIR -> if (cleaned.isNotEmpty()) {
                                viewModel.updateSettings {
                                    it.copy(scanDirectories = (it.scanDirectories + cleaned).distinct())
                                }
                            }
                        }
                        editingPathTarget = null
                    }
                ) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { editingPathTarget = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AdvancedExtractionSheetContent(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 26.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = stringResource(R.string.settings_advanced_extraction),
            style = MaterialTheme.typography.titleLarge
        )

        // Sub-group 1: File Filtering
        Column {
            Text(
                text = stringResource(R.string.settings_filter_group_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val modes = listOf(
                    ExtractFilterMode.ALL to R.string.settings_filter_all,
                    ExtractFilterMode.MEDIA to R.string.settings_filter_media,
                    ExtractFilterMode.ONLY_EXTS to R.string.settings_filter_only_exts,
                    ExtractFilterMode.IGNORE_EXTS to R.string.settings_filter_ignore_exts
                )
                modes.forEach { (mode, labelRes) ->
                    FilterChip(
                        selected = settings.filterMode == mode,
                        onClick = { onUpdate { it.copy(filterMode = mode) } },
                        label = { Text(stringResource(labelRes)) }
                    )
                }
            }
            if (settings.filterMode == ExtractFilterMode.ONLY_EXTS ||
                settings.filterMode == ExtractFilterMode.IGNORE_EXTS
            ) {
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = settings.filterExts,
                    onValueChange = { value -> onUpdate { it.copy(filterExts = value) } },
                    label = { Text(stringResource(R.string.settings_filter_exts_label)) },
                    placeholder = { Text(stringResource(R.string.settings_filter_exts_hint)) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Sub-group 2: TEX Conversion
        Column {
            Text(
                text = stringResource(R.string.settings_tex_group_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f)
            ) {
                Column {
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_no_tex_convert),
                        subtitle = stringResource(R.string.settings_no_tex_convert_desc),
                        checked = settings.noTexConvert,
                        onCheckedChange = { checked -> onUpdate { it.copy(noTexConvert = checked) } }
                    )
                    SettingsGroupDivider()
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_keep_raw_tex),
                        subtitle = stringResource(R.string.settings_keep_raw_tex_desc),
                        checked = settings.keepRawTex,
                        enabled = !settings.noTexConvert,
                        onCheckedChange = { checked -> onUpdate { it.copy(keepRawTex = checked) } }
                    )
                    SettingsGroupDivider()
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_write_tex_json),
                        subtitle = stringResource(R.string.settings_write_tex_json_desc),
                        checked = settings.writeTexJson,
                        enabled = !settings.noTexConvert,
                        onCheckedChange = { checked -> onUpdate { it.copy(writeTexJson = checked) } }
                    )
                }
            }
        }

        // Sub-group 3: Output & Folder Behavior
        Column {
            Text(
                text = stringResource(R.string.settings_folder_group_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f)
            ) {
                Column {
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_use_project_name),
                        subtitle = stringResource(R.string.settings_use_project_name_desc),
                        checked = settings.useProjectName,
                        enabled = settings.createFolderPerWallpaper,
                        onCheckedChange = { checked -> onUpdate { it.copy(useProjectName = checked) } }
                    )
                    SettingsGroupDivider()
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_ignore_dir_structure),
                        subtitle = stringResource(R.string.settings_ignore_dir_structure_desc),
                        checked = settings.ignoreDirStructure,
                        onCheckedChange = { checked -> onUpdate { it.copy(ignoreDirStructure = checked) } }
                    )
                    SettingsGroupDivider()
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_overwrite),
                        subtitle = stringResource(R.string.settings_overwrite_desc),
                        checked = settings.overwriteFiles,
                        onCheckedChange = { checked -> onUpdate { it.copy(overwriteFiles = checked) } }
                    )
                }
            }
        }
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

private data class OpenSourceLibrary(
    val name: String,
    val license: String,
    val copyright: String,
    val url: String
)

private val OPEN_SOURCE_LIBRARIES = listOf(
    OpenSourceLibrary(
        name = "AndroidLiquidGlass (Backdrop)",
        license = "Apache-2.0",
        copyright = "Copyright 2025 Kyant",
        url = "https://github.com/Kyant0/AndroidLiquidGlass"
    ),
    OpenSourceLibrary(
        name = "Capsule / Shapes",
        license = "Apache-2.0",
        copyright = "Copyright Kyant",
        url = "https://github.com/Kyant0/Capsule"
    ),
    OpenSourceLibrary(
        name = "RePKG",
        license = "MIT",
        copyright = "Copyright notscuffed",
        url = "https://github.com/notscuffed/repkg"
    ),
    OpenSourceLibrary(
        name = "libsu",
        license = "Apache-2.0",
        copyright = "Copyright topjohnwu",
        url = "https://github.com/topjohnwu/libsu"
    ),
    OpenSourceLibrary(
        name = "Coil",
        license = "Apache-2.0",
        copyright = "Copyright Coil Contributors",
        url = "https://github.com/coil-kt/coil"
    ),
    OpenSourceLibrary(
        name = "Jetpack Compose & AndroidX",
        license = "Apache-2.0",
        copyright = "Copyright The Android Open Source Project",
        url = "https://github.com/androidx/androidx"
    ),
    OpenSourceLibrary(
        name = "image-rs",
        license = "MIT / Apache-2.0",
        copyright = "Copyright image-rs Contributors",
        url = "https://github.com/image-rs/image"
    ),
    OpenSourceLibrary(
        name = "lz4_flex",
        license = "MIT",
        copyright = "Copyright PSeitz",
        url = "https://github.com/PSeitz/lz4_flex"
    ),
    OpenSourceLibrary(
        name = "texture2ddecoder",
        license = "MIT",
        copyright = "Copyright K0lb3",
        url = "https://github.com/K0lb3/texture2ddecoder"
    ),
    OpenSourceLibrary(
        name = "jni-rs",
        license = "MIT / Apache-2.0",
        copyright = "Copyright jni-rs Contributors",
        url = "https://github.com/jni-rs/jni-rs"
    )
)

@Composable
private fun AboutSheetContent(onOpenUrl: (String) -> Unit) {
    val context = LocalContext.current
    val appIconBitmap = remember(context) {
        runCatching {
            context.applicationInfo.loadIcon(context.packageManager)
                .toBitmap(width = 192, height = 192)
                .asImageBitmap()
        }.getOrNull()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(top = 4.dp, bottom = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // App Icon + Name + Version + Description
        if (appIconBitmap != null) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shadowElevation = 2.dp
            ) {
                Image(
                    bitmap = appIconBitmap,
                    contentDescription = stringResource(R.string.app_name),
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(22.dp))
                )
            }
            Spacer(Modifier.height(12.dp))
        }

        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(6.dp))
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
        ) {
            Text(
                text = "${stringResource(R.string.settings_about_version_label)} v${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.settings_about_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        )

        Spacer(Modifier.height(18.dp))

        // Project Repository section
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.settings_about_repo_section),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 6.dp, bottom = 8.dp)
            )
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth()
            ) {
                SettingsNavRow(
                    icon = Icons.Rounded.Code,
                    title = stringResource(R.string.settings_open_repo),
                    subtitle = "github.com/naiheeeee/repkg-gui · MIT · Copyright (c) 2025 NaiHe",
                    onClick = { onOpenUrl(UpdateChecker.REPO_URL) }
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        // Open Source Libraries section
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.settings_about_oss_section),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 6.dp, bottom = 8.dp)
            )
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.5f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    OPEN_SOURCE_LIBRARIES.forEachIndexed { idx, lib ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 58.dp)
                                .clickable { onOpenUrl(lib.url) }
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = lib.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                                    ) {
                                        Text(
                                            text = lib.license,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = lib.copyright,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        if (idx < OPEN_SOURCE_LIBRARIES.lastIndex) {
                            SettingsGroupDivider()
                        }
                    }
                }
            }
        }
    }
}

private enum class SingleDirTarget {
    MANAGED_DIR,
    OUTPUT_DIR
}

private enum class PathEditTarget {
    MANAGED_DIR,
    OUTPUT_DIR,
    ADD_SCAN_DIR
}
