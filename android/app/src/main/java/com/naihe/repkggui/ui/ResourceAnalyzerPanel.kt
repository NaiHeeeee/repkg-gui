package com.naihe.repkggui.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.naihe.repkggui.R
import com.naihe.repkggui.core.AssetDependencyDto
import com.naihe.repkggui.core.PackFormatting
import com.naihe.repkggui.core.PackageAnalysisDto
import com.naihe.repkggui.core.TextureResolutionInfoDto
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

private data class AndroidDepGroup(
    val source: String,
    val sourceIndex: Int?,
    val edges: List<AssetDependencyDto>,
    val builtinCount: Int,
    val missingCount: Int
)

private fun kindTintColor(kind: String): Color = when (kind) {
    "tex" -> Color(0xFFD97757)
    "video" -> Color(0xFF7A8FC7)
    "audio" -> Color(0xFF78A67B)
    "image" -> Color(0xFFC79A52)
    "text" -> Color(0xFF9F82B8)
    else -> Color(0xFF8C867A)
}

private fun formatShare(part: Long, total: Long): String {
    if (total <= 0L || part <= 0L) return "0%"
    val pct = part.toDouble() / total.toDouble() * 100.0
    return if (pct < 0.1) "<0.1%" else String.format(Locale.US, "%.1f%%", pct)
}

private fun effectiveTexVram(tex: TextureResolutionInfoDto): Long {
    if (tex.estimatedVramBytes > 0L) return tex.estimatedVramBytes
    val tw = if (tex.textureWidth > 0) tex.textureWidth else tex.width
    val th = if (tex.textureHeight > 0) tex.textureHeight else tex.height
    return tw.toLong() * th.toLong() * 4L
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ResourceAnalyzerPanel(
    analysis: PackageAnalysisDto,
    section: Int,
    onSectionChange: (Int) -> Unit,
    onSelectEntry: (Int) -> Unit,
    onSelectUnused: (List<Int>) -> Unit,
    modifier: Modifier = Modifier
) {
    var texQuery by remember(analysis) { mutableStateOf("") }
    var texSort by remember(analysis) { mutableIntStateOf(0) } // 0=pixels, 1=vram, 2=size
    var depQuery by remember(analysis) { mutableStateOf("") }
    var depStatus by remember(analysis) { mutableStateOf("all") }

    val totalVram = remember(analysis) {
        if (analysis.totalVramBytes > 0L) analysis.totalVramBytes
        else analysis.textures.sumOf { effectiveTexVram(it) }
    }
    val depCounts = remember(analysis) {
        var resolved = 0
        var builtin = 0
        var missing = 0
        for (edge in analysis.dependencies) {
            when (edge.effectiveStatus()) {
                "resolved" -> resolved++
                "builtin" -> builtin++
                else -> missing++
            }
        }
        Triple(resolved, builtin, missing)
    }

    val allDepGroups = remember(analysis) {
        analysis.dependencies.groupBy { it.source }.map { (source, edges) ->
            AndroidDepGroup(
                source = source,
                sourceIndex = edges.firstNotNullOfOrNull { it.sourceIndex },
                edges = edges,
                builtinCount = edges.count { it.effectiveStatus() == "builtin" },
                missingCount = edges.count { it.effectiveStatus() == "missing" }
            )
        }
    }
    var expandedSources by remember(analysis) {
        val initial = if (allDepGroups.size <= 5) allDepGroups.map { it.source }.toSet()
        else allDepGroups.take(2).map { it.source }.toSet()
        mutableStateOf(initial)
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Compact 2x2 Summary Strip
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AnalyzerKpiTile(
                    title = "${analysis.magic} · ${analysis.totalEntries}",
                    value = PackFormatting.formatSize(analysis.totalBytes),
                    subtitle = stringResource(R.string.analyze_sizes),
                    active = section == 0,
                    onClick = { onSectionChange(0) },
                    modifier = Modifier.weight(1f)
                )
                AnalyzerKpiTile(
                    title = "${stringResource(R.string.analyze_textures)} (${analysis.textures.size})",
                    value = PackFormatting.formatSize(totalVram),
                    subtitle = stringResource(R.string.analyze_est_vram, PackFormatting.formatSize(totalVram)),
                    active = section == 1,
                    onClick = { onSectionChange(1) },
                    modifier = Modifier.weight(1f)
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AnalyzerKpiTile(
                    title = stringResource(R.string.analyze_dependencies),
                    value = analysis.dependencies.size.toString(),
                    subtitle = stringResource(
                        R.string.analyze_dep_counts,
                        depCounts.first,
                        depCounts.second,
                        depCounts.third
                    ),
                    active = section == 2,
                    highlightError = depCounts.third > 0,
                    onClick = { onSectionChange(2) },
                    modifier = Modifier.weight(1f)
                )
                AnalyzerKpiTile(
                    title = stringResource(R.string.analyze_unused),
                    value = if (!analysis.graphComplete) "—" else if (analysis.unusedEntries.isEmpty()) "0" else PackFormatting.formatSize(analysis.unusedBytes),
                    subtitle = if (analysis.unusedEntries.isEmpty()) {
                        if (analysis.graphComplete) "0%" else "—"
                    } else {
                        "${analysis.unusedEntries.size} · ${formatShare(analysis.unusedBytes, analysis.totalBytes)}"
                    },
                    active = section == 3,
                    onClick = { onSectionChange(3) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                0 to stringResource(R.string.analyze_sizes),
                1 to "${stringResource(R.string.analyze_textures)} (${analysis.textures.size})",
                2 to "${stringResource(R.string.analyze_dependencies)} (${analysis.dependencies.size})",
                3 to "${stringResource(R.string.analyze_unused)} (${analysis.unusedEntries.size})"
            ).forEach { (idx, label) ->
                FilterChip(
                    selected = section == idx,
                    onClick = { onSectionChange(idx) },
                    label = { Text(label) }
                )
            }
        }

        when (section) {
            0 -> {
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (analysis.sizeByKind.isNotEmpty() && analysis.totalBytes > 0L) {
                        item {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .height(10.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                horizontalArrangement = Arrangement.spacedBy(1.dp)
                            ) {
                                analysis.sizeByKind.forEach { bucket ->
                                    val w = (bucket.bytes.toFloat() / analysis.totalBytes.toFloat()).coerceAtLeast(0.02f)
                                    Box(
                                        Modifier
                                            .weight(w)
                                            .fillMaxHeight()
                                            .background(kindTintColor(bucket.kind))
                                    )
                                }
                            }
                        }
                    }
                    items(analysis.sizeByKind) { bucket ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(kindTintColor(bucket.kind))
                            )
                            Text(
                                "${bucket.kind.uppercase()} · ${bucket.count}",
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.labelMedium
                            )
                            Text(
                                "${PackFormatting.formatSize(bucket.bytes)} (${formatShare(bucket.bytes, analysis.totalBytes)})",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (analysis.sizeByFolder.isNotEmpty()) {
                        item {
                            Text(
                                stringResource(R.string.analyze_folder_distribution),
                                Modifier.padding(top = 6.dp),
                                style = MaterialTheme.typography.titleSmall
                            )
                        }
                        items(analysis.sizeByFolder) { bucket ->
                            val frac = if (analysis.totalBytes > 0L) {
                                (bucket.bytes.toFloat() / analysis.totalBytes.toFloat()).coerceIn(0.02f, 1f)
                            } else 0f
                            val label = if (bucket.folder.isEmpty()) stringResource(R.string.analyze_root_folder) else "${bucket.folder}/"
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(
                                        "$label · ${bucket.count}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    Text(
                                        "${PackFormatting.formatSize(bucket.bytes)} (${formatShare(bucket.bytes, analysis.totalBytes)})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                    item {
                        Text(
                            stringResource(R.string.analyze_largest_files),
                            Modifier.padding(top = 6.dp),
                            style = MaterialTheme.typography.titleSmall
                        )
                    }
                    itemsIndexed(analysis.largestEntries) { idx, ref ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onSelectEntry(ref.index) }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "#${idx + 1}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                ref.path,
                                Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace
                            )
                            Text(
                                PackFormatting.formatSize(ref.size),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            1 -> {
                if (analysis.textures.isNotEmpty()) {
                    OutlinedTextField(
                        value = texQuery,
                        onValueChange = { texQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Rounded.Search, null) },
                        trailingIcon = if (texQuery.isBlank()) null else ({
                            IconButton(onClick = { texQuery = "" }) { Icon(Icons.Rounded.Close, null) }
                        }),
                        shape = MaterialTheme.shapes.large,
                        placeholder = { Text(stringResource(R.string.analyze_search_textures), maxLines = 1) }
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            0 to stringResource(R.string.analyze_sort_pixels),
                            1 to stringResource(R.string.analyze_sort_vram),
                            2 to stringResource(R.string.analyze_sort_size)
                        ).forEach { (id, label) ->
                            FilterChip(selected = texSort == id, onClick = { texSort = id }, label = { Text(label) })
                        }
                    }
                }
                val filteredTextures = remember(analysis.textures, texQuery, texSort) {
                    val term = texQuery.trim().lowercase(Locale.ROOT)
                    analysis.textures
                        .filter { tex ->
                            term.isEmpty() ||
                                tex.path.lowercase(Locale.ROOT).contains(term) ||
                                tex.format.lowercase(Locale.ROOT).contains(term) ||
                                "${tex.width}x${tex.height}".contains(term)
                        }
                        .sortedWith(
                            when (texSort) {
                                1 -> compareByDescending<TextureResolutionInfoDto> { effectiveTexVram(it) }
                                    .thenByDescending { it.size }
                                2 -> compareByDescending<TextureResolutionInfoDto> { it.size }
                                    .thenByDescending { effectiveTexVram(it) }
                                else -> compareByDescending<TextureResolutionInfoDto> { it.width.toLong() * it.height.toLong() }
                                    .thenByDescending { it.size }
                            }
                        )
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (analysis.textures.isEmpty()) {
                        item { Text(stringResource(R.string.resources_empty)) }
                    } else if (filteredTextures.isEmpty()) {
                        item { Text(stringResource(R.string.analyze_no_matches), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    items(filteredTextures, key = { it.index }) { tex ->
                        val vram = effectiveTexVram(tex)
                        val maxDim = max(tex.width, tex.height)
                        val tier = when {
                            maxDim >= 3840 -> "4K"
                            maxDim >= 2048 -> "2K"
                            else -> null
                        }
                        val hasPad = tex.textureWidth > 0 && tex.textureHeight > 0 &&
                            (tex.textureWidth != tex.width || tex.textureHeight != tex.height)
                        val padPct = if (hasPad) {
                            val tpx = tex.textureWidth.toDouble() * tex.textureHeight.toDouble()
                            val ipx = tex.width.toDouble() * tex.height.toDouble()
                            if (tpx > ipx && tpx > 0) ((1.0 - ipx / tpx) * 100.0).roundToInt() else 0
                        } else 0

                        Surface(
                            tonalElevation = 1.dp,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth().clickable { onSelectEntry(tex.index) }
                        ) {
                            Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        tex.path,
                                        Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    if (tier != null) {
                                        StatusBadge(tier, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
                                    }
                                    if (padPct >= 35 && tex.textureWidth.toLong() * tex.textureHeight.toLong() >= 256L * 256L) {
                                        StatusBadge(
                                            stringResource(R.string.analyze_padding_waste, padPct),
                                            MaterialTheme.colorScheme.errorContainer,
                                            MaterialTheme.colorScheme.onErrorContainer
                                        )
                                    }
                                }
                                Text(
                                    buildString {
                                        append("${tex.width}×${tex.height}")
                                        if (hasPad) append(" (${tex.textureWidth}×${tex.textureHeight})")
                                        append(" · ${tex.format}")
                                        if (tex.lz4) append(" · LZ4")
                                        if (tex.isGif && tex.frameCount > 1) append(" · ${tex.frameCount}f")
                                        append(" · ${stringResource(R.string.analyze_est_vram, PackFormatting.formatSize(vram))}")
                                        append(" · ${PackFormatting.formatSize(tex.size)}")
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            2 -> {
                if (analysis.dependencies.isNotEmpty()) {
                    OutlinedTextField(
                        value = depQuery,
                        onValueChange = { depQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Rounded.Search, null) },
                        trailingIcon = if (depQuery.isBlank()) null else ({
                            IconButton(onClick = { depQuery = "" }) { Icon(Icons.Rounded.Close, null) }
                        }),
                        shape = MaterialTheme.shapes.large,
                        placeholder = { Text(stringResource(R.string.analyze_search_deps), maxLines = 1) }
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "all" to "${stringResource(R.string.analyze_status_all)} (${analysis.dependencies.size})",
                            "resolved" to "${stringResource(R.string.analyze_status_resolved)} (${depCounts.first})",
                            "builtin" to "${stringResource(R.string.analyze_status_builtin)} (${depCounts.second})",
                            "missing" to "${stringResource(R.string.analyze_status_missing)} (${depCounts.third})"
                        ).forEach { (id, label) ->
                            FilterChip(
                                selected = depStatus == id,
                                onClick = { depStatus = id },
                                label = { Text(label) }
                            )
                        }
                    }
                }
                val filteredGroups = remember(analysis.dependencies, depQuery, depStatus) {
                    val term = depQuery.trim().lowercase(Locale.ROOT)
                    analysis.dependencies
                        .filter { edge ->
                            (depStatus == "all" || edge.effectiveStatus() == depStatus) &&
                                (term.isEmpty() ||
                                    edge.source.lowercase(Locale.ROOT).contains(term) ||
                                    edge.target.lowercase(Locale.ROOT).contains(term))
                        }
                        .groupBy { it.source }
                        .map { (source, edges) ->
                            AndroidDepGroup(
                                source = source,
                                sourceIndex = edges.firstNotNullOfOrNull { it.sourceIndex },
                                edges = edges,
                                builtinCount = edges.count { it.effectiveStatus() == "builtin" },
                                missingCount = edges.count { it.effectiveStatus() == "missing" }
                            )
                        }
                }
                val autoExpand = depQuery.isNotBlank() || depStatus != "all"

                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (analysis.dependencies.isEmpty()) {
                        item { Text(stringResource(R.string.analyze_no_dependencies)) }
                    } else if (filteredGroups.isEmpty()) {
                        item { Text(stringResource(R.string.analyze_no_matches), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    items(filteredGroups, key = { it.source }) { group ->
                        val expanded = autoExpand || group.source in expandedSources
                        Surface(
                            tonalElevation = 1.dp,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            expandedSources = if (group.source in expandedSources) {
                                                expandedSources - group.source
                                            } else {
                                                expandedSources + group.source
                                            }
                                        }
                                        .padding(horizontal = 8.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        if (expanded) Icons.Rounded.KeyboardArrowDown else Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    val srcMod = if (group.sourceIndex != null) {
                                        Modifier.weight(1f).clickable { onSelectEntry(group.sourceIndex) }
                                    } else {
                                        Modifier.weight(1f)
                                    }
                                    Text(
                                        group.source,
                                        srcMod,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    if (group.missingCount > 0) {
                                        StatusBadge(
                                            "${group.missingCount}",
                                            MaterialTheme.colorScheme.errorContainer,
                                            MaterialTheme.colorScheme.onErrorContainer
                                        )
                                    }
                                    StatusBadge(
                                        "${group.edges.size}",
                                        MaterialTheme.colorScheme.surfaceVariant,
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (expanded) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                    group.edges.forEach { edge ->
                                        val status = edge.effectiveStatus()
                                        val rowMod = if (edge.targetIndex != null) {
                                            Modifier.fillMaxWidth().clickable { onSelectEntry(edge.targetIndex) }
                                        } else {
                                            Modifier.fillMaxWidth()
                                        }
                                        Row(
                                            rowMod.padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text("→", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(
                                                edge.target,
                                                Modifier.weight(1f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontFamily = FontFamily.Monospace,
                                                color = when (status) {
                                                    "resolved" -> MaterialTheme.colorScheme.primary
                                                    "missing" -> MaterialTheme.colorScheme.error
                                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                }
                                            )
                                            val (bg, fg, label) = when (status) {
                                                "resolved" -> Triple(
                                                    MaterialTheme.colorScheme.primaryContainer,
                                                    MaterialTheme.colorScheme.onPrimaryContainer,
                                                    stringResource(R.string.analyze_status_resolved)
                                                )
                                                "builtin" -> Triple(
                                                    MaterialTheme.colorScheme.surfaceVariant,
                                                    MaterialTheme.colorScheme.onSurfaceVariant,
                                                    stringResource(R.string.analyze_status_builtin)
                                                )
                                                else -> Triple(
                                                    MaterialTheme.colorScheme.errorContainer,
                                                    MaterialTheme.colorScheme.onErrorContainer,
                                                    stringResource(R.string.analyze_status_missing)
                                                )
                                            }
                                            StatusBadge(label, bg, fg)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            else -> {
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!analysis.hasSceneJson) {
                        item { Text(stringResource(R.string.analyze_no_scene_root), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    } else if (!analysis.graphComplete) {
                        item { Text(stringResource(R.string.analyze_incomplete_graph), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    } else if (analysis.unusedEntries.isEmpty()) {
                        item { Text(stringResource(R.string.analyze_no_unused), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    } else {
                        item {
                            Surface(
                                tonalElevation = 1.dp,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        stringResource(
                                            R.string.analyze_unused_summary,
                                            analysis.unusedEntries.size,
                                            PackFormatting.formatSize(analysis.unusedBytes)
                                        ),
                                        Modifier.weight(1f),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    OutlinedButton(onClick = { onSelectUnused(analysis.unusedEntries.map { it.index }) }) {
                                        Text(stringResource(R.string.analyze_select_unused), style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                        items(analysis.unusedEntries, key = { it.index }) { ref ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectEntry(ref.index) }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                StatusBadge(
                                    ref.kind.uppercase(),
                                    MaterialTheme.colorScheme.surfaceVariant,
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    ref.path,
                                    Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace
                                )
                                Text(
                                    PackFormatting.formatSize(ref.size),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AnalyzerKpiTile(
    title: String,
    value: String,
    subtitle: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    highlightError: Boolean = false
) {
    val shape = RoundedCornerShape(12.dp)
    val borderColor = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    val containerColor = if (active) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    }
    Column(
        modifier
            .clip(shape)
            .background(containerColor)
            .border(1.dp, borderColor, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(
            title,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        Text(
            value,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = if (highlightError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun StatusBadge(label: String, bg: Color, fg: Color) {
    Box(
        Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = fg, maxLines = 1)
    }
}
