package com.naihe.repkggui.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.MainThread
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.naihe.repkggui.MainActivity
import com.naihe.repkggui.R
import com.naihe.repkggui.core.AppSettings
import com.naihe.repkggui.core.ExtractedWallpaperStore
import com.naihe.repkggui.core.MobileExtractRequest
import com.naihe.repkggui.core.MobileExtractResponse
import com.naihe.repkggui.core.NativeRepkg
import com.naihe.repkggui.core.StorageAccess
import com.naihe.repkggui.root.IRootProgressCallback
import com.naihe.repkggui.root.RootRepkgClient
import com.naihe.repkggui.root.decodeRootResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicLong

data class ExtractionJobItem(
    val path: String,
    val displayName: String,
    val fallbackFolderName: String? = null,
    val sourceFingerprint: String? = null
) {
    internal fun computeSourceFingerprint(needsRoot: Boolean): String? =
        StorageAccess.computeQuickContentFingerprint(File(path))
            ?: sourceFingerprint?.takeIf { needsRoot && it.isNotBlank() }
}

data class ExtractionState(
    val isRunning: Boolean = false,
    val currentFileIndex: Int = 0,
    val totalFiles: Int = 0,
    val currentFileName: String = "",
    val currentEntryIndex: Int = 0,
    val totalEntries: Int = 0,
    val currentEntryPath: String = "",
    val completed: Boolean = false,
    val cancelled: Boolean = false,
    val lastOutputDir: String = "",
    val extractedFiles: List<String> = emptyList(),
    val processedCount: Int = 0,
    val failedCount: Int = 0,
    val errors: List<String> = emptyList()
)

@MainThread
object ExtractionCoordinator {
    internal class PendingBatch(
        val id: Long,
        val items: List<ExtractionJobItem>,
        val settings: AppSettings
    ) {
        var cancelled = false
            private set
        var token: ActiveToken? = null

        fun cancel() {
            if (cancelled) return
            cancelled = true
            token?.let { active ->
                cancellationScope.launch { runCatching { active.cancel() } }
            }
        }
    }

    internal class ActiveToken(val id: Long, val cancel: () -> Unit)

    private val cancellationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(ExtractionState())
    val state: StateFlow<ExtractionState> = _state.asStateFlow()
    internal var batch: PendingBatch? = null
        private set
    private var lastBatchId = 0L

    fun startExtraction(context: Context, items: List<ExtractionJobItem>, settings: AppSettings) {
        startExtraction(items, settings) { batchId ->
            val intent = Intent(context, ExtractionForegroundService::class.java).apply {
                action = ExtractionForegroundService.ACTION_START
                putExtra(ExtractionForegroundService.EXTRA_BATCH, batchId)
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }

    internal fun startExtraction(items: List<ExtractionJobItem>, settings: AppSettings, launch: (Long) -> Unit) {
        if (items.isEmpty() || _state.value.isRunning) return
        val pending = PendingBatch(++lastBatchId, items, settings)
        batch = pending
        _state.value = ExtractionState(
            isRunning = true,
            currentFileIndex = 1,
            totalFiles = items.size,
            currentFileName = items.first().displayName,
            lastOutputDir = settings.outputDir
        )
        try {
            launch(pending.id)
        } catch (error: RuntimeException) {
            // Includes ForegroundServiceStartNotAllowedException and SecurityException.
            fail(pending, error)
        }
    }

    fun requestCancel() {
        if (_state.value.isRunning) batch?.cancel()
    }

    fun dismissResult() {
        if (!_state.value.isRunning) {
            batch = null
            _state.value = ExtractionState()
        }
    }

    internal fun fail(pending: PendingBatch, error: RuntimeException) {
        update(pending) {
            it.copy(isRunning = false, completed = true, failedCount = pending.items.size,
                errors = listOf(error.message ?: error.javaClass.simpleName))
        }
        if (batch === pending) batch = null
    }

    internal fun timeout(pending: PendingBatch, message: String) {
        pending.cancel()
        update(pending) {
            it.copy(isRunning = false, cancelled = true, errors = it.errors + message)
        }
    }

    internal fun update(pending: PendingBatch, transform: (ExtractionState) -> ExtractionState) {
        if (batch === pending) _state.value = transform(_state.value)
    }
}

class ExtractionForegroundService : Service() {
    companion object {
        const val ACTION_START = "com.naihe.repkggui.action.START_EXTRACTION"
        const val ACTION_CANCEL = "com.naihe.repkggui.action.CANCEL_EXTRACTION"
        internal const val EXTRA_BATCH = "batchId"
        private const val TAG = "ExtractionService"
        private const val CHANNEL_ID = "repkg_extraction_progress"
        private const val NOTIF_ID_RUNNING = 1001
        private const val NOTIF_ID_RESULT = 1002
    }

    private val serviceScope = CoroutineScope(Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private data class ActiveBatch(val batch: ExtractionCoordinator.PendingBatch, var startId: Int)
    private var active: ActiveBatch? = null
    private lateinit var notificationManager: NotificationManager

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        ensureChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val batch = ExtractionCoordinator.batch
        val current = active
        if (current != null) current.startId = startId
        if (batch == null || intent?.getLongExtra(EXTRA_BATCH, -1L) != batch.id) {
            if (current == null) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        when (intent.action) {
            ACTION_CANCEL -> {
                ExtractionCoordinator.requestCancel()
                if (current == null) stopSelfResult(startId)
            }
            ACTION_START -> if (current == null) {
                val initial = buildRunningNotification(
                    title = getString(R.string.notif_title_running),
                    text = getString(R.string.extract_in_progress_fmt, 1, batch.items.size, batch.items.first().displayName),
                    progress = 0,
                    max = 100,
                    indeterminate = true,
                    batchId = batch.id
                )
                try {
                    startForeground(NOTIF_ID_RUNNING, initial, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                } catch (error: RuntimeException) {
                    ExtractionCoordinator.fail(batch, error)
                    stopSelfResult(startId)
                    return START_NOT_STICKY
                }
                val run = ActiveBatch(batch, startId)
                active = run
                runBatch(run)
            }
            else -> if (current == null) stopSelfResult(startId)
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        val run = active ?: return
        if (run.startId != startId) return
        val batch = run.batch
        active = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        ExtractionCoordinator.timeout(batch, getString(R.string.extract_timeout))
        stopSelfResult(startId)
    }

    private fun runBatch(run: ActiveBatch) {
        val batch = run.batch
        serviceScope.launch {
            try {
                for ((index, item) in batch.items.withIndex()) {
                    if (batch.cancelled || active !== run) break
                    ExtractionCoordinator.update(batch) {
                        it.copy(currentFileIndex = index + 1, currentFileName = item.displayName,
                            currentEntryIndex = 0, totalEntries = 0, currentEntryPath = "")
                    }

                    val (needsRoot, sourceFingerprint) = withContext(Dispatchers.IO) {
                        val needsRoot = StorageAccess.isRootProtectedPath(item.path, applicationContext.dataDir.absolutePath) ||
                            !File(item.path).canRead()
                        needsRoot to item.computeSourceFingerprint(needsRoot)
                    }
                    val response = try {
                        extractItem(run, item, index, needsRoot)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        MobileExtractResponse(ok = false, error = error.message ?: error.javaClass.simpleName)
                    } finally {
                        batch.token = null
                    }

                    ExtractionCoordinator.update(batch) { state ->
                        val error = response.error ?: "Unknown error"
                        val failed = !response.ok && (!response.cancelled || response.error != null)
                        state.copy(
                            lastOutputDir = response.outputDir.takeIf { batch.items.size == 1 && it.isNotBlank() }
                                ?: state.lastOutputDir,
                            extractedFiles = state.extractedFiles + response.extractedFiles,
                            processedCount = state.processedCount + if (response.ok) 1 else 0,
                            failedCount = state.failedCount + if (failed) 1 else 0,
                            errors = if (failed) state.errors + (item.displayName + ": " + error) else state.errors
                        )
                    }
                    if (response.extractedFiles.isNotEmpty() || (response.ok && response.skippedCount > 0)) {
                        // Indexing is best effort. Extraction results have already been published.
                        withContext(Dispatchers.IO) {
                            val store = ExtractedWallpaperStore.getInstance(applicationContext)
                            if (!response.ok || response.outputDir.isBlank()) {
                                store.invalidateOverwrittenSamples(item.path, response.extractedFiles)
                                return@withContext
                            }
                            val record = store.recordExtraction(
                                sourcePath = item.path,
                                outputDir = response.outputDir,
                                baseOutputDir = batch.settings.outputDir,
                                extractedFiles = response.extractedFiles,
                                skippedCount = response.skippedCount,
                                sourceFingerprint = sourceFingerprint
                            )
                            if (record == null && response.extractedFiles.isNotEmpty()) {
                                Log.w(TAG, "Files were extracted but the wallpaper index was not updated: ${item.path}")
                            }
                        }
                    }
                    if (response.extractedFiles.isNotEmpty()) {
                        StorageAccess.scanMediaFiles(applicationContext, response.extractedFiles)
                    }
                    if (response.cancelled) batch.cancel()
                }
            } finally {
                if (active === run) {
                    active = null
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    ExtractionCoordinator.update(batch) {
                        it.copy(isRunning = false, completed = !batch.cancelled, cancelled = batch.cancelled)
                    }
                    val state = ExtractionCoordinator.state.value
                    postCompletionNotification(batch.cancelled, state.processedCount, state.failedCount, state.extractedFiles.size)
                    stopSelfResult(run.startId)
                }
            }
        }
    }

    private suspend fun extractItem(
        run: ActiveBatch,
        item: ExtractionJobItem,
        index: Int,
        needsRoot: Boolean
    ): MobileExtractResponse {
        val batch = run.batch
        val rootService = if (needsRoot) {
            if (!batch.settings.rootModeEnabled) {
                return MobileExtractResponse(ok = false, error = getString(R.string.root_required_error))
            }
            RootRepkgClient.ensureConnected(applicationContext)
                ?: return MobileExtractResponse(ok = false, error = getString(R.string.root_auth_failed_error))
        } else null
        if (batch.cancelled || active !== run) return MobileExtractResponse(ok = false, cancelled = true)

        val tokenId = NativeRepkg.nextTokenId()
        val request = MobileExtractRequest(
            inputPath = item.path,
            outputDir = batch.settings.outputDir,
            stagingDir = cacheDir.absolutePath,
            filterMode = batch.settings.filterMode.wireValue,
            filterExts = batch.settings.parsedFilterExts(),
            noTexConvert = batch.settings.noTexConvert,
            keepRawTex = batch.settings.keepRawTex,
            writeTexJson = batch.settings.writeTexJson,
            copyProjectFiles = batch.settings.copyProjectFiles,
            createFolderPerWallpaper = batch.settings.createFolderPerWallpaper,
            useProjectName = batch.settings.useProjectName,
            ignoreDirStructure = batch.settings.ignoreDirStructure,
            overwriteFiles = batch.settings.overwriteFiles,
            fallbackFolderName = item.fallbackFolderName ?: File(item.path).nameWithoutExtension
        )
        val token = ExtractionCoordinator.ActiveToken(tokenId) {
            if (rootService != null) rootService.cancelExtraction(tokenId)
            else NativeRepkg.cancelExtraction(tokenId)
        }
        batch.token = token
        val lastProgress = AtomicLong(-250L)
        fun onEntryProgress(current: Int, total: Int, entryPath: String) {
            val now = SystemClock.elapsedRealtime()
            val previous = lastProgress.get()
            if ((current != total && now - previous < 250L) || !lastProgress.compareAndSet(previous, now)) return
            mainHandler.post {
                if (active !== run || batch.cancelled || batch.token !== token) return@post
                ExtractionCoordinator.update(batch) {
                    it.copy(currentEntryIndex = current, totalEntries = total, currentEntryPath = entryPath)
                }
                notificationManager.notify(NOTIF_ID_RUNNING, buildRunningNotification(
                    title = getString(R.string.extract_in_progress_fmt, index + 1, batch.items.size, item.displayName),
                    text = getString(R.string.extract_entry_progress_fmt, current, total, entryPath),
                    progress = current, max = maxOf(total, 1), indeterminate = total <= 0, batchId = batch.id
                ))
            }
        }

        return withContext(Dispatchers.IO) {
            if (rootService == null) {
                NativeRepkg.extractFileParsed(request, tokenId, object : NativeRepkg.ProgressCallback {
                    override fun onProgress(current: Int, total: Int, entryPath: String) =
                        onEntryProgress(current, total, entryPath)
                })
            } else {
                val json = NativeRepkg.json.encodeToString(MobileExtractRequest.serializer(), request)
                val callback = object : IRootProgressCallback.Stub() {
                    override fun onProgress(batchId: Long, tokenId: Long, current: Int, total: Int, entryPath: String) {
                        if (batchId == batch.id && tokenId == token.id) onEntryProgress(current, total, entryPath)
                    }
                }
                val result = rootService.extractFile(json, batch.id, tokenId, callback)
                    .decodeRootResponse<MobileExtractResponse>()
                verifyAppReadable(request.outputDir, result)
            }
        }
    }

    private fun verifyAppReadable(baseOutput: String, result: MobileExtractResponse): MobileExtractResponse {
        val base = File(baseOutput)
        val readable = result.extractedFiles.filter { path ->
            runCatching {
                val file = StorageAccess.containedRegularFile(base, File(path)) ?: return@runCatching false
                java.nio.file.Files.newInputStream(file.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS).use {
                    it.read()
                }
                true
            }.getOrDefault(false)
        }
        if (readable.size == result.extractedFiles.size) return result
        val error = getString(R.string.extract_root_unreadable)
        return result.copy(ok = false, extractedFiles = readable,
            error = listOfNotNull(result.error, error).joinToString("\n"))
    }

    private fun ensureChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notif_channel_desc)
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun openAppPendingIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun cancelPendingIntent(batchId: Long): PendingIntent {
        val intent = Intent(this, ExtractionForegroundService::class.java).apply {
            action = ACTION_CANCEL
            putExtra(EXTRA_BATCH, batchId)
            data = Uri.parse("repkg:cancel/" + batchId)
        }
        return PendingIntent.getService(
            this,
            1,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildRunningNotification(
        title: String,
        text: String,
        progress: Int,
        max: Int,
        indeterminate: Boolean,
        batchId: Long
    ): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(max, progress, indeterminate)
            .setContentIntent(openAppPendingIntent())
            .addAction(0, getString(R.string.notif_action_cancel), cancelPendingIntent(batchId))
            .build()
    }

    private fun postCompletionNotification(
        cancelled: Boolean,
        processed: Int,
        failed: Int,
        extractedCount: Int
    ) {
        val title = if (cancelled) {
            getString(R.string.notif_title_cancelled)
        } else {
            getString(R.string.notif_title_done)
        }
        val text = when {
            cancelled -> getString(R.string.extract_cancelled_msg)
            failed > 0 -> getString(R.string.extract_done_with_errors_fmt, processed, failed, extractedCount)
            else -> getString(R.string.extract_done_summary_fmt, processed, extractedCount)
        }
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(openAppPendingIntent())
            .build()
        runCatching { notificationManager.notify(NOTIF_ID_RESULT, notif) }
    }

    override fun onDestroy() {
        active?.batch?.cancel()
        super.onDestroy()
    }
}
