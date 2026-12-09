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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import com.naihe.repkggui.ui.dock.LiquidGlassSegmentedSelector
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    viewModel: MainViewModel,
    bottomInset: Dp,
    hiddenWallpaperIds: Set<String> = emptySet(),
    openWallpaperId: String? = null,
    onOpenWallpaperDetail: (WallpaperItem, Rect, () -> Rect?) -> Unit,
    onOpenExtractedFolder: (String) -> Unit,
    onBeforeExtract: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val wallpapers by viewModel.filteredWallpapers.collectAsStateWithLifecycle()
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

    var isPullRefreshing by remember { mutableStateOf(false) }
    val pullRefreshScope = rememberCoroutineScope()

    var showFilterSheet by remember { mutableStateOf(false) }
    var pendingExtractItem by remember { mutableStateOf<WallpaperItem?>(null) }

    val hasActiveFilters = sortMode != LibrarySortMode.MODIFIED ||
        sortDirection != SortDirection.ASCENDING ||
        ratingFilter != AgeRatingFilter.ALL

    val importPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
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
    val statusBarsTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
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
                    bottom = bottomInset
                ),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(span = { GridItemSpan(2) }) { IosLargeTitle(title, collapse, endInset = IosActionGroupTitleInset) }

                // Single-line compact search capsule with integrated sort/filter button
                item(span = { GridItemSpan(2) }) {
                    CompactSearchFilterBar(
                        query = searchQuery,
                        onQueryChange = { viewModel.setSearchQuery(it) },
                        hasActiveFilters = hasActiveFilters,
                        onOpenFilterSheet = { showFilterSheet = true }
                    )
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
                        ImmersiveWallpaperCard(
                            item = item,
                            isLifted = item.id in hiddenWallpaperIds,
                            isOpenInDetail = openWallpaperId == item.id,
                            isExtracted = isExtracted,
                            canQuickExtract = !extractionState.isRunning,
                            viewport = { gridCoordinates },
                            onCardClick = { bounds, liveBounds -> onOpenWallpaperDetail(item, bounds, liveBounds) },
                            onQuickExtract = { pendingExtractItem = item }
                        )
                    }
                }
            }
        }
        IosNavigationBar(
            title, collapse, screenBackdrop,
            actionsInset = IosActionGroupTitleInset,
            scrollState = listState
        ) {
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
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.library_import_mpkg),
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }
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

@Composable
private fun ImmersiveWallpaperCard(
    item: WallpaperItem,
    isLifted: Boolean,
    isOpenInDetail: Boolean,
    isExtracted: Boolean,
    canQuickExtract: Boolean,
    viewport: () -> LayoutCoordinates?,
    onCardClick: (Rect, () -> Rect?) -> Unit,
    onQuickExtract: () -> Unit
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
        targetValue = if (isPressed && !isLifted) 0.965f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 620f),
        label = "card-press-scale"
    )
    Column {
        Surface(
            modifier = Modifier.fillMaxWidth().aspectRatio(1f)
                .onGloballyPositioned { cardCoordinates = it }
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                    alpha = if (isLifted) 0f else 1f
                }
                .clip(coverShape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = !isOpenInDetail
                ) {
                    val gridSize = viewport()?.takeIf { it.isAttached }?.size
                    onCardClick(visibleBounds() ?: Rect.Zero) {
                        if (gridSize == viewport()?.takeIf { it.isAttached }?.size) visibleBounds() else null
                    }
                },
            shape = coverShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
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

        Row(Modifier.fillMaxWidth().padding(top = 4.dp, start = 2.dp), verticalAlignment = Alignment.CenterVertically) {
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
                    val tex = item.texCount
                    Text(
                        "$size · $tex TEX",
                        style = MaterialTheme.typography.bodySmall,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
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
