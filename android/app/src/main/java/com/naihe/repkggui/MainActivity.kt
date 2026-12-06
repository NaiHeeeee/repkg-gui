package com.naihe.repkggui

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
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.naihe.repkggui.core.AppLanguage
import com.naihe.repkggui.core.StorageAccess
import com.naihe.repkggui.ui.MainViewModel
import com.naihe.repkggui.ui.components.FloatingExtractionPill
import com.naihe.repkggui.ui.dock.DockDestination
import com.naihe.repkggui.ui.dock.LiquidGlassDock
import com.naihe.repkggui.ui.dock.LiquidGlassNotificationPill
import com.naihe.repkggui.ui.extract.ExtractScreen
import com.naihe.repkggui.ui.library.LibraryScreen
import com.naihe.repkggui.ui.library.WallpaperDetailOverlay
import com.naihe.repkggui.ui.library.WallpaperLaunchOrigin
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
    ) { /* extraction service still works regardless */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()

            LaunchedEffect(settings.language) {
                applyAppLocale(settings.language)
            }

            RePkgTheme(
                themeMode = settings.themeMode,
                customAccentArgb = settings.customAccentArgb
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
                    onEnsureNotificationPermission = { ensureNotificationPermission() }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshStoragePermission()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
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
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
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

@Composable
private fun RePkgAppScaffold(
    viewModel: MainViewModel,
    onEnsureNotificationPermission: () -> Unit
) {
    val context = LocalContext.current
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val extractionState by viewModel.extractionState.collectAsStateWithLifecycle()
    val showExtractionPill =
        extractionState.isRunning || extractionState.completed || extractionState.cancelled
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
    val coroutineScope = rememberCoroutineScope()
    var isPreparingShareZip by remember { mutableStateOf(false) }
    var activeDetailOrigin by remember { mutableStateOf<WallpaperLaunchOrigin?>(null) }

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
                Crossfade(targetState = selectedTab, label = "main-tabs") { tab ->
                    when (tab) {
                        0 -> LibraryScreen(
                            viewModel = viewModel,
                            extraBottomInset = if (showExtractionPill) 84.dp else 0.dp,
                            hiddenWallpaperId = activeDetailOrigin?.item?.id,
                            onOpenWallpaperDetail = { item, bounds, liveBounds ->
                                activeDetailOrigin = WallpaperLaunchOrigin(item, bounds, liveBounds)
                            },
                            onBeforeExtract = onEnsureNotificationPermission
                        )
                        1 -> ExtractScreen(
                            viewModel = viewModel,
                            hasGlobalExtractionPill = showExtractionPill,
                            onBeforeExtract = onEnsureNotificationPermission
                        )
                        else -> SettingsScreen(
                            viewModel = viewModel,
                            extraBottomInset = if (showExtractionPill) 84.dp else 0.dp
                        )
                    }
                }
            }

            // Soft bottom edge fade behind Dock so scrolling content glides cleanly without clashing with Dock icons
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(104.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                MaterialTheme.colorScheme.background.copy(alpha = 0.65f),
                                MaterialTheme.colorScheme.background.copy(alpha = 0.92f)
                            )
                        )
                    )
            )

            // Cross-tab floating extraction progress / completion capsule perched above the Dock
            AnimatedVisibility(
                visible = showExtractionPill,
                enter = slideInVertically(initialOffsetY = { it / 2 }) + fadeIn(),
                exit = slideOutVertically(targetOffsetY = { it / 2 }) + fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, bottom = 84.dp)
            ) {
                FloatingExtractionPill(
                    state = extractionState,
                    isPreparingShareZip = isPreparingShareZip,
                    onCancel = { viewModel.cancelExtraction() },
                    onDismiss = { viewModel.dismissExtractionResult() },
                    onOpenFolder = { dir ->
                        if (!StorageAccess.openFolder(context, dir)) {
                            postTopNotice(context.getString(R.string.extract_no_app_for_folder), isError = true)
                        }
                    },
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
                                postTopNotice(context.getString(R.string.extract_share_zip_failed), isError = true)
                            }
                        }
                    }
                )
            }

            // Floating minimalist pure-icon Liquid Glass Dock (236dp × 58dp)
            LiquidGlassDock(
                destinations = destinations,
                selectedIndex = selectedTab,
                onSelect = { viewModel.selectTab(it) },
                backdrop = backdrop,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 14.dp)
            )

            // Full-screen Hero Container Transform wallpaper detail overlay expanding from clicked card bounds
            val detailOrigin = activeDetailOrigin
            if (detailOrigin != null) {
                WallpaperDetailOverlay(
                    origin = detailOrigin,
                    isExtracting = extractionState.isRunning,
                    onDismissFinished = { activeDetailOrigin = null },
                    onExtract = { item ->
                        onEnsureNotificationPermission()
                        viewModel.extractWallpaper(item)
                    },
                    onDeleteManaged = { item ->
                        viewModel.deleteManagedWallpaper(item)
                    }
                )
            }

            // Top floating Liquid Glass in-app notification capsule (never obstructs bottom Dock/actions)
            val currentNotice = activeNotice
            AnimatedVisibility(
                visible = currentNotice != null,
                enter = slideInVertically(initialOffsetY = { -it }) + fadeIn(),
                exit = slideOutVertically(targetOffsetY = { -it }) + fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 10.dp, start = 16.dp, end = 16.dp)
            ) {
                if (currentNotice != null) {
                    LiquidGlassNotificationPill(
                        message = currentNotice.message,
                        isError = currentNotice.isError,
                        backdrop = backdrop,
                        dismissDescription = stringResource(R.string.notice_dismiss_cd),
                        onDismiss = { activeNotice = null }
                    )
                }
            }
        }
    }
}
