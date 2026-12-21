package com.naihe.repkggui.ui.library

import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.unit.sp
import com.naihe.repkggui.ui.theme.LocalIsDarkTheme
import com.naihe.repkggui.ui.components.IosNavigationBarHeight
import com.naihe.repkggui.ui.components.IosActionGroupTitleInset
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Deselect
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.naihe.repkggui.R
import com.naihe.repkggui.core.AgeRatingFilter
import com.naihe.repkggui.core.AppSettings
import com.naihe.repkggui.core.LibrarySortMode
import com.naihe.repkggui.core.SortDirection
import com.naihe.repkggui.core.StorageAccess
import com.naihe.repkggui.core.WallpaperItem
import com.naihe.repkggui.ui.MainViewModel
import com.naihe.repkggui.ui.components.AllFilesPermissionCard
import com.naihe.repkggui.ui.components.IosConfirmation
import com.naihe.repkggui.ui.components.IosLargeTitle
import com.naihe.repkggui.ui.components.IosNavigationBar
import com.naihe.repkggui.ui.components.IosSheet
import com.naihe.repkggui.ui.components.RootAccessHintCard
import com.naihe.repkggui.ui.components.easePredictiveBackProgress
import com.naihe.repkggui.ui.dock.LiquidGlassFloatingButton
import com.naihe.repkggui.ui.dock.LiquidGlassSegmentedSelector
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    viewModel: MainViewModel,
    bottomInset: Dp,
    pillsBottomInset: Dp = bottomInset,
    hiddenWallpaperIds: Set<String> = emptySet(),
    openWallpaperId: String? = null,
    isSelectionMode: Boolean = false,
    onSelectionModeChange: (Boolean) -> Unit = {},
    onSelectionBackProgressChange: (Float) -> Unit = {},
    onOpenWallpaperDetail: (WallpaperItem, Rect, () -> Rect?) -> Unit,
    onOpenExtractedFolder: (String) -> Unit,
    onBeforeExtract: () -> Unit,
    onBeforeImport: () -> Unit = {}
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val allWallpapers by viewModel.allWallpapers.collectAsStateWithLifecycle()
    val filteredWallpapers by viewModel.filteredWallpapers.collectAsStateWithLifecycle()
    val collections by viewModel.wallpaperCollections.entries.collectAsStateWithLifecycle()
    var collectionFilter by remember { mutableStateOf("all") }
    var tagFilter by remember { mutableStateOf("") }
    LaunchedEffect(allWallpapers) {
        if (tagFilter.isNotEmpty() && allWallpapers.none { tagFilter in it.tags }) tagFilter = ""
    }
    LaunchedEffect(collections) {
        if (collectionFilter.startsWith("group:") && collections.values.none { it.group == collectionFilter.substringAfter(':') }) collectionFilter = "all"
    }
    val wallpapers = remember(filteredWallpapers, collections, collectionFilter, tagFilter) {
        val matches = filteredWallpapers.filter { item ->
            val collection = collections[item.id]
            val inCollection = when {
                collectionFilter == "favorite" -> collection?.favorite == true
                collectionFilter == "recent" -> (collection?.recent ?: 0L) > 0L
                collectionFilter.startsWith("group:") -> collection?.group == collectionFilter.substringAfter(':')
                else -> true
            }
            inCollection && (tagFilter.isEmpty() || tagFilter in item.tags)
        }
        if (collectionFilter == "recent") matches.sortedByDescending { collections[it.id]?.recent ?: 0L } else matches
    }
    val extractedRecords by viewModel.extractedRecords.collectAsStateWithLifecycle()
    val isScanning by viewModel.isScanningLibrary.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val sortMode by viewModel.sortMode.collectAsStateWithLifecycle()
    val sortDirection by viewModel.sortDirection.collectAsStateWithLifecycle()
    val ratingFilter by viewModel.ageRatingFilter.collectAsStateWithLifecycle()
    val hasAllFiles by viewModel.hasAllFilesAccess.collectAsStateWithLifecycle()
    val blockedRootPaths by viewModel.blockedRootPaths.collectAsStateWithLifecycle()
    val rootAuthFailed by viewModel.rootAuthFailed.collectAsStateWithLifecycle()
    val extractionState by viewModel.extractionState.collectAsStateWithLifecycle()
    val managedBusy by viewModel.managedStorageBusy.collectAsStateWithLifecycle()

    var isPullRefreshing by remember { mutableStateOf(false) }
    val pullRefreshScope = rememberCoroutineScope()

    var showFilterSheet by remember { mutableStateOf(false) }
    var pendingExtractItem by remember { mutableStateOf<WallpaperItem?>(null) }
    var pendingBatchExtractItems by remember { mutableStateOf<List<WallpaperItem>?>(null) }
    var pendingBatchImportItems by remember { mutableStateOf<List<WallpaperItem>?>(null) }

    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val selectionBackProgress = remember { Animatable(0f, visibilityThreshold = 0.001f) }
    val latestOnSelectionModeChange by rememberUpdatedState(onSelectionModeChange)
    val latestOnSelectionBackProgressChange by rememberUpdatedState(onSelectionBackProgressChange)
    val latestIsSelectionMode by rememberUpdatedState(isSelectionMode)
    val visibleUnmanagedIds = remember(wallpapers) {
        wallpapers.asSequence().map { it.id }.toCollection(LinkedHashSet())
    }
    val allVisibleUnmanagedSelected = visibleUnmanagedIds.isNotEmpty() &&
        visibleUnmanagedIds.all { it in selectedIds }
    val showDeselectAction = allVisibleUnmanagedSelected ||
        (visibleUnmanagedIds.isEmpty() && selectedIds.isNotEmpty())

    fun exitSelectionMode() {
        pendingBatchImportItems = null
        selectedIds = emptySet()
        latestOnSelectionModeChange(false)
    }

    LaunchedEffect(isSelectionMode) {
        if (!isSelectionMode) {
            selectedIds = emptySet()
            pendingBatchImportItems = null
            selectionBackProgress.snapTo(0f)
            latestOnSelectionBackProgressChange(0f)
        }
    }
    LaunchedEffect(selectionBackProgress) {
        snapshotFlow { selectionBackProgress.value }.collect { value ->
            latestOnSelectionBackProgressChange(value)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            latestOnSelectionBackProgressChange(0f)
            latestOnSelectionModeChange(false)
        }
    }
    LaunchedEffect(allWallpapers) {
        if (selectedIds.isNotEmpty() || isSelectionMode) {
            val validIds = allWallpapers.asSequence().map { it.id }.toHashSet()
            val pruned = selectedIds.filterTo(LinkedHashSet()) { it in validIds }
            if (pruned.size != selectedIds.size) {
                selectedIds = pruned
            }
            if (isSelectionMode && validIds.isEmpty()) {
                exitSelectionMode()
            }
        }
    }
    PredictiveBackHandler(enabled = isSelectionMode) { backEvents ->
        try {
            backEvents.collect { event ->
                selectionBackProgress.snapTo(event.progress.coerceIn(0f, 1f))
            }
            exitSelectionMode()
        } catch (_: CancellationException) {
            if (latestIsSelectionMode) {
                pullRefreshScope.launch {
                    selectionBackProgress.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(dampingRatio = 0.86f, stiffness = 460f)
                    )
                }
            }
        }
    }

    val hasActiveFilters = sortMode != LibrarySortMode.MODIFIED ||
        sortDirection != SortDirection.ASCENDING ||
        ratingFilter != AgeRatingFilter.ALL

    val importPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            onBeforeImport()
            viewModel.importWallpapers(uris)
        }
    }


    val listState = rememberLazyGridState()
    var lastAppliedSort by remember { mutableStateOf(sortMode to sortDirection) }
    LaunchedEffect(sortMode, sortDirection) {
        val current = sortMode to sortDirection
        if (current != lastAppliedSort) {
            lastAppliedSort = current
            listState.scrollToItem(0)
        }
    }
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
    val title = stringResource(R.string.library_title)
    val selectionTitle = stringResource(R.string.library_selected_count_fmt, selectedIds.size)
    val selectionBarAlpha by animateFloatAsState(
        targetValue = if (isSelectionMode) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.88f, stiffness = 480f),
        label = "selection-bar-alpha"
    )
    val selectionBackEased = easePredictiveBackProgress(selectionBackProgress.value)
    val effectiveCollapse = maxOf(collapse, selectionBarAlpha * (1f - selectionBackEased * 0.4f))
    val statusBarsTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val batchButtonBottomPadding = pillsBottomInset
    val effectiveBottomInset = if (isSelectionMode) batchButtonBottomPadding + 78.dp else bottomInset
    Box(Modifier.fillMaxSize()) {
        var gridCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
        val refreshState = rememberPullToRefreshState()
        PullToRefreshBox(
            state = refreshState,
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = refreshState,
                    isRefreshing = isPullRefreshing,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = statusBarsTop + IosNavigationBarHeight)
                )
            },
            isRefreshing = isPullRefreshing,
            onRefresh = {
                if (!isPullRefreshing) {
                    isPullRefreshing = true
                    val refresh = viewModel.refreshLibrary()
                    pullRefreshScope.launch {
                        refresh.join()
                        viewModel.isScanningLibrary.first { !it }
                        isPullRefreshing = false
                    }
                }
            },
            modifier = Modifier
                .fillMaxSize()
        ) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                state = listState,
                modifier = Modifier
                    .layerBackdrop(screenBackdrop)
                    .onGloballyPositioned { gridCoordinates = it }
                    .fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = statusBarsTop + 8.dp,
                    bottom = effectiveBottomInset
                ),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(span = { GridItemSpan(2) }) { IosLargeTitle(title, effectiveCollapse, endInset = IosActionGroupTitleInset) }

                // Single-line compact search capsule with integrated sort/filter button
                item(span = { GridItemSpan(2) }) {
                    CompactSearchFilterBar(
                        query = searchQuery,
                        onQueryChange = { viewModel.setSearchQuery(it) },
                        hasActiveFilters = hasActiveFilters,
                        onOpenFilterSheet = { showFilterSheet = true }
                    )
                }
                item(span = { GridItemSpan(2) }) {
                    val groups = collections.values.map { it.group }.filter { it.isNotBlank() }.distinct().sorted()
                    val tags = allWallpapers.flatMap { it.tags }.distinct().sorted()
                    val selectionOptions = listOf("all" to stringResource(R.string.collection_all), "favorite" to stringResource(R.string.collection_favorite), "recent" to stringResource(R.string.collection_recent)) + groups.map { "group:$it" to it }
                    val tagOptions = listOf("" to stringResource(R.string.collection_all_tags)) + tags.map { it to it }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CollectionDropdown(collectionFilter, selectionOptions, Modifier.weight(1f)) { collectionFilter = it }
                        CollectionDropdown(tagFilter, tagOptions, Modifier.weight(1f)) { tagFilter = it }
                    }
                }

                if (isScanning && !isPullRefreshing) {
                    item(span = { GridItemSpan(2) }) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .clip(CircleShape)
                        )
                    }
                }

                if (!hasAllFiles) {
                    item(span = { GridItemSpan(2) }) {
                        AllFilesPermissionCard(
                            onGrantClick = {
                                context.startActivity(StorageAccess.createAllFilesAccessIntent(context))
                            }
                        )
                    }
                }

                val showRootHint = (!settings.rootModeEnabled && !settings.rootHintDismissed) || rootAuthFailed
                if (showRootHint) {
                    item(span = { GridItemSpan(2) }) {
                        RootAccessHintCard(
                            authFailed = rootAuthFailed,
                            blockedPaths = blockedRootPaths.ifEmpty {
                                listOf(AppSettings.WALLPAPER_ENGINE_DOWNLOADS_DIR)
                            },
                            onEnableOrRetry = { viewModel.setRootModeEnabled(true) },
                            onDismiss = { viewModel.dismissRootHint() }
                        )
                    }
                }

                if (wallpapers.isEmpty() && !isScanning) {
                    item(span = { GridItemSpan(2) }) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp),
                            shape = RoundedCornerShape(22.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow
                        ) {
                            Column(
                                modifier = Modifier.padding(28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Image,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                                Spacer(Modifier.height(14.dp))
                                Text(
                                    text = stringResource(R.string.library_empty_title),
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = stringResource(R.string.library_empty_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(16.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilledTonalButton(
                                        onClick = { importPicker.launch(arrayOf("*/*")) },
                                        enabled = !managedBusy,
                                        shape = CircleShape
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Add,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(stringResource(R.string.library_import_mpkg))
                                    }
                                }
                                if (!settings.rootModeEnabled) {
                                    Spacer(Modifier.height(8.dp))
                                    TextButton(onClick = { viewModel.setRootModeEnabled(true) }) {
                                        Icon(
                                            imageVector = Icons.Rounded.AdminPanelSettings,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(stringResource(R.string.library_quick_root_we))
                                    }
                                }
                            }
                        }
                    }
                } else {
                    items(wallpapers, key = { it.id }) { item ->
                        val isExtracted = viewModel.extractedRecordFor(item, extractedRecords) != null
                        val isSelected = isSelectionMode && item.id in selectedIds
                        ImmersiveWallpaperCard(
                            item = item,
                            isLifted = item.id in hiddenWallpaperIds,
                            isOpenInDetail = openWallpaperId == item.id,
                            isExtracted = isExtracted,
                            isSelectionMode = isSelectionMode,
                            isSelected = isSelected,
                            selectionBackProgress = { selectionBackProgress.value },
                            canQuickExtract = !extractionState.isRunning,
                            viewport = { gridCoordinates },
                            onCardClick = { bounds, liveBounds ->
                                viewModel.wallpaperCollections.openRecent(item.id)
                                onOpenWallpaperDetail(item, bounds, liveBounds)
                            },
                            onQuickExtract = { pendingExtractItem = item },
                            onToggleSelect = {
                                selectedIds = if (item.id in selectedIds) selectedIds - item.id else selectedIds + item.id
                            },
                            onLongPress = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                latestOnSelectionModeChange(true)
                                selectedIds = setOf(item.id)
                            }
                        )
                    }
                }
            }
        }
        IosNavigationBar(
            title = if (isSelectionMode) selectionTitle else title,
            collapse = effectiveCollapse,
            backdrop = screenBackdrop,
            onBack = if (isSelectionMode) ::exitSelectionMode else null,
            actionsInset = IosActionGroupTitleInset,
            scrollState = listState
        ) {
            if (isSelectionMode) {
                IconButton(
                    onClick = {
                        selectedIds = if (showDeselectAction) emptySet() else selectedIds + visibleUnmanagedIds
                    },
                    enabled = visibleUnmanagedIds.isNotEmpty() || selectedIds.isNotEmpty(),
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = if (showDeselectAction) Icons.Rounded.Deselect else Icons.Rounded.SelectAll,
                        contentDescription = stringResource(
                            if (showDeselectAction) R.string.library_deselect_all
                            else R.string.library_select_all_unmanaged
                        ),
                        tint = if (showDeselectAction) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.size(22.dp)
                    )
                }
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { viewModel.refreshLibrary() },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.library_refresh),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    IconButton(
                        onClick = { importPicker.launch(arrayOf("*/*")) },
                        enabled = !managedBusy,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = stringResource(R.string.library_import_mpkg),
                            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (managedBusy) 0.4f else 1f),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }

        val batchBarSlideSpec = remember {
            spring<androidx.compose.ui.unit.IntOffset>(dampingRatio = 0.88f, stiffness = 480f)
        }
        AnimatedVisibility(
            visible = isSelectionMode,
            enter = slideInVertically(batchBarSlideSpec) { it / 2 } + fadeIn(tween(160)),
            exit = slideOutVertically(batchBarSlideSpec) { it / 2 } + fadeOut(tween(130)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        val backEased = easePredictiveBackProgress(selectionBackProgress.value)
                        alpha = (1f - backEased * 0.72f).coerceIn(0f, 1f)
                        translationY = backEased * 36.dp.toPx()
                        val s = lerp(1f, 0.94f, backEased)
                        scaleX = s
                        scaleY = s
                    }
                    .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = batchButtonBottomPadding),
                contentAlignment = Alignment.Center
            ) {
                val selectedCount = selectedIds.size
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LiquidGlassFloatingButton(
                    text = stringResource(R.string.library_batch_extract_fmt, selectedCount),
                    icon = Icons.Rounded.Download,
                    backdrop = screenBackdrop,
                    enabled = selectedCount > 0 && !extractionState.isRunning,
                    onClick = { pendingBatchExtractItems = allWallpapers.filter { it.id in selectedIds } },
                    modifier = Modifier.weight(1f)
                )
                LiquidGlassFloatingButton(
                    text = stringResource(R.string.library_batch_import_fmt, selectedCount),
                    icon = Icons.Rounded.Inventory2,
                    backdrop = screenBackdrop,
                    enabled = allWallpapers.any { it.id in selectedIds && !it.isManaged } && !managedBusy,
                    onClick = {
                        val targets = allWallpapers.filter { it.id in selectedIds && !it.isManaged }
                        if (targets.isEmpty()) {
                            exitSelectionMode()
                        } else if (settings.deleteSourceOnLibraryImport) {
                            pendingBatchImportItems = targets
                        } else {
                            exitSelectionMode()
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onBeforeImport()
                            viewModel.importLibraryWallpapers(targets, deleteSourceAfterImport = false)
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
                }
            }
        }
    }

    pendingBatchExtractItems?.let { targets ->
        IosConfirmation(
            title = stringResource(R.string.library_batch_extract_fmt, targets.size),
            message = settings.outputDir,
            confirm = stringResource(R.string.library_extract_confirm_action),
            cancel = stringResource(R.string.action_cancel),
            onConfirm = {
                pendingBatchExtractItems = null
                exitSelectionMode()
                onBeforeExtract()
                viewModel.extractWallpapers(targets)
            },
            onDismiss = { pendingBatchExtractItems = null }
        )
    }

    pendingBatchImportItems?.let { targets ->
        IosConfirmation(
            title = stringResource(R.string.import_delete_confirm_title),
            message = if (targets.size == 1) {
                val item = targets.single()
                stringResource(R.string.import_delete_single_confirm_message, item.title.ifBlank { item.fileName })
            } else {
                stringResource(R.string.import_delete_batch_confirm_message, targets.size)
            },
            confirm = stringResource(R.string.import_delete_confirm_action),
            cancel = stringResource(R.string.action_cancel),
            onConfirm = {
                pendingBatchImportItems = null
                if (!managedBusy) {
                    exitSelectionMode()
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onBeforeImport()
                    viewModel.importLibraryWallpapers(targets, deleteSourceAfterImport = true)
                }
            },
            onDismiss = { pendingBatchImportItems = null },
            destructive = true
        )
    }

    pendingExtractItem?.let { target ->
        val existingRecord = viewModel.extractedRecordFor(target, extractedRecords)
        IosConfirmation(
            title = stringResource(
                if (existingRecord != null) R.string.library_extract_already_title
                else R.string.library_extract_confirm_title
            ),
            message = if (existingRecord != null) {
                stringResource(R.string.library_extract_already_desc, target.title, existingRecord.outputDir)
            } else {
                stringResource(R.string.library_extract_confirm_desc, target.title, settings.outputDir)
            },
            confirm = stringResource(
                if (existingRecord != null) R.string.library_extract_reextract_action
                else R.string.library_extract_confirm_action
            ),
            cancel = stringResource(R.string.action_cancel),
            alternative = existingRecord?.let { record ->
                stringResource(R.string.detail_open_extracted_folder) to {
                    pendingExtractItem = null
                    onOpenExtractedFolder(record.outputDir)
                }
            },
            onConfirm = {
                pendingExtractItem = null
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onBeforeExtract()
                viewModel.extractWallpaper(target)
            },
            onDismiss = { pendingExtractItem = null }
        )
    }

    if (showFilterSheet) {
        IosSheet(
            title = stringResource(R.string.library_filter_sort_title),
            onDismissRequest = { showFilterSheet = false }
        ) {
            LibraryFilterSortSheet(
                sortMode = sortMode,
                sortDirection = sortDirection,
                ratingFilter = ratingFilter,
                hasActiveFilters = hasActiveFilters,
                onSortChange = { viewModel.setSortMode(it) },
                onSortDirectionChange = { viewModel.setSortDirection(it) },
                onRatingChange = { viewModel.setAgeRatingFilter(it) },
                onReset = {
                    viewModel.resetLibrarySortAndFilter()
                }
            )
        }
    }
}

@Composable
private fun CollectionDropdown(selected: String, options: List<Pair<String, String>>, modifier: Modifier = Modifier, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) { Text(options.firstOrNull { it.first == selected }?.second ?: options.first().second, maxLines = 1) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (value, label) -> DropdownMenuItem(text = { Text(label) }, onClick = { onSelect(value); expanded = false }) }
        }
    }
}

@Composable
private fun CompactSearchFilterBar(
    query: String,
    onQueryChange: (String) -> Unit,
    hasActiveFilters: Boolean,
    onOpenFilterSheet: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 14.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = stringResource(R.string.library_search_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Box(
                modifier = Modifier.size(40.dp),
                contentAlignment = Alignment.Center
            ) {
                IconButton(
                    onClick = onOpenFilterSheet,
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FilterList,
                        contentDescription = stringResource(R.string.library_filter_sort_title),
                        tint = if (hasActiveFilters) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(20.dp)
                    )
                }
                if (hasActiveFilters) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 8.dp, end = 8.dp)
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ImmersiveWallpaperCard(
    item: WallpaperItem,
    isLifted: Boolean,
    isOpenInDetail: Boolean,
    isExtracted: Boolean,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    selectionBackProgress: () -> Float = { 0f },
    canQuickExtract: Boolean,
    viewport: () -> LayoutCoordinates?,
    onCardClick: (Rect, () -> Rect?) -> Unit,
    onQuickExtract: () -> Unit,
    onToggleSelect: () -> Unit,
    onLongPress: () -> Unit
) {
    val quickExtractCd = stringResource(R.string.library_quick_extract_cd)
    var cardCoordinates by remember(item.id) { mutableStateOf<LayoutCoordinates?>(null) }

    fun visibleBounds(): Rect? {
        val grid = viewport()?.takeIf { it.isAttached } ?: return null
        val card = cardCoordinates?.takeIf { it.isAttached } ?: return null
        val visible = card.boundsInRoot().intersect(grid.boundsInRoot())
        if (visible.width <= 1f || visible.height <= 1f) return null
        return Rect(
            offset = card.localToRoot(Offset.Zero),
            size = Size(card.size.width.toFloat(), card.size.height.toFloat())
        )
    }

    val coverShape = com.kyant.shapes.RoundedRectangle(20.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = when {
            isPressed && !isLifted -> 0.965f
            isSelected -> 0.97f
            else -> 1f
        },
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 620f),
        label = "card-press-scale"
    )
    val dimAlpha by animateFloatAsState(
        targetValue = 1f,
        animationSpec = spring(dampingRatio = 0.88f, stiffness = 480f),
        label = "card-dim-alpha"
    )
    Column {
        Surface(
            modifier = Modifier.fillMaxWidth().aspectRatio(1f)
                .onGloballyPositioned { cardCoordinates = it }
                .graphicsLayer {
                    val backEased = easePredictiveBackProgress(selectionBackProgress())
                    val effectiveScale = lerp(pressScale, 1f, backEased * 0.65f)
                    val effectiveAlpha = lerp(dimAlpha, 1f, backEased * 0.65f)
                    scaleX = effectiveScale
                    scaleY = effectiveScale
                    alpha = if (isLifted) 0f else effectiveAlpha
                }
                .clip(coverShape)
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = !isOpenInDetail,
                    onClick = {
                        if (isSelectionMode) {
                            onToggleSelect()
                        } else {
                            val gridSize = viewport()?.takeIf { it.isAttached }?.size
                            onCardClick(visibleBounds() ?: Rect.Zero) {
                                if (gridSize == viewport()?.takeIf { it.isAttached }?.size) visibleBounds() else null
                            }
                        }
                    },
                    onLongClick = {
                        if (!isSelectionMode) {
                            onLongPress()
                        } else {
                            onToggleSelect()
                        }
                    }
                ),
            shape = coverShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = if (isSelected) {
                BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
            } else {
                BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
            }
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (item.previewPath != null) {
                    AsyncImage(
                        model = File(item.previewPath),
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        Icons.Rounded.Image,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(36.dp)
                    )
                }
                if (isSelectionMode) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(8.dp)
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isSelected) MaterialTheme.colorScheme.primary
                                    else Color.Black.copy(alpha = 0.28f)
                                )
                                .border(
                                    width = if (isSelected) 0.dp else 1.5.dp,
                                    color = if (isSelected) Color.Transparent else Color.White.copy(alpha = 0.9f),
                                    shape = CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                }
                if (isExtracted) {
                    val badgeColors = MaterialTheme.colorScheme
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .background(badgeColors.tertiaryContainer.copy(alpha = 0.92f), CircleShape)
                            .border(0.5.dp, badgeColors.tertiary.copy(alpha = 0.30f), CircleShape)
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = badgeColors.tertiary,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = stringResource(R.string.library_extracted_badge),
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = badgeColors.onTertiaryContainer,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 4.dp, start = 2.dp)
                .graphicsLayer { alpha = dimAlpha },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    if (item.requiresRoot) {
                        Icon(
                            Icons.Rounded.AdminPanelSettings,
                            stringResource(R.string.settings_root_mode),
                            Modifier.size(12.dp),
                            tint = MaterialTheme.colorScheme.secondary
                        )
                    }
                    val size = StorageAccess.formatFileSize(item.fileSize)
                    val subtitle = if (item.isTex) {
                        val dims = if (item.texWidth != null && item.texHeight != null) {
                            "${item.texWidth}×${item.texHeight}"
                        } else null
                        val fmt = item.texFormat?.takeIf { it.isNotBlank() } ?: "TEX"
                        listOfNotNull(size, dims, fmt).joinToString(" · ")
                    } else {
                        "$size · ${item.texCount} TEX"
                    }
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (!isSelectionMode) {
                val quickExtractEnabled = canQuickExtract && !isOpenInDetail
                val colors = MaterialTheme.colorScheme
                val isDark = LocalIsDarkTheme.current
                Box(
                    Modifier.size(40.dp)
                        .clip(CircleShape)
                        .clickable(enabled = quickExtractEnabled, role = Role.Button, onClick = onQuickExtract),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier.size(32.dp).background(
                            colors.primaryContainer.copy(alpha = if (isDark) 0.72f else 0.78f),
                            CircleShape
                        ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Rounded.Download,
                            quickExtractCd,
                            Modifier.size(17.dp),
                            tint = colors.primary.copy(alpha = if (quickExtractEnabled) 1f else 0.45f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryFilterSortSheet(
    sortMode: LibrarySortMode,
    sortDirection: SortDirection,
    ratingFilter: AgeRatingFilter,
    hasActiveFilters: Boolean,
    onSortChange: (LibrarySortMode) -> Unit,
    onSortDirectionChange: (SortDirection) -> Unit,
    onRatingChange: (AgeRatingFilter) -> Unit,
    onReset: () -> Unit
) {
    val sheetBg = MaterialTheme.colorScheme.background
    val sheetBackdrop = rememberLayerBackdrop {
        drawRect(sheetBg)
        drawContent()
    }
    val sortModes = listOf(
        LibrarySortMode.MODIFIED,
        LibrarySortMode.NAME,
        LibrarySortMode.SIZE
    )
    val sortDirections = listOf(
        SortDirection.ASCENDING,
        SortDirection.DESCENDING
    )
    val ratingFilters = listOf(
        AgeRatingFilter.ALL,
        AgeRatingFilter.EVERYONE,
        AgeRatingFilter.QUESTIONABLE,
        AgeRatingFilter.MATURE
    )

    Box(modifier = Modifier.fillMaxWidth()) {
        // Subtle warm tonal canvas captured by Liquid Glass controls for authentic edge refraction
        Box(
            modifier = Modifier
                .matchParentSize()
                .layerBackdrop(sheetBackdrop)
                .background(sheetBg)
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp)
        ) {
            if (hasActiveFilters) {
                TextButton(onClick = onReset, modifier = Modifier.align(Alignment.End)) {
                    Text(stringResource(R.string.library_filter_reset))
                }
            }

            Spacer(Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.library_sort_section),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            LiquidGlassSegmentedSelector(
                options = listOf(
                    stringResource(R.string.library_sort_modified),
                    stringResource(R.string.library_sort_name),
                    stringResource(R.string.library_sort_size)
                ),
                selectedIndex = sortModes.indexOf(sortMode).coerceAtLeast(0),
                onSelect = { idx -> onSortChange(sortModes[idx]) },
                backdrop = sheetBackdrop
            )

            Spacer(Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.library_sort_direction_section),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            val directionLabels = when (sortMode) {
                LibrarySortMode.MODIFIED -> listOf(
                    stringResource(R.string.library_sort_modified_asc),
                    stringResource(R.string.library_sort_modified_desc)
                )
                LibrarySortMode.NAME -> listOf(
                    stringResource(R.string.library_sort_name_asc),
                    stringResource(R.string.library_sort_name_desc)
                )
                LibrarySortMode.SIZE -> listOf(
                    stringResource(R.string.library_sort_size_asc),
                    stringResource(R.string.library_sort_size_desc)
                )
            }
            LiquidGlassSegmentedSelector(
                options = directionLabels,
                icons = listOf(
                    Icons.Rounded.ArrowUpward,
                    Icons.Rounded.ArrowDownward
                ),
                selectedIndex = sortDirections.indexOf(sortDirection).coerceAtLeast(0),
                onSelect = { idx -> onSortDirectionChange(sortDirections[idx]) },
                backdrop = sheetBackdrop
            )

            Spacer(Modifier.height(18.dp))
            Text(
                text = stringResource(R.string.library_rating_section),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            LiquidGlassSegmentedSelector(
                options = listOf(
                    stringResource(R.string.library_filter_all),
                    stringResource(R.string.library_filter_everyone),
                    stringResource(R.string.library_filter_questionable),
                    stringResource(R.string.library_filter_mature)
                ),
                selectedIndex = ratingFilters.indexOf(ratingFilter).coerceAtLeast(0),
                onSelect = { idx -> onRatingChange(ratingFilters[idx]) },
                backdrop = sheetBackdrop
            )
        }
    }
}
