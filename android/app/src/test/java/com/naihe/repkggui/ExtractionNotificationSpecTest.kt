package com.naihe.repkggui

import android.app.NotificationManager
import com.naihe.repkggui.service.ExtractionNotificationSpec
import com.naihe.repkggui.service.ExtractionNotificationSpec.Completion
import com.naihe.repkggui.service.ExtractionNotificationSpec.Progress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtractionNotificationSpecTest {
    @Test
    fun singleFileSwitchesFromUnknownToBoundedEntryProgress() {
        assertEquals(Progress(0, true, "Extract"), progress(1, 1, 0, 0))
        assertEquals(Progress(0, true, "Extract"), progress(1, 0, 1, -1))
        assertEquals(Progress(33, false, "33%"), progress(1, 1, 1, 3))
        assertEquals(Progress(0, false, "0%"), progress(1, 1, -1, 3))
        assertEquals(Progress(100, false, "100%"), progress(1, 1, 4, 3))
        assertEquals(Progress(100, false, "100%"), progress(1, 1, Int.MAX_VALUE, Int.MAX_VALUE))
    }

    @Test
    fun batchKeepsOverallProgressWhileTheNextFileLoads() {
        assertEquals(Progress(0, true, "1/4"), progress(1, 4, 0, 0))
        assertEquals(Progress(12, false, "12%"), progress(1, 4, 1, 2))
        assertEquals(Progress(25, false, "25%"), progress(1, 4, 2, 2))
        assertEquals(Progress(25, false, "25%"), progress(2, 4, 0, 0))
        assertEquals(Progress(37, false, "37%"), progress(2, 4, 1, 2))
        assertEquals(Progress(100, false, "100%"), progress(4, 4, 2, 2))
        assertEquals(Progress(0, true, "1/4"), progress(Int.MIN_VALUE, 4, 0, 0))
        assertEquals(Progress(100, false, "100%"), progress(8, 4, 2, 2))
    }

    @Test
    fun batchProgressPreservesExactIntegerPercentages() {
        assertEquals(Progress(29, false, "29%"), progress(29, 100, 1, 1))
        assertEquals(Progress(57, false, "57%"), progress(57, 100, 1, 1))
        assertEquals(Progress(70, false, "70%"), progress(7, 10, 1, 1))
    }

    @Test
    fun batchProgressAvoidsOverflowForMaximumCounts() {
        assertEquals(Progress(49, false, "49%"), progress(Int.MAX_VALUE / 2, Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE))
        assertEquals(Progress(100, false, "100%"), progress(Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE))
    }

    @Test
    fun chipTextFitsSevenCharactersForLargeBatchesAndLabels() {
        assertEquals(Progress(0, true, "1/12345"), progress(1, 12345, 0, 0))
        assertEquals(Progress(0, true, "Extract"), progress(1, 123456, 0, 0))
        assertEquals(Progress(21, false, "21%"), progress(1234, 5678, 0, 0))
        assertEquals("Extract", ExtractionNotificationSpec.progress(1, 1, 0, 0, "Extracting").chipText)
        assertEquals("Finishe", ExtractionNotificationSpec.chipLabel("Finished"))
        assertEquals("エラー有", ExtractionNotificationSpec.chipLabel("エラー有"))
    }

    @Test
    fun completionIconMatchesErrorState() {
        assertEquals(R.drawable.ic_stat_extract_done, ExtractionNotificationSpec.completionIcon(hasErrors = false))
        assertEquals(R.drawable.ic_stat_extract_error, ExtractionNotificationSpec.completionIcon(hasErrors = true))
    }

    @Test
    fun completionShowsLiveUpdateInForegroundAndSuppressesStandardOrCancelled() {
        for (sdk in 31..35) {
            assertEquals(Completion.NONE, ExtractionNotificationSpec.completion(true, false, sdk, true, NotificationManager.IMPORTANCE_DEFAULT))
            assertEquals(Completion.NONE, ExtractionNotificationSpec.completion(false, true, sdk, true, NotificationManager.IMPORTANCE_DEFAULT))
        }
        for (sdk in 36..37) {
            assertEquals(Completion.NONE, ExtractionNotificationSpec.completion(true, false, sdk, true, NotificationManager.IMPORTANCE_DEFAULT))
            assertEquals(Completion.NONE, ExtractionNotificationSpec.completion(true, true, sdk, true, NotificationManager.IMPORTANCE_DEFAULT))
            // Promoted Live Updates ("岛") also display when the app is open in foreground
            assertEquals(Completion.LIVE_UPDATE, ExtractionNotificationSpec.completion(false, true, sdk, true, NotificationManager.IMPORTANCE_DEFAULT))
            // Without Live Update promotion, foreground still suppresses standard shade notifications
            assertEquals(Completion.NONE, ExtractionNotificationSpec.completion(false, true, sdk, false, NotificationManager.IMPORTANCE_DEFAULT))
            assertEquals(Completion.NONE, ExtractionNotificationSpec.completion(false, true, sdk, true, NotificationManager.IMPORTANCE_MIN))
        }
    }

    @Test
    fun backgroundCompletionUsesLiveUpdateOnlyWhenPromotionIsAvailable() {
        for (sdk in 31..35) {
            assertEquals(Completion.STANDARD, ExtractionNotificationSpec.completion(false, false, sdk, true, NotificationManager.IMPORTANCE_LOW))
        }
        for (sdk in 36..37) {
            assertEquals(Completion.LIVE_UPDATE, ExtractionNotificationSpec.completion(false, false, sdk, true, NotificationManager.IMPORTANCE_LOW))
            assertEquals(Completion.STANDARD, ExtractionNotificationSpec.completion(false, false, sdk, false, NotificationManager.IMPORTANCE_LOW))
        }
    }

    @Test
    fun completionFallsBackToStandardForMinBlockedOrMissingChannel() {
        for (importance in listOf(NotificationManager.IMPORTANCE_MIN, NotificationManager.IMPORTANCE_NONE, null)) {
            assertEquals(Completion.STANDARD, ExtractionNotificationSpec.completion(false, false, 36, true, importance))
        }
    }

    @Test
    fun initialChannelImportanceCarriesOverOnlyAnExplicitLegacyBlock() {
        assertEquals(
            NotificationManager.IMPORTANCE_NONE,
            ExtractionNotificationSpec.initialChannelImportance(NotificationManager.IMPORTANCE_NONE)
        )
        assertEquals(
            NotificationManager.IMPORTANCE_DEFAULT,
            ExtractionNotificationSpec.initialChannelImportance(NotificationManager.IMPORTANCE_MIN)
        )
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, ExtractionNotificationSpec.initialChannelImportance(null))
    }

    @Test
    fun foregroundReturnClearsFinishedNotificationOnlyWhenIdle() {
        assertFalse(ExtractionNotificationSpec.shouldClearFinished(isRunning = true))
        assertFalse(ExtractionNotificationSpec.shouldClearFinished(isRunning = false, hasActiveResult = true))
        assertTrue(ExtractionNotificationSpec.shouldClearFinished(isRunning = false, hasActiveResult = false))
    }

    private fun progress(file: Int, files: Int, entry: Int, entries: Int): Progress =
        ExtractionNotificationSpec.progress(file, files, entry, entries, "Extract")
}
