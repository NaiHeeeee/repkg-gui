package com.naihe.repkggui.ui.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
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
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import com.naihe.repkggui.ui.components.RootAccessHintCard
import com.naihe.repkggui.ui.dock.LiquidGlassSegmentedSelector
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    viewModel: MainViewModel,
    extraBottomInset: Dp = 0.dp,
    hiddenWallpaperId: String? = null,
    onOpenWallpaperDetail: (WallpaperItem, Rect, () -> Rect?) -> Unit,
    onBeforeExtract: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val wallpapers by viewModel.filteredWallpapers.collectAsStateWithLifecycle()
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

    val hasActiveFilters = sortMode != LibrarySortMode.MODIFIED ||
        sortDirection != SortDirection.DESCENDING ||
        ratingFilter != AgeRatingFilter.ALL

    val importPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importWallpapers(uris)
        }
    }


    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.library_title),
                            modifier = Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!isScanning && wallpapers.isNotEmpty()) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                            ) {
                                Text(
                                    text = wallpapers.size.toString(),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.refreshLibrary() }) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.library_refresh)
                        )
                    }
                    IconButton(onClick = { importPicker.launch(arrayOf("*/*")) }) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = stringResource(R.string.library_import_mpkg)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        var gridCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
        PullToRefreshBox(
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
                .padding(top = innerPadding.calculateTopPadding())
                .fillMaxSize()
        ) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier
                    .onGloballyPositioned { gridCoordinates = it }
                    .fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 4.dp,
                    bottom = 112.dp + extraBottomInset
                ),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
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

                // Single-line compact search capsule with integrated sort/filter button
                item(span = { GridItemSpan(2) }) {
                    CompactSearchFilterBar(
                        query = searchQuery,
                        onQueryChange = { viewModel.setSearchQuery(it) },
                        hasActiveFilters = hasActiveFilters,
                        onOpenFilterSheet = { showFilterSheet = true }
                    )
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
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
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
                        ImmersiveWallpaperCard(
                            item = item,
                            isLifted = hiddenWallpaperId == item.id,
                            canQuickExtract = !extractionState.isRunning,
                            viewport = { gridCoordinates },
                            onCardClick = { bounds, liveBounds -> onOpenWallpaperDetail(item, bounds, liveBounds) },
                            onQuickExtract = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onBeforeExtract()
                                viewModel.extractWallpaper(item)
                            }
                        )
                    }
                }
            }
        }
    }

    if (showFilterSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showFilterSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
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
                    viewModel.setSortMode(LibrarySortMode.MODIFIED)
                    viewModel.setSortDirection(SortDirection.DESCENDING)
                    viewModel.setAgeRatingFilter(AgeRatingFilter.ALL)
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
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f))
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
        return card.boundsInRoot().intersect(grid.boundsInRoot())
            .takeIf { it.width > 1f && it.height > 1f }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .onGloballyPositioned { cardCoordinates = it }
            .alpha(if (isLifted) 0f else 1f)
            .clip(RoundedCornerShape(20.dp))
            .clickable(enabled = !isLifted) {
                val gridSize = viewport()?.takeIf { it.isAttached }?.size
                onCardClick(visibleBounds() ?: Rect.Zero) {
                    if (gridSize == viewport()?.takeIf { it.isAttached }?.size) visibleBounds() else null
                }
            },
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (item.previewPath != null) {
                AsyncImage(
                    model = File(item.previewPath),
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Image,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        modifier = Modifier.size(36.dp)
                    )
                }
            }

            // Bottom gradient scrim for crisp title contrast regardless of cover brightness
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(86.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.36f),
                                Color.Black.copy(alpha = 0.80f)
                            )
                        )
                    )
            )

            // Unified compact frosted top-start format badge (includes Root shield icon when from /data/user/0/)
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.48f),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (item.requiresRoot) {
                        Icon(
                            imageVector = Icons.Rounded.AdminPanelSettings,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                    Text(
                        text = if (item.isMpkg) "MPKG" else "PKG",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White
                    )
                }
            }

            // Bottom title/meta + refined quick-extract circular action button
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(bottom = 2.dp)
                ) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "${StorageAccess.formatFileSize(item.fileSize)} · ${item.texCount} TEX",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.84f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .semantics { contentDescription = quickExtractCd }
                        .clip(CircleShape)
                        .clickable(enabled = canQuickExtract, onClick = onQuickExtract),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = CircleShape,
                        color = if (canQuickExtract) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.96f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f)
                        },
                        border = BorderStroke(
                            width = 1.2.dp,
                            color = if (canQuickExtract) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                            } else {
                                Color.White.copy(alpha = 0.22f)
                            }
                        ),
                        modifier = Modifier.size(34.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = null,
                                tint = if (canQuickExtract) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(17.dp)
                            )
                        }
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
    val sheetBg = MaterialTheme.colorScheme.surfaceContainerLow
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
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.surfaceContainerLow,
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f),
                            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f)
                        )
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.library_filter_sort_title),
                    style = MaterialTheme.typography.titleLarge
                )
                if (hasActiveFilters) {
                    TextButton(onClick = onReset) {
                        Text(stringResource(R.string.library_filter_reset))
                    }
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
            LiquidGlassSegmentedSelector(
                options = listOf(
                    stringResource(R.string.library_sort_asc),
                    stringResource(R.string.library_sort_desc)
                ),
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
