package com.naihe.repkggui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import com.naihe.repkggui.service.ExtractionNotifications
import com.naihe.repkggui.service.ExtractionState
import com.naihe.repkggui.service.LibraryImportState
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BadParcelableException
import android.os.Build
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.naihe.repkggui.core.AppLanguage
import com.naihe.repkggui.core.AppPermissions
import com.naihe.repkggui.core.ExtractedRecordAvailability
import com.naihe.repkggui.core.RuntimePermissionAction
import com.naihe.repkggui.core.StorageAccess
import com.naihe.repkggui.ui.MainViewModel
import com.naihe.repkggui.ui.components.FloatingExtractionPill
import com.naihe.repkggui.ui.components.FloatingImportPill
import com.naihe.repkggui.ui.dock.DockDestination
import com.naihe.repkggui.ui.dock.LiquidGlassDock
import com.naihe.repkggui.ui.dock.LiquidGlassFloatingButton
import com.naihe.repkggui.ui.dock.LiquidGlassNotificationPill
import com.naihe.repkggui.ui.extract.ExtractScreen
import com.naihe.repkggui.ui.library.LibraryScreen
import com.naihe.repkggui.ui.library.WallpaperDetailOverlay
import com.naihe.repkggui.ui.library.WallpaperDetailSession
import com.naihe.repkggui.ui.library.WallpaperLaunchOrigin
import com.naihe.repkggui.ui.library.markDetailSessionClosing
import com.naihe.repkggui.ui.library.openOrReopenDetailSession
import com.naihe.repkggui.ui.library.removeDetailSession
import com.naihe.repkggui.ui.settings.FirstRunPermissionsSheet
import com.naihe.repkggui.ui.settings.SettingsPage
import com.naihe.repkggui.ui.settings.SettingsScreen
import com.naihe.repkggui.ui.theme.LocalIsDarkTheme
import com.naihe.repkggui.ui.theme.RePkgTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {
    private val viewModel: MainViewModel by viewModels()

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshPermissions()
    }

    private val mediaPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshPermissions()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            val liveAccentPreviewArgb by viewModel.liveAccentPreviewArgb.collectAsStateWithLifecycle()
            val isLivePreview = liveAccentPreviewArgb != null

            LaunchedEffect(settings.language) {
                applyAppLocale(settings.language)
            }

            RePkgTheme(
                themeMode = settings.themeMode,
                customAccentArgb = liveAccentPreviewArgb ?: settings.customAccentArgb,
                useDynamicColor = !isLivePreview && settings.useDynamicColor,
                amoledDark = settings.amoledDark,
                animateTransitions = !isLivePreview
            ) {
                val isDark = LocalIsDarkTheme.current
                LaunchedEffect(isDark) {
                    enableEdgeToEdge(
                        statusBarStyle = if (isDark) {
                            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                        } else {
                            SystemBarStyle.light(
                                android.graphics.Color.TRANSPARENT,
                                android.graphics.Color.TRANSPARENT
                            )
                        },
                        navigationBarStyle = if (isDark) {
                            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                        } else {
                            SystemBarStyle.light(
                                android.graphics.Color.TRANSPARENT,
                                android.graphics.Color.TRANSPARENT
                            )
                        }
                    )
                }

                RePkgAppScaffold(
                    viewModel = viewModel,
                    onEnsureNotificationPermission = { ensureNotificationPermission() },
                    onRequestNotificationPermission = { fromOnboarding ->
                        requestNotificationPermissionFromUi(fromOnboarding)
                    },
                    onRequestMediaPermission = { fromOnboarding ->
                        requestMediaPermissionFromUi(fromOnboarding)
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        ExtractionNotifications.clearFinishedIfIdle(this)
        viewModel.refreshPermissions()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        ExtractionNotifications.clearFinishedIfIdle(this)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        @Suppress("DEPRECATION")
        val uris = try {
            val streams: List<*> = when (intent.action) {
                Intent.ACTION_VIEW -> listOf(intent.data)
                Intent.ACTION_SEND -> listOf(
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                    } else {
                        intent.extras?.get(Intent.EXTRA_STREAM)
                    }
                )
                Intent.ACTION_SEND_MULTIPLE -> {
                    val values = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                    } else {
                        intent.extras?.get(Intent.EXTRA_STREAM)
                    }
                    values as? List<*> ?: emptyList<Uri>()
                }
                else -> emptyList<Uri>()
            }
            streams.asSequence().take(StorageAccess.MAX_INCOMING_BATCH)
                .filterIsInstance<Uri>().filter { it.scheme == "content" }.toList()
        } catch (_: BadParcelableException) {
            return
        } catch (_: ClassCastException) {
            return
        } catch (_: RuntimeException) {
            return
        }
        if (uris.isNotEmpty()) {
            viewModel.addUrisToQueue(uris, switchToExtractTab = true)
        }
    }

    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                viewModel.markNotificationPermissionRequested()
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun requestNotificationPermissionFromUi(fromOnboarding: Boolean) {
        val snapshot = AppPermissions.snapshot(this)
        val runtimeGranted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        val shouldShowRationale = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ActivityCompat.shouldShowRequestPermissionRationale(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            )
        } else {
            false
        }
        val action = AppPermissions.resolveNotificationAction(
            sdkInt = Build.VERSION.SDK_INT,
            granted = snapshot.notificationsGranted || runtimeGranted,
            previouslyRequested = viewModel.notificationPermissionPreviouslyRequested.value,
            shouldShowRationale = shouldShowRationale
        )
        when {
            action == RuntimePermissionAction.REQUEST_RUNTIME &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                viewModel.markNotificationPermissionRequested(fromOnboarding = fromOnboarding)
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            else -> {
                if (fromOnboarding) {
                    viewModel.markNotificationPermissionRequested(fromOnboarding = true)
                }
                if (!AppPermissions.openNotificationSettings(this)) {
                    viewModel.showMessage(getString(R.string.perm_open_settings_failed))
                }
            }
        }
    }

    private fun requestMediaPermissionFromUi(fromOnboarding: Boolean) {
        val state = AppPermissions.mediaAccessState(this)
        val permissions = AppPermissions.mediaPermissionsForSdk(Build.VERSION.SDK_INT)
        val shouldShowRationale = permissions.any { permission ->
            ActivityCompat.shouldShowRequestPermissionRationale(this, permission)
        }
        val action = AppPermissions.resolveMediaAction(
            state = state,
            previouslyRequested = viewModel.mediaPermissionPreviouslyRequested.value,
            shouldShowRationale = shouldShowRationale
        )
        when (action) {
            RuntimePermissionAction.REQUEST_RUNTIME -> {
                viewModel.markMediaPermissionRequested(fromOnboarding = fromOnboarding)
                mediaPermissionLauncher.launch(permissions)
            }
            RuntimePermissionAction.OPEN_SYSTEM_SETTINGS -> {
                if (fromOnboarding) {
                    viewModel.markMediaPermissionRequested(fromOnboarding = true)
                }
                if (!AppPermissions.openAppDetailsSettings(this)) {
                    viewModel.showMessage(getString(R.string.perm_open_settings_failed))
                }
            }
        }
    }

    private fun applyAppLocale(language: AppLanguage) {
        val target = if (language == AppLanguage.SYSTEM) {
            LocaleListCompat.getEmptyLocaleList()
        } else {
            LocaleListCompat.forLanguageTags(language.localeTag)
        }
        val current = AppCompatDelegate.getApplicationLocales()
        if (current.toLanguageTags() != target.toLanguageTags()) {
            AppCompatDelegate.setApplicationLocales(target)
        }
    }
}

private data class TopNoticeBanner(
    val id: Long,
    val message: String,
    val isError: Boolean = false
)

private sealed interface ExtractionSlot {
    data class Start(val count: Int) : ExtractionSlot
    data class Progress(val state: ExtractionState, val startCount: Int) : ExtractionSlot
}

@Composable
private fun RePkgAppScaffold(
    viewModel: MainViewModel,
    onEnsureNotificationPermission: () -> Unit,
    onRequestNotificationPermission: (fromOnboarding: Boolean) -> Unit,
    onRequestMediaPermission: (fromOnboarding: Boolean) -> Unit
) {
    val context = LocalContext.current
    val openFolderUnavailable = stringResource(R.string.extract_no_app_for_folder)
    val extractedFolderMissing = stringResource(R.string.detail_extracted_folder_missing)
    val extractedFolderUnavailable = stringResource(R.string.detail_extracted_folder_unavailable)
    val shareZipFailed = stringResource(R.string.extract_share_zip_failed)
    val pathCopiedMessage = stringResource(R.string.detail_path_copied)
    val openPermSettingsFailed = stringResource(R.string.perm_open_settings_failed)
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val showFirstRunPermissions by viewModel.showFirstRunPermissions.collectAsStateWithLifecycle()
    val notificationAttemptedInOnboarding by viewModel.notificationAttemptedInOnboarding.collectAsStateWithLifecycle()
    val mediaAttemptedInOnboarding by viewModel.mediaAttemptedInOnboarding.collectAsStateWithLifecycle()
    val allWallpapers by viewModel.allWallpapers.collectAsStateWithLifecycle()
    val isScanningLibrary by viewModel.isScanningLibrary.collectAsStateWithLifecycle()
    val extractionState by viewModel.extractionState.collectAsStateWithLifecycle()
    val libraryImportState by viewModel.libraryImportState.collectAsStateWithLifecycle()
    val extractedRecords by viewModel.extractedRecords.collectAsStateWithLifecycle()
    val managedStorageBusy by viewModel.managedStorageBusy.collectAsStateWithLifecycle()
    val queue by viewModel.extractQueue.collectAsStateWithLifecycle()
    val showStartPill = selectedTab == 1 && queue.isNotEmpty() && !extractionState.isRunning
    val extractionSlot = when {
        extractionState.isRunning -> ExtractionSlot.Progress(extractionState, startCount = 0)
        extractionState.completed || extractionState.cancelled ->
            ExtractionSlot.Progress(extractionState, startCount = if (showStartPill) queue.size else 0)
        showStartPill -> ExtractionSlot.Start(queue.size)
        else -> null
    }
    var settingsPage by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    var isLibrarySelectionMode by remember { mutableStateOf(false) }
    val showDock = (selectedTab != 2 || settingsPage == null) && !(selectedTab == 0 && isLibrarySelectionMode)
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    var bottomChromeHeight by remember { mutableStateOf(0.dp) }
    var floatingPillsHeight by remember { mutableStateOf(0.dp) }
    val navBarsBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomInset = navBarsBottom + bottomChromeHeight + 12.dp
    val pillsBottomInset = navBarsBottom + floatingPillsHeight + 14.dp
    var nextNoticeId by remember { mutableLongStateOf(1L) }
    var activeNotice by remember { mutableStateOf<TopNoticeBanner?>(null) }

    fun postTopNotice(message: String, isError: Boolean = false) {
        if (message.isBlank()) return
        activeNotice = TopNoticeBanner(id = nextNoticeId++, message = message, isError = isError)
    }

    val backgroundColor = MaterialTheme.colorScheme.background
    val latestBackgroundColor by rememberUpdatedState(backgroundColor)
    val backdrop = rememberLayerBackdrop {
        drawRect(latestBackgroundColor)
        drawContent()
    }
    val detailNoticeBackdrop = rememberLayerBackdrop {
        drawRect(latestBackgroundColor)
        drawContent()
    }
    val coroutineScope = rememberCoroutineScope()
    fun openExtractedFolder(dirPath: String) {
        coroutineScope.launch {
            val availability = withContext(Dispatchers.IO) {
                viewModel.checkExtractedDirectoryAvailability(dirPath)
            }
            when (availability) {
                ExtractedRecordAvailability.VALID -> {
                    if (!StorageAccess.openFolder(context, dirPath)) {
                        postTopNotice(openFolderUnavailable, isError = true)
                    }
                }
                ExtractedRecordAvailability.UNAVAILABLE -> postTopNotice(extractedFolderUnavailable, isError = true)
                ExtractedRecordAvailability.MISSING -> {
                    viewModel.refreshExtractedRecords()
                    postTopNotice(extractedFolderMissing, isError = true)
                }
            }
        }
    }
    var isPreparingShareZip by remember { mutableStateOf(false) }
    var nextDetailSessionId by remember { mutableLongStateOf(1L) }
    var detailSessions by remember { mutableStateOf<List<WallpaperDetailSession<WallpaperLaunchOrigin>>>(emptyList()) }
    val hasOpenDetail = detailSessions.any { it.isOpen }
    val hiddenWallpaperIds = remember(detailSessions) {
        detailSessions.mapTo(HashSet()) { it.origin.item.id }
    }
    val openWallpaperId = detailSessions.lastOrNull { it.isOpen }?.origin?.item?.id

    LaunchedEffect(selectedTab) {
        if (selectedTab != 0) {
            isLibrarySelectionMode = false
            if (detailSessions.any { it.isOpen }) {
                detailSessions = detailSessions.map { if (it.isOpen) it.copy(isOpen = false) else it }
            }
        }
    }

    LaunchedEffect(allWallpapers, isScanningLibrary) {
        if (detailSessions.isEmpty() || isScanningLibrary) return@LaunchedEffect
        val byId = allWallpapers.associateBy { it.id }
        val byFingerprint = allWallpapers
            .filter { !it.contentFingerprint.isNullOrBlank() }
            .associateBy { it.contentFingerprint!! }
        var changed = false
        val synced = detailSessions.map { session ->
            val current = session.origin.item
            val updated = byId[current.id]
                ?: current.contentFingerprint?.takeIf { it.isNotBlank() }?.let { byFingerprint[it] }
            when {
                updated != null && updated != current -> {
                    changed = true
                    session.copy(origin = session.origin.copy(item = updated))
                }
                updated == null && session.isOpen -> {
                    changed = true
                    session.copy(isOpen = false)
                }
                else -> session
            }
        }
        if (changed) {
            detailSessions = synced
        }
    }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { message ->
            postTopNotice(message, isError = false)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.libraryScanError.collect { error ->
            if (error != null) postTopNotice(error, isError = true)
        }
    }

    LaunchedEffect(activeNotice?.id) {
        val shown = activeNotice ?: return@LaunchedEffect
        delay(3200L)
        if (activeNotice?.id == shown.id) {
            activeNotice = null
        }
    }

    val destinations = listOf(
        DockDestination(
            icon = Icons.Rounded.PhotoLibrary,
            label = stringResource(R.string.tab_library)
        ),
        DockDestination(
            icon = Icons.Rounded.FolderZip,
            label = stringResource(R.string.tab_extract)
        ),
        DockDestination(
            icon = Icons.Rounded.Tune,
            label = stringResource(R.string.tab_settings)
        )
    )

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background
    ) { _ ->
        Box(modifier = Modifier.fillMaxSize()) {
            // Content layer captured by Kyant0/AndroidLiquidGlass for real-time refraction behind the Dock
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .layerBackdrop(backdrop)
                    .background(backgroundColor)
            ) {
                val tabShiftPx = with(density) { 14.dp.roundToPx() }
                AnimatedContent(
                    targetState = selectedTab,
                    transitionSpec = {
                        val direction = if (targetState >= initialState) 1 else -1
                        val slideSpec = spring<androidx.compose.ui.unit.IntOffset>(
                            dampingRatio = 0.94f,
                            stiffness = 560f
                        )
                        (slideInHorizontally(slideSpec) { direction * tabShiftPx } + fadeIn(tween(160)))
                            .togetherWith(
                                slideOutHorizontally(slideSpec) { -direction * tabShiftPx } + fadeOut(tween(120))
                            )
                    },
                    label = "main-tabs"
                ) { tab ->
                    when (tab) {
                        0 -> LibraryScreen(
                            viewModel = viewModel,
                            bottomInset = bottomInset,
                            pillsBottomInset = pillsBottomInset,
                            hiddenWallpaperIds = hiddenWallpaperIds,
                            openWallpaperId = openWallpaperId,
                            isSelectionMode = isLibrarySelectionMode,
                            onSelectionModeChange = { isLibrarySelectionMode = it },
                            onOpenWallpaperDetail = { item, bounds, liveBounds ->
                                detailSessions = openOrReopenDetailSession(
                                    sessions = detailSessions,
                                    itemId = item.id,
                                    origin = WallpaperLaunchOrigin(item, bounds, liveBounds),
                                    nextId = { nextDetailSessionId++ },
                                    idOf = { it.item.id }
                                )
                            },
                            onOpenExtractedFolder = ::openExtractedFolder,
                            onBeforeExtract = onEnsureNotificationPermission,
                            onBeforeImport = onEnsureNotificationPermission
                        )
                        1 -> ExtractScreen(
                            viewModel = viewModel,
                            bottomInset = bottomInset
                        )
                        else -> SettingsScreen(
                            viewModel = viewModel,
                            bottomInset = bottomInset,
                            page = settingsPage,
                            onNavigate = { settingsPage = it },
                            isActive = selectedTab == 2 && !hasOpenDetail,
                            onRequestNotificationPermission = { onRequestNotificationPermission(false) },
                            onRequestMediaPermission = { onRequestMediaPermission(false) }
                        )
                    }
                }
            }

            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .navigationBarsPadding()
                    .height(bottomChromeHeight + if (bottomChromeHeight > 0.dp) 16.dp else 0.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, backgroundColor.copy(alpha = 0.90f))
                        )
                    )
            )
            Column(
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                    .onSizeChanged { bottomChromeHeight = with(density) { it.height.toDp() } },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(
                    modifier = Modifier.onSizeChanged { floatingPillsHeight = with(density) { it.height.toDp() } },
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    val importPillSlideSpec = remember {
                        spring<androidx.compose.ui.unit.IntOffset>(dampingRatio = 0.88f, stiffness = 460f)
                    }
                    val importPillSizeSpec = remember {
                        spring<androidx.compose.ui.unit.IntSize>(dampingRatio = 0.92f, stiffness = 460f)
                    }
                    val importPillScaleSpec = remember {
                        spring<Float>(dampingRatio = 0.88f, stiffness = 460f)
                    }
                    var renderedImportState by remember { mutableStateOf<LibraryImportState?>(null) }
                    if (libraryImportState.hasActiveSession()) {
                        renderedImportState = libraryImportState
                    }
                    AnimatedVisibility(
                        visible = libraryImportState.hasActiveSession(),
                        enter = expandVertically(importPillSizeSpec, expandFrom = Alignment.Top) +
                            slideInVertically(importPillSlideSpec) { it / 3 } +
                            fadeIn(tween(150)) +
                            scaleIn(importPillScaleSpec, initialScale = 0.96f),
                        exit = shrinkVertically(importPillSizeSpec, shrinkTowards = Alignment.Top) +
                            slideOutVertically(importPillSlideSpec) { it / 3 } +
                            fadeOut(tween(120)) +
                            scaleOut(importPillScaleSpec, targetScale = 0.96f)
                    ) {
                        val activeImport = renderedImportState
                        if (activeImport != null) {
                            FloatingImportPill(
                                state = activeImport,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
                                backdrop = backdrop,
                                onCancel = { viewModel.cancelImport() },
                                onDismiss = { viewModel.dismissImportResult() },
                                onOpenFolder = { dirPath ->
                                    if (!StorageAccess.openFolder(context, dirPath)) {
                                        postTopNotice(openFolderUnavailable, isError = true)
                                    }
                                }
                            )
                        }
                    }
                    AnimatedContent(
                        targetState = extractionSlot,
                        contentKey = { it?.javaClass },
                        transitionSpec = {
                            val slotSlideSpec = spring<androidx.compose.ui.unit.IntOffset>(
                                dampingRatio = 0.88f,
                                stiffness = 460f
                            )
                            val slotScaleSpec = spring<Float>(dampingRatio = 0.88f, stiffness = 460f)
                            (slideInVertically(slotSlideSpec) { it / 3 } + fadeIn(tween(150)) + scaleIn(slotScaleSpec, initialScale = 0.96f))
                                .togetherWith(
                                    slideOutVertically(slotSlideSpec) { it / 3 } + fadeOut(tween(120)) + scaleOut(slotScaleSpec, targetScale = 0.96f)
                                )
                        },
                        contentAlignment = Alignment.BottomCenter,
                        label = "extraction-slot"
                    ) { slot ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            if (slot is ExtractionSlot.Progress) {
                                FloatingExtractionPill(
                                    state = slot.state,
                                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
                                    backdrop = backdrop,
                                    isPreparingShareZip = isPreparingShareZip,
                                    onCancel = { viewModel.cancelExtraction() },
                                    onDismiss = { viewModel.dismissExtractionResult() },
                                    onOpenFolder = ::openExtractedFolder,
                                    onShareZip = { outputDir, files ->
                                        if (isPreparingShareZip) return@FloatingExtractionPill
                                        isPreparingShareZip = true
                                        coroutineScope.launch {
                                            val zipFile = withContext(Dispatchers.IO) {
                                                StorageAccess.createZipArchive(
                                                    cacheRootDir = context.cacheDir,
                                                    baseOutputDir = outputDir,
                                                    filePaths = files
                                                )
                                            }
                                            isPreparingShareZip = false
                                            if (zipFile == null || !StorageAccess.shareZipArchive(context, zipFile)) {
                                                postTopNotice(shareZipFailed, isError = true)
                                            }
                                        }
                                    }
                                )
                            }
                            val startCount = when (slot) {
                                is ExtractionSlot.Start -> slot.count
                                is ExtractionSlot.Progress -> slot.startCount
                                null -> 0
                            }
                            if (startCount > 0) {
                                LiquidGlassFloatingButton(
                                    text = stringResource(R.string.extract_start_count_fmt, startCount),
                                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
                                    icon = Icons.Rounded.PlayArrow,
                                    backdrop = backdrop,
                                    enabled = showStartPill,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        onEnsureNotificationPermission()
                                        viewModel.startQueueExtraction()
                                    }
                                )
                            }
                        }
                    }
                }
                val dockSlideSpec = remember {
                    spring<androidx.compose.ui.unit.IntOffset>(dampingRatio = 0.88f, stiffness = 480f)
                }
                val dockSizeSpec = remember {
                    spring<androidx.compose.ui.unit.IntSize>(dampingRatio = 0.92f, stiffness = 480f)
                }
                AnimatedVisibility(
                    visible = showDock,
                    enter = expandVertically(dockSizeSpec, expandFrom = Alignment.Top) +
                        slideInVertically(dockSlideSpec) { it / 2 } +
                        fadeIn(tween(160)),
                    exit = shrinkVertically(dockSizeSpec, shrinkTowards = Alignment.Top) +
                        slideOutVertically(dockSlideSpec) { it / 2 } +
                        fadeOut(tween(130))
                ) {
                    LiquidGlassDock(
                        destinations = destinations,
                        selectedIndex = selectedTab,
                        onSelect = { viewModel.selectTab(it) },
                        backdrop = backdrop,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp)
                    )
                }
            }

            // Concurrent Hero Container Transform wallpaper detail overlays (closing cards fly home while new cards open)
            if (detailSessions.isNotEmpty()) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .then(if (hasOpenDetail) Modifier.layerBackdrop(detailNoticeBackdrop) else Modifier)
                ) {
                    detailSessions.forEach { session ->
                        key(session.id) {
                            WallpaperDetailOverlay(
                                origin = session.origin,
                                isOpen = session.isOpen,
                                extractedDir = viewModel.extractedRecordFor(session.origin.item, extractedRecords)?.outputDir,
                                isExtracting = extractionState.isRunning,
                                onCloseStarted = {
                                    detailSessions = markDetailSessionClosing(detailSessions, session.id)
                                },
                                onDismissFinished = {
                                    detailSessions = removeDetailSession(detailSessions, session.id)
                                },
                                onPathCopied = { postTopNotice(pathCopiedMessage) },
                                onOpenExtractedFolder = ::openExtractedFolder,
                                onExtract = { item ->
                                    onEnsureNotificationPermission()
                                    viewModel.extractWallpaper(item)
                                },
                                onDeleteManaged = { item ->
                                    viewModel.deleteManagedWallpaper(item)
                                },
                                isImportBusy = managedStorageBusy,
                                deleteSourceOnImport = settings.deleteSourceOnLibraryImport,
                                onImportToManaged = { item, deleteSource ->
                                    onEnsureNotificationPermission()
                                    viewModel.importLibraryWallpapers(
                                        listOf(item),
                                        deleteSourceAfterImport = deleteSource
                                    )
                                }
                            )
                        }
                    }
                }
            }

            // Top floating Liquid Glass in-app notification capsule (never obstructs bottom Dock/actions)
            val currentNotice = activeNotice
            val noticeSlideSpec = remember {
                spring<androidx.compose.ui.unit.IntOffset>(dampingRatio = 0.86f, stiffness = 480f)
            }
            AnimatedVisibility(
                visible = currentNotice != null,
                enter = slideInVertically(noticeSlideSpec, initialOffsetY = { -it }) + fadeIn(tween(150)),
                exit = slideOutVertically(noticeSlideSpec, targetOffsetY = { -it }) + fadeOut(tween(120)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 10.dp, start = 16.dp, end = 16.dp)
            ) {
                if (currentNotice != null) {
                    LiquidGlassNotificationPill(
                        message = currentNotice.message,
                        isError = currentNotice.isError,
                        backdrop = if (hasOpenDetail) detailNoticeBackdrop else backdrop,
                        dismissDescription = stringResource(R.string.notice_dismiss_cd),
                        onDismiss = { activeNotice = null }
                    )
                }
            }
        }
    }

    if (showFirstRunPermissions) {
        FirstRunPermissionsSheet(
            snapshot = permissions,
            notificationAttemptedInSession = notificationAttemptedInOnboarding,
            mediaAttemptedInSession = mediaAttemptedInOnboarding,
            onRefreshPermissions = viewModel::refreshPermissions,
            onRequestAllFilesAccess = {
                if (!AppPermissions.openAllFilesAccessSettings(context)) {
                    postTopNotice(openPermSettingsFailed, isError = true)
                }
            },
            onRequestMediaAccess = { onRequestMediaPermission(true) },
            onRequestNotifications = { onRequestNotificationPermission(true) },
            onRequestPromotedNotifications = {
                if (!AppPermissions.openPromotedNotificationSettings(context)) {
                    postTopNotice(openPermSettingsFailed, isError = true)
                }
            },
            onRequestInstallPackages = {
                if (!AppPermissions.openInstallUnknownAppsSettings(context)) {
                    postTopNotice(openPermSettingsFailed, isError = true)
                }
            },
            onComplete = viewModel::completePermissionOnboarding
        )
    }
}
