package com.naihe.repkggui.service

import androidx.core.content.edit
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.MainThread
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.naihe.repkggui.R
import com.naihe.repkggui.RePkgApp
import com.naihe.repkggui.core.AppSettings
import com.naihe.repkggui.core.ExtractedWallpaperStore
import com.naihe.repkggui.core.MobileExtractRequest
import com.naihe.repkggui.core.MobileExtractResponse
import com.naihe.repkggui.core.NativeRepkg
import com.naihe.repkggui.core.SettingsStore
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
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

data class ExtractionJobItem(
    val path: String,
    val displayName: String,
    val fallbackFolderName: String? = null,
    val sourceFingerprint: String? = null,
    val selection: com.naihe.repkggui.core.ResourceSelection? = null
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
    val errors: List<String> = emptyList(),
    val batchId: Long = 0L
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
    private var lastRequest: PendingBatch? = null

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
        lastRequest = pending
        batch = pending
        _state.value = ExtractionState(
            batchId = pending.id,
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

    fun retry(context: Context, id: Long) {
        val previous = lastRequest?.takeIf { it.id == id } ?: return
        if (!_state.value.isRunning) startExtraction(context, previous.items, previous.settings)
    }

    fun canRetry(id: Long): Boolean = lastRequest?.id == id && !_state.value.isRunning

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
    }

    private val serviceScope = CoroutineScope(Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private class ActiveBatch(val batch: ExtractionCoordinator.PendingBatch, var startId: Int) {
        var notificationSettings = batch.settings
    }
    private var active: ActiveBatch? = null
    private lateinit var notifications: ExtractionNotifications

    override fun onCreate() {
        super.onCreate()
        notifications = ExtractionNotifications(this)
        notifications.ensureChannel()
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
                try {
                    val initial = notifications.startRunning(ExtractionCoordinator.state.value, batch.id, batch.settings)
                    startForeground(
                        ExtractionNotifications.NOTIF_ID_RUNNING, initial, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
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

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        active?.let(::updateRunningNotification)
    }

    private fun updateRunningNotification(run: ActiveBatch) {
        notifications.updateRunning(ExtractionCoordinator.state.value, run.batch.id, run.notificationSettings)
    }

    private fun runBatch(run: ActiveBatch) {
        val batch = run.batch
        serviceScope.launch {
            val themeObserver = launch {
                SettingsStore(applicationContext).settingsFlow
                    .distinctUntilChangedBy { Triple(it.themeMode, it.customAccentArgb, it.useDynamicColor) }
                    .catch { error ->
                        if (error !is IOException) throw error
                        Log.w(TAG, "Could not read notification theme settings", error)
                    }
                    .collect { settings ->
                        if (active === run) {
                            run.notificationSettings = settings
                            updateRunningNotification(run)
                        }
                    }
            }
            try {
                for ((index, item) in batch.items.withIndex()) {
                    if (batch.cancelled || active !== run) break
                    ExtractionCoordinator.update(batch) {
                        it.copy(currentFileIndex = index + 1, currentFileName = item.displayName,
                            currentEntryIndex = 0, totalEntries = 0, currentEntryPath = "")
                    }
                    updateRunningNotification(run)

                    val (needsRoot, sourceFingerprint) = withContext(Dispatchers.IO) {
                        val needsRoot = StorageAccess.isRootProtectedPath(item.path, applicationContext.dataDir.absolutePath) ||
                            !File(item.path).canRead()
                        needsRoot to item.computeSourceFingerprint(needsRoot)
                    }
                    val response = try {
                        extractItem(run, item, needsRoot)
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
                            if (item.selection != null && response.ok && response.extractedFiles.isNotEmpty()) {
                                getSharedPreferences("resource_exports", MODE_PRIVATE).edit {
                                    putString(item.selection.version, response.outputDir)
                                }
                            }
                            if (item.selection != null || !response.ok || response.outputDir.isBlank()) {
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
                themeObserver.cancel()
                if (active === run) {
                    active = null
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelfResult(run.startId)
                    ExtractionCoordinator.update(batch) {
                        it.copy(isRunning = false, completed = !batch.cancelled, cancelled = batch.cancelled)
                    }
                    val state = ExtractionCoordinator.state.value
                    if (!state.isRunning) {
                        notifications.postCompletion(
                            state, (application as RePkgApp).isAppInForeground, run.notificationSettings
                        )
                    }
                }
            }
        }
    }

    private suspend fun extractItem(
        run: ActiveBatch,
        item: ExtractionJobItem,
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
        val mediaOnly = item.selection?.mediaOnly == true
        val request = MobileExtractRequest(
            selection = item.selection,
            inputPath = item.path,
            outputDir = batch.settings.outputDir,
            stagingDir = cacheDir.absolutePath,
            filterMode = batch.settings.filterMode.wireValue,
            filterExts = batch.settings.parsedFilterExts(),
            noTexConvert = !mediaOnly && batch.settings.noTexConvert,
            keepRawTex = !mediaOnly && batch.settings.keepRawTex,
            writeTexJson = !mediaOnly && batch.settings.writeTexJson,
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
                updateRunningNotification(run)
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

    override fun onDestroy() {
        active?.batch?.cancel()
        super.onDestroy()
    }
}
