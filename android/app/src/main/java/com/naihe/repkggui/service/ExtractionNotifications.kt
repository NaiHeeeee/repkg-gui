package com.naihe.repkggui.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import androidx.annotation.MainThread
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.naihe.repkggui.MainActivity
import com.naihe.repkggui.R
import com.naihe.repkggui.core.AppSettings
import com.naihe.repkggui.service.ExtractionNotificationSpec.Completion
import com.naihe.repkggui.service.ExtractionNotificationSpec.LIVE_UPDATES_API
import com.naihe.repkggui.ui.theme.resolveNotificationColors
import java.util.UUID

@MainThread
internal class ExtractionNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private var lastRunning: RunningSnapshot? = null
    private var lastImportRunning: RunningSnapshot? = null
    private var runningChannelId = CHANNEL_ID

    private data class RunningSnapshot(
        val title: String,
        val text: String,
        val progress: ExtractionNotificationSpec.Progress,
        val accentArgb: Int
    )

    fun ensureChannel() {
        val importance = manager.getNotificationChannel(CHANNEL_ID)?.importance
            ?: ExtractionNotificationSpec.initialChannelImportance(
                manager.getNotificationChannel(LEGACY_CHANNEL_ID)?.importance
            )
        val channel = NotificationChannel(CHANNEL_ID, context.getString(R.string.notif_channel_tasks_name), importance).apply {
            description = context.getString(R.string.notif_channel_tasks_desc)
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        runCatching { manager.createNotificationChannel(channel) }
    }

    fun startRunning(state: ExtractionState, batchId: Long, settings: AppSettings): Notification {
        clearFinished(context)
        runningChannelId = resolveRunningChannelId()
        val snapshot = runningSnapshot(state, settings)
        return buildRunning(snapshot, cancelPendingIntent(batchId)).also { lastRunning = snapshot }
    }

    fun updateRunning(state: ExtractionState, batchId: Long, settings: AppSettings) {
        val snapshot = runningSnapshot(state, settings)
        if (snapshot == lastRunning) return
        lastRunning = snapshot
        post(NOTIF_ID_RUNNING) { buildRunning(snapshot, cancelPendingIntent(batchId)) }
    }

    fun startRunningImport(state: LibraryImportState, batchId: Long, settings: AppSettings): Notification {
        clearImportFinished(context)
        runningChannelId = resolveRunningChannelId()
        val snapshot = runningImportSnapshot(state, settings)
        return buildRunning(snapshot, cancelImportPendingIntent(batchId)).also { lastImportRunning = snapshot }
    }

    fun updateRunningImport(state: LibraryImportState, batchId: Long, settings: AppSettings) {
        val snapshot = runningImportSnapshot(state, settings)
        if (snapshot == lastImportRunning) return
        lastImportRunning = snapshot
        post(NOTIF_ID_IMPORT_RUNNING) { buildRunning(snapshot, cancelImportPendingIntent(batchId)) }
    }

    private fun resolveRunningChannelId(): String =
        // Android can raise a new channel's importance on its first foreground-service post.
        if (manager.getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE &&
            manager.getNotificationChannel(LEGACY_CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE
        ) LEGACY_CHANNEL_ID else CHANNEL_ID

    fun postCompletion(state: ExtractionState, appInForeground: Boolean, settings: AppSettings) {
        val hasErrors = state.failedCount > 0
        val text = if (hasErrors) {
            context.getString(
                R.string.extract_done_with_errors_fmt,
                state.processedCount,
                state.failedCount,
                state.extractedFiles.size
            )
        } else {
            context.getString(R.string.extract_done_summary_fmt, state.processedCount, state.extractedFiles.size)
        }
        postCompletionNotification(
            notifId = NOTIF_ID_RESULT,
            title = context.getString(R.string.notif_title_done),
            text = text,
            hasErrors = hasErrors,
            cancelled = state.cancelled,
            appInForeground = appInForeground,
            settings = settings,
            clearPrevious = { clearFinished(context) }
        )
    }

    fun postImportCompletion(state: LibraryImportState, appInForeground: Boolean, settings: AppSettings) {
        val hasErrors = state.hasErrors()
        val text = formatLibraryImportSummary(context, state)
        postCompletionNotification(
            notifId = NOTIF_ID_IMPORT_RESULT,
            title = context.getString(if (state.batchError == null) R.string.notif_title_import_done else R.string.notif_title_import_failed),
            text = text,
            hasErrors = hasErrors,
            cancelled = state.cancelled,
            appInForeground = appInForeground,
            settings = settings,
            clearPrevious = { clearImportFinished(context) }
        )
    }

    private fun postCompletionNotification(
        notifId: Int,
        title: String,
        text: String,
        hasErrors: Boolean,
        cancelled: Boolean,
        appInForeground: Boolean,
        settings: AppSettings,
        clearPrevious: () -> Unit
    ) {
        val promotionAvailable = Build.VERSION.SDK_INT >= LIVE_UPDATES_API &&
            runCatching { manager.canPostPromotedNotifications() }.getOrDefault(false)
        val channelImportance = manager.getNotificationChannel(CHANNEL_ID)?.importance
        val completion = ExtractionNotificationSpec.completion(
            cancelled, appInForeground, Build.VERSION.SDK_INT, promotionAvailable, channelImportance
        )
        if (completion == Completion.NONE) return

        val colors = notificationColors(settings)
        val resultColor = if (hasErrors) colors.errorArgb else colors.successArgb
        val resultTag = UUID.randomUUID().toString()
        val icon = ExtractionNotificationSpec.completionIcon(hasErrors)
        val notification = if (completion == Completion.LIVE_UPDATE && Build.VERSION.SDK_INT >= LIVE_UPDATES_API) {
            val label = if (hasErrors) R.string.notif_chip_errors else R.string.notif_chip_done
            val liveUpdate = baseBuilder(icon, title, text, resultColor)
                .setOngoing(true)
                .applyLiveProgress(
                    ExtractionNotificationSpec.Progress(
                        100, false, ExtractionNotificationSpec.chipLabel(context.getString(label))
                    ),
                    resultColor
                )
                .addAction(0, context.getString(R.string.notif_action_dismiss), dismissPendingIntent(resultTag, notifId))
                .build()
            when {
                liveUpdate.hasPromotableCharacteristics() -> liveUpdate
                appInForeground -> return
                else -> baseBuilder(icon, title, text, resultColor).setAutoCancel(true).build()
            }
        } else {
            baseBuilder(icon, title, text, resultColor).setAutoCancel(true).build()
        }
        clearPrevious()
        post(notifId, resultTag) { notification }
    }

    private fun notificationColors(settings: AppSettings) = resolveNotificationColors(
        themeMode = settings.themeMode,
        customAccentArgb = settings.customAccentArgb,
        systemDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES,
        useDynamicColor = settings.useDynamicColor,
        dynamicSchemeProvider = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            { isDark -> if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context) }
        } else {
            null
        }
    )

    private fun runningSnapshot(state: ExtractionState, settings: AppSettings): RunningSnapshot {
        val accentArgb = notificationColors(settings).accentArgb
        val file = context.getString(
            R.string.extract_in_progress_fmt, state.currentFileIndex, state.totalFiles, state.currentFileName
        )
        val progress = ExtractionNotificationSpec.progress(
            state.currentFileIndex, state.totalFiles, state.currentEntryIndex, state.totalEntries,
            context.getString(R.string.notif_chip_extracting)
        )
        return if (state.totalEntries <= 0 && state.currentEntryPath.isEmpty()) {
            RunningSnapshot(context.getString(R.string.notif_title_running), file, progress, accentArgb)
        } else {
            val entry = context.getString(
                R.string.extract_entry_progress_fmt, state.currentEntryIndex, state.totalEntries, state.currentEntryPath
            )
            RunningSnapshot(file, entry, progress, accentArgb)
        }
    }

    private fun runningImportSnapshot(state: LibraryImportState, settings: AppSettings): RunningSnapshot {
        val accentArgb = notificationColors(settings).accentArgb
        val file = context.getString(
            R.string.library_importing_progress_fmt,
            state.currentFileIndex.coerceAtLeast(1),
            state.totalFiles.coerceAtLeast(1),
            state.currentFileName
        )
        val progress = ExtractionNotificationSpec.progress(
            currentFileIndex = state.currentFileIndex,
            totalFiles = state.totalFiles,
            currentEntry = if (state.currentFileHasByteProgress) state.currentFileProgressPermille else 0,
            totalEntries = if (state.currentFileHasByteProgress) 1000 else 0,
            extractingLabel = context.getString(R.string.notif_chip_importing)
        )
        return RunningSnapshot(context.getString(R.string.notif_title_importing), file, progress, accentArgb)
    }

    private fun buildRunning(snapshot: RunningSnapshot, cancelIntent: PendingIntent): Notification {
        val builder = baseBuilder(
            R.drawable.ic_stat_extract, snapshot.title, snapshot.text, snapshot.accentArgb, runningChannelId
        )
            .setOngoing(true)
            .addAction(0, context.getString(R.string.notif_action_cancel), cancelIntent)
        val progress = snapshot.progress
        if (Build.VERSION.SDK_INT >= LIVE_UPDATES_API) {
            builder.applyLiveProgress(progress, snapshot.accentArgb)
        } else {
            builder.setProgress(100, progress.percent, progress.indeterminate)
        }
        return builder.build()
    }

    private fun NotificationCompat.Builder.applyLiveProgress(
        progress: ExtractionNotificationSpec.Progress,
        progressColorArgb: Int
    ) = apply {
        val style = NotificationCompat.ProgressStyle().setProgressIndeterminate(progress.indeterminate)
        if (!progress.indeterminate) {
            val segment = NotificationCompat.ProgressStyle.Segment(100).setColor(progressColorArgb)
            style.addProgressSegment(segment).setProgress(progress.percent)
        }
        setRequestPromotedOngoing(true).setShortCriticalText(progress.chipText).setStyle(style)
    }

    private fun baseBuilder(icon: Int, title: String, text: String, accentArgb: Int, channelId: String = CHANNEL_ID) =
        NotificationCompat.Builder(context, channelId)
            .setSmallIcon(icon)
            .setColor(accentArgb)
            .setContentTitle(title)
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppPendingIntent())

    private fun post(id: Int, tag: String? = null, notification: () -> Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        runCatching { manager.notify(tag, id, notification()) }
    }

    private fun openAppPendingIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(context, 0, intent, INTENT_FLAGS)
    }

    private fun cancelPendingIntent(batchId: Long): PendingIntent {
        val intent = Intent(context, ExtractionForegroundService::class.java).apply {
            action = ExtractionForegroundService.ACTION_CANCEL
            putExtra(ExtractionForegroundService.EXTRA_BATCH, batchId)
            data = Uri.parse("repkg:cancel/$batchId")
        }
        return PendingIntent.getService(context, 1, intent, INTENT_FLAGS)
    }

    private fun cancelImportPendingIntent(batchId: Long): PendingIntent {
        val intent = Intent(context, LibraryImportForegroundService::class.java).apply {
            action = LibraryImportForegroundService.ACTION_CANCEL
            putExtra(LibraryImportForegroundService.EXTRA_BATCH, batchId)
            data = Uri.parse("repkg:cancel-import/$batchId")
        }
        return PendingIntent.getService(context, 2, intent, INTENT_FLAGS)
    }

    private fun dismissPendingIntent(resultTag: String, notifId: Int): PendingIntent {
        val intent = Intent(context, ExtractionNotificationReceiver::class.java).apply {
            action = ExtractionNotificationReceiver.ACTION_DISMISS_RESULT
            putExtra(ExtractionNotificationReceiver.EXTRA_RESULT_TAG, resultTag)
            putExtra(ExtractionNotificationReceiver.EXTRA_NOTIF_ID, notifId)
            data = Uri.parse("repkg:dismiss/$notifId/$resultTag")
        }
        return PendingIntent.getBroadcast(context, 0, intent, INTENT_FLAGS)
    }

    companion object {
        const val NOTIF_ID_RUNNING = 1001
        const val NOTIF_ID_RESULT = 1002
        const val NOTIF_ID_IMPORT_RUNNING = 1003
        const val NOTIF_ID_IMPORT_RESULT = 1004
        private const val CHANNEL_ID = "repkg_extraction_live_v2"
        private const val LEGACY_CHANNEL_ID = "repkg_extraction_progress"
        private const val INTENT_FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        fun clearFinishedIfIdle(context: Context) {
            val extractState = ExtractionCoordinator.state.value
            if (ExtractionNotificationSpec.shouldClearFinished(
                    isRunning = extractState.isRunning,
                    hasActiveResult = extractState.completed || extractState.cancelled
                )
            ) {
                clearFinished(context)
            } else {
                clearStandardFinished(context, NOTIF_ID_RESULT)
            }

            val importState = LibraryImportCoordinator.state.value
            if (ExtractionNotificationSpec.shouldClearFinished(
                    isRunning = importState.isRunning,
                    hasActiveResult = importState.completed || importState.cancelled
                )
            ) {
                clearImportFinished(context)
            } else {
                clearStandardFinished(context, NOTIF_ID_IMPORT_RESULT)
            }
        }

        fun clearFinished(context: Context) {
            clearById(context, NOTIF_ID_RESULT)
        }

        fun clearImportFinished(context: Context) {
            clearById(context, NOTIF_ID_IMPORT_RESULT)
        }

        private fun clearById(context: Context, notifId: Int) {
            val manager = context.getSystemService(NotificationManager::class.java)
            runCatching { manager.cancel(notifId) }
            runCatching {
                for (notification in manager.activeNotifications) {
                    if (notification.id == notifId && notification.tag != null) {
                        manager.cancel(notification.tag, notifId)
                    }
                }
            }
        }

        private fun clearStandardFinished(context: Context, notifId: Int) {
            val manager = context.getSystemService(NotificationManager::class.java)
            runCatching {
                for (notification in manager.activeNotifications) {
                    val isOngoing = (notification.notification.flags and Notification.FLAG_ONGOING_EVENT) != 0
                    if (notification.id == notifId && !isOngoing) {
                        if (notification.tag != null) {
                            manager.cancel(notification.tag, notifId)
                        } else {
                            manager.cancel(notifId)
                        }
                    }
                }
            }
        }
    }
}
