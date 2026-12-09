package com.naihe.repkggui.service

import android.app.NotificationManager
import com.naihe.repkggui.R
import java.math.BigInteger

internal object ExtractionNotificationSpec {
    const val LIVE_UPDATES_API = 36
    private const val CHIP_LIMIT = 7

    data class Progress(val percent: Int, val indeterminate: Boolean, val chipText: String)

    enum class Completion { NONE, STANDARD, LIVE_UPDATE }

    fun completionIcon(hasErrors: Boolean): Int =
        if (hasErrors) R.drawable.ic_stat_extract_error else R.drawable.ic_stat_extract_done

    fun chipLabel(label: String): String = label.take(CHIP_LIMIT)

    fun progress(
        currentFileIndex: Int,
        totalFiles: Int,
        currentEntry: Int,
        totalEntries: Int,
        extractingLabel: String
    ): Progress {
        val entriesKnown = totalEntries > 0
        val entry = if (entriesKnown) currentEntry.coerceIn(0, totalEntries) else 0
        if (totalFiles <= 1) {
            return if (entriesKnown) determinate((entry * 100L / totalEntries).toInt())
            else Progress(0, true, chipLabel(extractingLabel))
        }

        val completedFiles = currentFileIndex.coerceAtLeast(1).minus(1).coerceAtMost(totalFiles)
        if (entriesKnown) {
            val totalWork = totalFiles.toLong() * totalEntries
            val completedWork = (completedFiles.toLong() * totalEntries + entry).coerceAtMost(totalWork)
            val percent = if (completedWork <= Long.MAX_VALUE / 100L) {
                (completedWork * 100L / totalWork).toInt()
            } else {
                (BigInteger.valueOf(completedWork) * BigInteger.valueOf(100L) / BigInteger.valueOf(totalWork)).toInt()
            }
            return determinate(percent)
        }
        if (completedFiles > 0) return determinate((completedFiles * 100L / totalFiles).toInt())

        val fileCount = "${currentFileIndex.coerceIn(1, totalFiles)}/$totalFiles"
        return Progress(0, true, if (fileCount.length <= CHIP_LIMIT) fileCount else chipLabel(extractingLabel))
    }

    fun completion(
        cancelled: Boolean,
        appInForeground: Boolean,
        sdkInt: Int,
        promotionAvailable: Boolean,
        channelImportance: Int?
    ): Completion {
        if (cancelled) return Completion.NONE
        val canPromote = sdkInt >= LIVE_UPDATES_API && promotionAvailable &&
            channelImportance != null && channelImportance > NotificationManager.IMPORTANCE_MIN
        return when {
            canPromote -> Completion.LIVE_UPDATE
            appInForeground -> Completion.NONE
            else -> Completion.STANDARD
        }
    }

    fun initialChannelImportance(legacyChannelImportance: Int?): Int =
        if (legacyChannelImportance == NotificationManager.IMPORTANCE_NONE) NotificationManager.IMPORTANCE_NONE
        else NotificationManager.IMPORTANCE_DEFAULT

    fun shouldClearFinished(isRunning: Boolean, hasActiveResult: Boolean = false): Boolean =
        !isRunning && !hasActiveResult

    private fun determinate(percent: Int): Progress {
        val bounded = percent.coerceIn(0, 100)
        return Progress(bounded, false, "$bounded%")
    }
}
