package com.naihe.repkggui.core

import java.io.File
import java.util.Locale

data class PackMediaItem(
    val path: String,
    val name: String,
    val sizeBytes: Long,
    val cached: Boolean = false
)

internal class PackRetryInputs {
    private val snapshots = linkedMapOf<Long, List<PackMediaItem>>()

    @Synchronized
    fun remember(batch: Long, items: List<PackMediaItem>): List<PackMediaItem> =
        items.toList().also { snapshots[batch] = it }

    @Synchronized
    fun remove(batch: Long): List<PackMediaItem> = snapshots.remove(batch).orEmpty()

    @Synchronized
    fun all(): List<PackMediaItem> = snapshots.values.flatten()

    @Synchronized
    fun deletable(items: List<PackMediaItem>): List<String> {
        val retained = snapshots.values.flatten().map { it.path }.toSet()
        return items.filter { it.cached && it.path !in retained }.map { it.path }.distinct()
    }
}

data class PackUiState(
    val isRunning: Boolean = false,
    val current: Int = 0,
    val total: Int = 0,
    val entryPath: String = "",
    val resultSummary: String = "",
    val lastOutputDir: String = "",
    val error: String? = null
)

data class StagedReplacement(
    val index: Int,
    val sourcePath: String,
    val displayName: String,
    val encode: Boolean,
    val format: Int = 0,
    val lz4: Boolean = true,
    val noGif: Boolean = false,
    val cached: Boolean = false
)

object PackFormatting {
    const val MAX_PACKAGE_BYTES: Long = 2_147_483_647L

    fun formatSize(bytes: Long): String {
        if (bytes < 0L) return "—"
        return when {
            bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GiB", bytes / (1024.0 * 1024.0 * 1024.0))
            bytes >= 1024L * 1024L -> String.format(Locale.US, "%.2f MiB", bytes / (1024.0 * 1024.0))
            bytes >= 1024L -> String.format(Locale.US, "%.1f KiB", bytes / 1024.0)
            else -> "$bytes B"
        }
    }

    fun formatSizeReport(inputBytes: Long, outputBytes: Long): String {
        val ratio = if (inputBytes > 0L) {
            String.format(Locale.US, " (%.1f%%)", outputBytes.toDouble() / inputBytes.toDouble() * 100.0)
        } else {
            ""
        }
        return "${formatSize(inputBytes)} → ${formatSize(outputBytes)}$ratio"
    }

    fun formatBatchResult(
        summary: String,
        report: PackMediaReportDto,
        cancelledLabel: String
    ): String {
        val lines = mutableListOf<String>()
        lines.add(if (report.cancelled) "$summary · $cancelledLabel" else summary)
        if (report.completed > 0) {
            lines.add(formatSizeReport(report.inputBytes, report.outputBytes))
        }
        lines.addAll(report.errors.filter { it.isNotBlank() })
        return lines.joinToString("\n")
    }

    fun presetFor(format: Int, lz4: Boolean, noGif: Boolean): String = when {
        noGif -> "custom"
        format == 0 && lz4 -> "lossless"
        format == 0 && !lz4 -> "raw"
        format == 1 && lz4 -> "rgb"
        else -> "custom"
    }

    fun applyPreset(preset: String): Triple<Int, Boolean, Boolean>? = when (preset) {
        "lossless" -> Triple(0, true, false)
        "raw" -> Triple(0, false, false)
        "rgb" -> Triple(1, true, false)
        else -> null
    }

    fun resolveUniqueOutputFile(outputDir: String, baseName: String, ext: String): File {
        val cleanBase = baseName.trim().removeSuffix(".$ext").ifBlank { "packed" }
            .replace(Regex("[\\\\/:*?\"<>|\\u0000]"), "_")
        val dir = File(outputDir)
        var candidate = File(dir, "$cleanBase.$ext")
        var suffix = 1
        while (candidate.exists()) {
            candidate = File(dir, "${cleanBase}_$suffix.$ext")
            suffix++
        }
        return candidate
    }
}
