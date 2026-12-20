package com.naihe.repkggui.ui

import android.content.Context
import android.content.Intent
import android.content.ContentValues
import android.provider.MediaStore
import android.app.WallpaperManager
import androidx.core.content.FileProvider
import android.widget.Toast
import android.media.MediaPlayer
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleEventEffect
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.ParcelFileDescriptor
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Analytics
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.naihe.repkggui.ui.components.computeSettingsSlideRevealProgress
import com.naihe.repkggui.ui.components.slideRevealForeground
import com.naihe.repkggui.ui.components.slideRevealBackground
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.naihe.repkggui.R
import com.naihe.repkggui.ui.dock.LiquidGlassAction
import com.naihe.repkggui.ui.dock.LiquidGlassActionGroup
import com.naihe.repkggui.ui.dock.LiquidGlassCircleIconButton
import com.naihe.repkggui.ui.dock.LiquidGlassFloatingButton
import com.naihe.repkggui.core.NativeRepkg
import com.naihe.repkggui.core.PackageAnalysisDto
import com.naihe.repkggui.core.PackFormatting
import com.naihe.repkggui.core.ResourceSelection
import com.naihe.repkggui.core.StagedReplacement
import com.naihe.repkggui.core.StorageAccess
import com.naihe.repkggui.root.RootRepkgClient
import com.naihe.repkggui.service.ExtractionJobItem
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class Directory(val version: String, val entries: List<Resource>)

@Serializable
private data class Resource(val path: String, val kind: String, val size: Long)

private val previewLock = Mutex()

private suspend fun readResource(context: Context, path: String, root: Boolean, version: String, index: Int): ByteArray {
    if (StorageAccess.isRootProtectedPath(path, context.dataDir.absolutePath) || !File(path).canRead()) {
        check(root) { "Root access required" }
        val remote = checkNotNull(RootRepkgClient.ensureConnected(context.applicationContext))
        return ParcelFileDescriptor.AutoCloseInputStream(remote.resources(path, version, index)).use { it.readBytes() }
    }
    return NativeRepkg.resources(path, version, index)
}

private class ResourcePage(
    val folder: String,
    val current: Int = -1,
    val presence: Animatable<Float, AnimationVector1D> = Animatable(0f, visibilityThreshold = 0.001f)
) {
    val listState = LazyListState()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ResourceBrowser(
    job: ExtractionJobItem, root: Boolean, busy: Boolean,
    rootPresence: Animatable<Float, AnimationVector1D>,
    onOpenOutput: (String) -> Unit, onClose: () -> Unit, onExtract: (ResourceSelection) -> Unit,
    onVerify: (String) -> Unit = {},
    onRepack: (version: String, replacements: List<StagedReplacement>, onDone: (String?) -> Unit) -> Unit = { _, _, done -> done(null) }
) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val pages = remember(job) { mutableStateListOf(ResourcePage("", presence = rootPresence)) }
    val top = pages.last()
    var closing by remember { mutableStateOf(false) }
    var closingAll by remember { mutableStateOf(false) }
    var directory by remember(job) { mutableStateOf<Directory?>(null) }
    var error by remember(job) { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var onlySelected by remember { mutableStateOf(false) }
    var kind by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(setOf<Int>()) }
    val replacements = remember(job) { mutableStateMapOf<Int, StagedReplacement>() }
    var pendingReplaceIndex by remember { mutableStateOf<Int?>(null) }
    var pendingReplaceIsTex by remember { mutableStateOf(false) }
    var repacking by remember { mutableStateOf(false) }
    var showAnalysis by remember(job) { mutableStateOf(false) }
    var analyzing by remember(job) { mutableStateOf(false) }
    var analysis by remember(job) { mutableStateOf<PackageAnalysisDto?>(null) }
    var analysisSection by remember(job) { mutableIntStateOf(0) }
    val unavailable = stringResource(R.string.resources_unavailable)
    val canDirectWritePackage = remember(job.path) {
        !StorageAccess.isRootProtectedPath(job.path, context.dataDir.absolutePath) && File(job.path).canRead()
    }
    val replacePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val idx = pendingReplaceIndex ?: return@rememberLauncherForActivityResult
        val isTex = pendingReplaceIsTex
        pendingReplaceIndex = null
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val resolved = withContext(Dispatchers.IO) {
                val allowed = if (isTex) StorageAccess.SUPPORTED_PACK_MEDIA_EXTENSIONS + "tex" else null
                StorageAccess.resolvePickerFile(context, uri, allowed)
            }
            if (resolved != null) {
                replacements[idx]?.takeIf { it.cached }?.let { File(it.sourcePath).delete() }
                val encode = isTex && !resolved.displayName.endsWith(".tex", ignoreCase = true)
                replacements[idx] = StagedReplacement(
                    index = idx,
                    sourcePath = resolved.file.absolutePath,
                    displayName = resolved.displayName,
                    encode = encode,
                    cached = resolved.cached
                )
            }
        }
    }
    DisposableEffect(job) {
        onDispose {
            replacements.values.filter { it.cached }.forEach { File(it.sourcePath).delete() }
        }
    }
    LaunchedEffect(job, root) {
        try {
            directory = withContext(Dispatchers.IO) {
                Json.decodeFromString<Directory>(readResource(context, job.path, root, "", -1).decodeToString())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: unavailable
        }
    }
    LaunchedEffect(kind, query, onlySelected) { top.listState.scrollToItem(0) }
    LaunchedEffect(top) {
        top.presence.animateTo(1f, spring(0.94f, 460f))
    }
    fun open(page: ResourcePage) {
        if (closing || pages.last() !== top) return
        focus.clearFocus()
        pages.add(page)
    }
    fun goBack(all: Boolean = false) {
        if (closing || pages.last() !== top) return
        closing = true
        closingAll = all
        focus.clearFocus()
        scope.launch {
            val presence = if (all) rootPresence else top.presence
            presence.animateTo(0f, spring(0.95f, 480f))
            if (all || pages.size == 1) onClose() else {
                pages.removeAt(pages.lastIndex)
                closing = false
            }
        }
    }
    PredictiveBackHandler { events ->
        val start = top.presence.value
        try {
            events.collect {
                if (!closing) top.presence.snapTo(computeSettingsSlideRevealProgress(start, it.progress))
            }
            goBack()
        } catch (e: CancellationException) {
            if (!closing && pages.last() === top) {
                scope.launch { top.presence.animateTo(1f, spring(0.88f, 460f)) }
            }
            throw e
        }
    }

    @Composable
    fun Page(page: ResourcePage, modifier: Modifier) {
        val folder = page.folder
        val current = page.current
        val listState = page.listState
        Surface(modifier.fillMaxSize()) {
            val background by rememberUpdatedState(MaterialTheme.colorScheme.surface)
            val backdrop = rememberLayerBackdrop {
                drawRect(background)
                drawContent()
            }
            Box(Modifier.fillMaxSize().layerBackdrop(backdrop))
            Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (current >= 0 || folder.isNotEmpty()) {
                        LiquidGlassActionGroup(
                            backdrop = backdrop,
                            action = LiquidGlassAction(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.resources_back), { goBack() })
                        )
                    }
                    Text(job.displayName, Modifier.weight(1f).padding(start = 4.dp),
                        style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    LiquidGlassActionGroup(
                        backdrop = backdrop,
                        leadingAction = LiquidGlassAction(Icons.Rounded.VerifiedUser, stringResource(R.string.pack_verify), { onVerify(job.path) }),
                        showLeading = directory != null && canDirectWritePackage && current < 0,
                        action = LiquidGlassAction(Icons.Rounded.Close, stringResource(R.string.resources_close), { goBack(all = true) })
                    )
                }
                val data = directory
                if (data == null) {
                    Text(error ?: stringResource(R.string.resources_loading))
                    return@Column
                }
                val lastOutput = remember(data) {
                    context.getSharedPreferences("resource_exports", Context.MODE_PRIVATE).getString(data.version, null)
                }
                val entries = data.entries
                if (current >= 0) {
                    val entry = entries[current]
                    Text(entry.path.substringAfterLast('/'), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("#" + (current + 1) + " · /" + entry.path.substringBeforeLast('/', ""),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    key(current) {
                        ResourcePreview(job.path, root, data.version, current, entry, Modifier.weight(1f).fillMaxWidth())
                    }
                    val staged = replacements[current]
                    if (canDirectWritePackage) {
                        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedButton(
                                    enabled = !busy && !repacking,
                                    onClick = {
                                        pendingReplaceIndex = current
                                        pendingReplaceIsTex = entry.kind == "tex"
                                        replacePickerLauncher.launch(arrayOf("*/*"))
                                    }
                                ) {
                                    Icon(Icons.Rounded.SwapHoriz, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.pack_replace))
                                }
                                if (staged != null) {
                                    TextButton(enabled = !repacking, onClick = {
                                        replacements.remove(current)?.takeIf { it.cached }?.let { File(it.sourcePath).delete() }
                                    }) { Text(stringResource(R.string.pack_undo)) }
                                }
                            }
                            if (staged != null && staged.encode) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf(0 to "RGBA8888", 1 to "RGB888", 8 to "RG88", 9 to "R8").forEach { (code, name) ->
                                        FilterChip(
                                            selected = staged.format == code,
                                            enabled = !repacking,
                                            onClick = { replacements[current] = staged.copy(format = code) },
                                            label = { Text(name) }
                                        )
                                    }
                                    FilterChip(
                                        selected = staged.lz4,
                                        enabled = !repacking,
                                        onClick = { replacements[current] = staged.copy(lz4 = !staged.lz4) },
                                        label = { Text("LZ4") }
                                    )
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(current in selected, { selected = if (it) selected + current else selected - current })
                        Text(android.text.format.Formatter.formatFileSize(context, entry.size), Modifier.weight(1f))
                        if (entry.kind == "tex") {
                            ConvertButton(stringResource(R.string.resources_convert), backdrop, !busy) {
                                onExtract(ResourceSelection(data.version, listOf(current), mediaOnly = true))
                            }
                        }
                    }
                } else {
                    val filtered = remember(data, query, folder, onlySelected, if (onlySelected) selected else null) {
                        val term = query.trim()
                        entries.indices.filter { i ->
                            val e = entries[i]
                            e.path.startsWith(folder) && e.path.contains(term, true) && (!onlySelected || i in selected)
                        }
                    }
                    val counts = remember(filtered, data) { filtered.groupingBy { entries[it].kind }.eachCount() }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(query, { query = it }, Modifier.weight(1f), singleLine = true,
                            leadingIcon = { Icon(Icons.Rounded.Search, null) },
                            trailingIcon = if (query.isBlank()) null else ({
                                IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, stringResource(R.string.extract_clear_queue)) }
                            }),
                            shape = MaterialTheme.shapes.large,
                            placeholder = { Text(stringResource(R.string.resources_search), maxLines = 1) })
                        TextButton(enabled = query.isNotEmpty() || kind.isNotEmpty() || onlySelected, onClick = {
                            focus.clearFocus()
                            query = ""
                            kind = ""
                            onlySelected = false
                        }) { Text(stringResource(R.string.resources_reset)) }
                    }
                    val density = LocalDensity.current
                    val compact = LocalWindowInfo.current.containerSize.height < with(density) { 580.dp.roundToPx() } ||
                        WindowInsets.ime.getBottom(density) > 0
                    FlowRow(
                        modifier = if (compact) Modifier.horizontalScroll(rememberScrollState()) else Modifier.fillMaxWidth(),
                        maxItemsInEachRow = if (compact) Int.MAX_VALUE else 4,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        val chip = if (compact) Modifier else Modifier.weight(1f)
                        ResourceFilter(chip, R.string.resources_selected, selected.size, onlySelected, true) {
                            focus.clearFocus()
                            onlySelected = !onlySelected
                        }
                        listOf("" to R.string.resources_all, "image" to R.string.resources_image,
                            "tex" to R.string.resources_tex, "audio" to R.string.resources_audio,
                            "video" to R.string.resources_video, "text" to R.string.resources_text,
                            "other" to R.string.resources_other).forEach { (value, label) ->
                            val count = if (value.isEmpty()) filtered.size else counts[value] ?: 0
                            ResourceFilter(chip, label, count, kind == value, count > 0 || kind == value || value.isEmpty()) {
                                focus.clearFocus()
                                kind = if (kind == value) "" else value
                            }
                        }
                    }
                    val matches = remember(filtered, kind, data) {
                        if (kind.isEmpty()) filtered else filtered.filter { entries[it].kind == kind }
                    }
                    val flat = query.isNotBlank() || kind.isNotEmpty() || onlySelected
                    val children = remember(matches, folder, flat) {
                        if (flat) return@remember emptyList<String>()
                        matches.mapNotNull { i ->
                            val path = entries[i].path
                            val slash = path.indexOf('/', folder.length)
                            if (slash < 0) null else path.substring(0, slash + 1)
                        }.distinct().sorted()
                    }
                    val files = remember(matches, folder, flat) {
                        if (flat) matches else matches.filter { entries[it].path.indexOf('/', folder.length) < 0 }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Folder, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(if (folder.isEmpty()) stringResource(R.string.resources_root) else "/$folder",
                            Modifier.weight(1f).padding(horizontal = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelLarge)
                        Text(matches.size.toString(), style = MaterialTheme.typography.labelLarge)
                        if (canDirectWritePackage) {
                            IconButton(
                                enabled = !analyzing,
                                onClick = {
                                    if (showAnalysis) {
                                        showAnalysis = false
                                    } else if (analysis != null) {
                                        showAnalysis = true
                                    } else {
                                        analyzing = true
                                        scope.launch {
                                            val resp = withContext(Dispatchers.IO) { NativeRepkg.analyzePackageParsed(job.path) }
                                            analyzing = false
                                            if (resp.ok && resp.data != null) {
                                                analysis = resp.data
                                                showAnalysis = true
                                            } else {
                                                Toast.makeText(context, resp.error ?: unavailable, Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
                                }
                            ) {
                                Icon(
                                    Icons.Rounded.Analytics,
                                    contentDescription = stringResource(R.string.analyze_title),
                                    tint = if (showAnalysis) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (lastOutput != null) {
                            LiquidGlassCircleIconButton(
                                icon = Icons.Rounded.FolderOpen,
                                contentDescription = stringResource(R.string.extract_open_folder),
                                backdrop = backdrop,
                                tintColor = MaterialTheme.colorScheme.tertiaryContainer,
                                iconTint = MaterialTheme.colorScheme.tertiary,
                                size = 40.dp,
                                onClick = { onOpenOutput(lastOutput) }
                            )
                        }
                    }
                    HorizontalDivider(Modifier.padding(top = 4.dp))
                    val activeAnalysis = analysis
                    if (showAnalysis && activeAnalysis != null) {
                        Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(
                                    0 to stringResource(R.string.analyze_sizes),
                                    1 to "${stringResource(R.string.analyze_textures)} (${activeAnalysis.textures.size})",
                                    2 to "${stringResource(R.string.analyze_dependencies)} (${activeAnalysis.dependencies.size})",
                                    3 to "${stringResource(R.string.analyze_unused)} (${activeAnalysis.unusedEntries.size})"
                                ).forEach { (idx, label) ->
                                    FilterChip(
                                        selected = analysisSection == idx,
                                        onClick = { analysisSection = idx },
                                        label = { Text(label) }
                                    )
                                }
                            }
                            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                when (analysisSection) {
                                    0 -> {
                                        items(activeAnalysis.sizeByKind) { bucket ->
                                            val frac = if (activeAnalysis.totalBytes > 0L) {
                                                (bucket.bytes.toFloat() / activeAnalysis.totalBytes.toFloat()).coerceIn(0.02f, 1f)
                                            } else 0f
                                            Column(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                    Text("${bucket.kind.uppercase()} · ${bucket.count}", style = MaterialTheme.typography.labelMedium)
                                                    Text(PackFormatting.formatSize(bucket.bytes), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                                LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                                            }
                                        }
                                        item {
                                            Text(stringResource(R.string.analyze_largest_files), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
                                        }
                                        items(activeAnalysis.largestEntries) { ref ->
                                            Row(
                                                Modifier.fillMaxWidth().clickable {
                                                    showAnalysis = false
                                                    open(ResourcePage(folder, ref.index))
                                                }.padding(vertical = 6.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(ref.path, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                                Text(PackFormatting.formatSize(ref.size), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                    }
                                    1 -> {
                                        if (activeAnalysis.textures.isEmpty()) item { Text(stringResource(R.string.resources_empty)) }
                                        items(activeAnalysis.textures) { tex ->
                                            Column(
                                                Modifier.fillMaxWidth().clickable {
                                                    showAnalysis = false
                                                    open(ResourcePage(folder, tex.index))
                                                }.padding(vertical = 6.dp)
                                            ) {
                                                Text(tex.path, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                                Text(
                                                    "${tex.width}×${tex.height} · ${tex.format}${if (tex.isGif) " · GIF" else ""} · ${PackFormatting.formatSize(tex.size)}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                    2 -> {
                                        if (activeAnalysis.dependencies.isEmpty()) item { Text(stringResource(R.string.analyze_no_dependencies)) }
                                        items(activeAnalysis.dependencies) { edge ->
                                            val clickableMod = if (edge.targetIndex != null) {
                                                Modifier.clickable {
                                                    showAnalysis = false
                                                    open(ResourcePage(folder, edge.targetIndex))
                                                }
                                            } else Modifier
                                            Column(Modifier.fillMaxWidth().then(clickableMod).padding(vertical = 4.dp)) {
                                                Text(edge.source, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(
                                                    "→ ${edge.target}" + if (!edge.resolved) " (${stringResource(R.string.analyze_unresolved)})" else "",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = if (edge.resolved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                    else -> {
                                        if (!activeAnalysis.hasSceneJson) {
                                            item { Text(stringResource(R.string.analyze_no_scene_root)) }
                                        } else if (activeAnalysis.unusedEntries.isEmpty()) {
                                            item { Text(stringResource(R.string.analyze_no_unused)) }
                                        } else {
                                            item {
                                                Text(
                                                    stringResource(R.string.analyze_unused_summary, activeAnalysis.unusedEntries.size, PackFormatting.formatSize(activeAnalysis.unusedBytes)),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                            items(activeAnalysis.unusedEntries) { ref ->
                                                Row(
                                                    Modifier.fillMaxWidth().clickable {
                                                        showAnalysis = false
                                                        open(ResourcePage(folder, ref.index))
                                                    }.padding(vertical = 6.dp),
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Text(ref.path, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                                    Text(PackFormatting.formatSize(ref.size), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelSmall)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                    LazyColumn(Modifier.weight(1f), state = listState) {
                        if (matches.isEmpty()) item { Text(stringResource(R.string.resources_empty)) }
                        items(children) { child ->
                            Text("▸  " + child.removePrefix(folder), Modifier.fillMaxWidth().clickable { open(ResourcePage(child)) }.padding(14.dp))
                        }
                        items(files) { i ->
                            val entry = entries[i]
                            Row(Modifier.fillMaxWidth().clickable { open(ResourcePage(folder, i)) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(i in selected, { selected = if (it) selected + i else selected - i })
                                Column(Modifier.weight(1f)) {
                                    Text(entry.path.substringAfterLast('/'), maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodyLarge)
                                    val parent = entry.path.removePrefix(folder).substringBeforeLast('/', "")
                                    val mark = if (replacements.containsKey(i)) " · ✓" else ""
                                    Text("#" + (i+1) + (if (parent.isBlank()) "" else " · $parent") + mark,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (replacements.containsKey(i)) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text(android.text.format.Formatter.formatFileSize(context, entry.size),
                                    Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    }
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(enabled = matches.isNotEmpty() && !matches.all { it in selected },
                            onClick = { selected = selected + matches }) {
                            Text(stringResource(R.string.resources_select) + " (" + matches.size + ")")
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(enabled = selected.isNotEmpty(), onClick = { selected = emptySet(); onlySelected = false }) {
                            Text(stringResource(R.string.resources_clear))
                        }
                    }
                }
                if (replacements.isNotEmpty() && canDirectWritePackage) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            stringResource(R.string.pack_replacements, replacements.size),
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Button(
                            enabled = !busy && !repacking,
                            onClick = {
                                repacking = true
                                val list = replacements.values.toList()
                                onRepack(data.version, list) { outputDir ->
                                    repacking = false
                                    if (outputDir != null) replacements.clear()
                                }
                            }
                        ) {
                            Text(stringResource(R.string.pack_save_as))
                        }
                    }
                }
                val textures = remember(selected, data) { selected.filter { entries[it].kind == "tex" } }
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (textures.isNotEmpty() && current < 0) {
                        ConvertButton(
                            stringResource(R.string.resources_convert_short) + " (" + textures.size + ")",
                            backdrop, !busy, Modifier.weight(0.9f)
                        ) {
                            onExtract(ResourceSelection(data.version, textures, mediaOnly = true))
                        }
                    }
                    LiquidGlassFloatingButton(
                        text = stringResource(R.string.resources_export) + " (" + selected.size + ")",
                        icon = Icons.Rounded.Download,
                        backdrop = backdrop,
                        enabled = !busy && selected.isNotEmpty(),
                        onClick = { onExtract(ResourceSelection(data.version, selected.toList())) },
                        modifier = Modifier.weight(1.1f)
                    )
                }
            }
        }
    }

    val foreground = if (closingAll) rootPresence else top.presence
    val nested = !closingAll && pages.size > 1
    val base = if (nested) MaterialTheme.colorScheme.surface else Color.Transparent
    Box(Modifier.fillMaxSize().background(base)) {
        pages.takeLast(if (nested) 2 else 1).forEach { page ->
            key(page) {
                if (page === top) {
                    Box(
                        Modifier.fillMaxSize()
                            .graphicsLayer { alpha = 0.14f * foreground.value }
                            .background(Color.Black)
                            .clickable(remember { MutableInteractionSource() }, indication = null) {}
                            .clearAndSetSemantics {}
                    )
                }
                val layer = if (page === top) {
                    Modifier.slideRevealForeground { foreground.value }
                } else {
                    Modifier.slideRevealBackground { foreground.value }.clearAndSetSemantics {}
                }
                Page(page, layer)
            }
        }
    }
}

@Composable
private fun ConvertButton(
    label: String, backdrop: Backdrop, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit
) {
    LiquidGlassCircleIconButton(
        icon = Icons.Rounded.Image,
        contentDescription = label,
        label = label,
        backdrop = backdrop,
        tintColor = MaterialTheme.colorScheme.secondaryContainer,
        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
        enabled = enabled,
        modifier = modifier,
        onClick = onClick
    )
}

@Composable
private fun ResourceFilter(
    modifier: Modifier, label: Int, count: Int, active: Boolean, enabled: Boolean, onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        selected = active, onClick = onClick, enabled = enabled,
        modifier = modifier.padding(vertical = 3.dp),
        shape = MaterialTheme.shapes.extraLarge,
        color = if (active) colors.primaryContainer else colors.surfaceContainer,
        contentColor = when {
            active -> colors.onPrimaryContainer
            enabled -> colors.onSurfaceVariant
            else -> colors.onSurface.copy(alpha = 0.38f)
        }
    ) {
        Text(stringResource(label) + " " + count, Modifier.padding(horizontal = 5.dp, vertical = 9.dp),
            textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium)
    }
}

private suspend fun openPackage(context: Context, path: String, root: Boolean): ParcelFileDescriptor {
    if (StorageAccess.isRootProtectedPath(path, context.dataDir.absolutePath) || !File(path).canRead()) {
        check(root)
        return checkNotNull(RootRepkgClient.ensureConnected(context.applicationContext)?.openPackage(path))
    }
    return ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)
}

@Composable
private fun ResourcePreview(path: String, root: Boolean, version: String, index: Int, entry: Resource, modifier: Modifier) {
    val context = LocalContext.current
    val unavailable = stringResource(R.string.resources_unavailable)
    val unsupported = stringResource(R.string.resources_unsupported)
    val truncated = stringResource(R.string.resources_truncated)
    var text by remember { mutableStateOf<String?>(null) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var ready by remember { mutableStateOf(false) }
    var ratio by remember { mutableFloatStateOf(16f / 9f) }

    fun prepare(fd: java.io.FileDescriptor, start: Long, length: Long) {
        val media = MediaPlayer()
        player = media
        media.setOnErrorListener { _, _, _ ->
            ready = false
            text = unsupported
            true
        }
        media.setOnPreparedListener {
            if (it.videoWidth > 0 && it.videoHeight > 0) ratio = it.videoWidth.toFloat() / it.videoHeight
            ready = true
        }
        media.setDataSource(fd, start, length)
        media.prepareAsync()
    }

    DisposableEffect(Unit) {
        onDispose { player?.release() }
    }
    LaunchedEffect(index) {
        try {
            withContext(Dispatchers.IO) {
                previewLock.withLock {
                    if (entry.kind in listOf("audio", "video", "tex")) {
                        openPackage(context, path, root).use { pkg ->
                            val span = NativeRepkg.mediaRange(pkg.fd, version, index)
                            if (span != null) {
                                withContext(Dispatchers.Main) { prepare(pkg.fileDescriptor, span[0], span[1]) }
                                return@withLock
                            }
                        }
                    }
                    val bytes = readResource(context, path, root, version, index)
                    when {
                        entry.kind == "text" -> text = bytes.decodeToString() + if (entry.size > bytes.size) "\n… $truncated" else ""
                        entry.kind == "tex" && bytes.size >= 8 && String(bytes, 4, 4, Charsets.US_ASCII) == "ftyp" -> {
                            val file = File.createTempFile("resource-", ".mp4", context.cacheDir)
                            try {
                                file.writeBytes(bytes)
                                file.inputStream().use { stream ->
                                    withContext(Dispatchers.Main) { prepare(stream.fd, 0, bytes.size.toLong()) }
                                }
                            } finally {
                                file.delete()
                            }
                        }
                        else -> bitmap = checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            text = if (player != null) unsupported else unavailable
        }
    }
    val exportScope = rememberCoroutineScope()
    var exporting by remember { mutableStateOf(false) }
    fun export(save: Boolean) {
        if (exporting) return
        exporting = true
        exportScope.launch {
            try {
                val (file, mime) = exportResourceFile(context, path, root, version, index, entry)
                if (save) {
                    try { saveResourceAlbum(context, file, mime, entry.path.substringAfterLast('/')) }
                    finally { file.delete() }
                    Toast.makeText(context, R.string.resources_album_saved, Toast.LENGTH_SHORT).show()
                } else {
                    val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
                    val intent = if (mime.startsWith("image/")) {
                        runCatching { WallpaperManager.getInstance(context).getCropAndSetWallpaperIntent(uri) }.getOrNull()
                    } else null
                    val share = intent ?: Intent(Intent.ACTION_SEND).apply { type = mime; putExtra(Intent.EXTRA_STREAM, uri) }
                    share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    context.startActivity(Intent.createChooser(share, null))
                }
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { Toast.makeText(context, R.string.resources_unavailable, Toast.LENGTH_SHORT).show() }
            finally { exporting = false }
        }
    }
    Column(modifier) {
    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
        val image = bitmap
        val media = player
        when {
            media != null && ready -> Playback(media, entry.kind != "audio", ratio)
            image != null -> Image(image.asImageBitmap(), entry.path, Modifier.fillMaxSize())
            else -> Text(text ?: stringResource(R.string.resources_loading), Modifier.verticalScroll(rememberScrollState()))
        }
    }
    if (bitmap != null || (ready && entry.kind != "audio")) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            TextButton(enabled = !exporting, onClick = { export(true) }) { Text(stringResource(R.string.resources_album_save)) }
            TextButton(enabled = !exporting, onClick = { export(false) }) { Text(stringResource(R.string.resources_wallpaper_share)) }
        }
    }
    }
}

private suspend fun exportResourceFile(context: Context, path: String, root: Boolean, version: String, index: Int, entry: Resource): Pair<File, String> = withContext(Dispatchers.IO) {
    val directory = File(context.cacheDir, "shared_resources").apply { mkdirs() }
    val temp = File.createTempFile("resource-", ".tmp", directory)
    try {
        var mime: String? = null
        if (entry.kind == "video" || entry.kind == "tex") {
            openPackage(context, path, root).use { pkg ->
                val span = NativeRepkg.mediaRange(pkg.fd, version, index)
                if (span != null) {
                    mime = if (entry.path.endsWith(".webm", true)) "video/webm" else if (entry.path.endsWith(".mov", true)) "video/quicktime" else "video/mp4"
                    ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(pkg.fileDescriptor)).use { input ->
                        input.channel.position(span[0])
                        temp.outputStream().use { output ->
                            var remaining = span[1]
                            val buffer = ByteArray(1024 * 1024)
                            while (remaining > 0) {
                                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                                check(count > 0) { "Incomplete resource" }
                                output.write(buffer, 0, count)
                                remaining -= count
                            }
                        }
                    }
                }
            }
        }
        if (mime == null) {
            val bytes = readResource(context, path, root, version, index)
            if (bytes.size >= 8 && String(bytes, 4, 4, Charsets.US_ASCII) == "ftyp") {
                mime = "video/mp4"; temp.writeBytes(bytes)
            } else {
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                check(options.outWidth > 0 && options.outHeight > 0)
                mime = checkNotNull(options.outMimeType)
                temp.writeBytes(bytes)
            }
        }
        val extension = when (mime) { "video/mp4" -> "mp4"; "video/webm" -> "webm"; "video/quicktime" -> "mov"; "image/jpeg" -> "jpg"; "image/gif" -> "gif"; "image/webp" -> "webp"; "image/bmp" -> "bmp"; else -> "png" }
        val named = File(directory, temp.nameWithoutExtension + "." + extension)
        check(temp.renameTo(named))
        named to checkNotNull(mime)
    } catch (error: Throwable) {
        temp.delete()
        throw error
    }
}

private suspend fun saveResourceAlbum(context: Context, file: File, mime: String, name: String) = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    val video = mime.startsWith("video/")
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name.substringBeforeLast('.') + "." + file.extension)
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, if (video) "Movies/RePKG-GUI" else "Pictures/RePKG-GUI")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = checkNotNull(resolver.insert(if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
    try {
        checkNotNull(resolver.openOutputStream(uri)).use { output -> file.inputStream().use { it.copyTo(output) } }
        values.clear(); values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
    } catch (error: Throwable) {
        resolver.delete(uri, null, null)
        throw error
    }
}

private fun elapsed(ms: Int): String = (ms / 60000).toString() + ":" + (ms / 1000 % 60).toString().padStart(2, '0')

@Composable
private fun Playback(media: MediaPlayer, video: Boolean, ratio: Float) {
    var position by remember { mutableIntStateOf(0) }
    var seeking by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    val duration = remember { media.duration.coerceAtLeast(1) }
    LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_PAUSE) {
        if (playing) media.pause()
        playing = false
    }
    LaunchedEffect(playing) {
        while (playing) {
            kotlinx.coroutines.delay(200)
            if (!seeking) position = media.currentPosition.coerceIn(0, duration)
            playing = media.isPlaying
        }
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (video) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                AndroidView(
                    modifier = Modifier.aspectRatio(ratio),
                    factory = { context ->
                        SurfaceView(context).apply {
                            holder.addCallback(object : SurfaceHolder.Callback {
                                override fun surfaceCreated(holder: SurfaceHolder) { media.setDisplay(holder) }
                                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
                                override fun surfaceDestroyed(holder: SurfaceHolder) { runCatching { media.setDisplay(null) } }
                            })
                        }
                    }
                )
            }
        }
        Slider(value = position.toFloat(), valueRange = 0f..duration.toFloat(),
            onValueChange = { seeking = true; position = it.toInt() },
            onValueChangeFinished = {
                media.seekTo(position.toLong(), MediaPlayer.SEEK_CLOSEST)
                seeking = false
            })
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilledTonalButton(onClick = {
                if (playing) media.pause() else media.start()
                playing = !playing
            }) { Text(stringResource(if (playing) R.string.resources_pause else R.string.resources_play)) }
            Spacer(Modifier.width(12.dp))
            Text(elapsed(position) + " / " + elapsed(duration))
        }
    }
}
