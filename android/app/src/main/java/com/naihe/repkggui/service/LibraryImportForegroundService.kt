package com.naihe.repkggui.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Handler
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import android.util.Log
import androidx.annotation.MainThread
import androidx.core.content.ContextCompat
import com.naihe.repkggui.R
import com.naihe.repkggui.RePkgApp
import com.naihe.repkggui.core.AppSettings
import com.naihe.repkggui.core.ImportFileSyncException
import com.naihe.repkggui.core.ManagedWallpaperFiles
import com.naihe.repkggui.core.ManagedWallpaperMetadata
import com.naihe.repkggui.core.PackageImportOutcome
import com.naihe.repkggui.core.SettingsStore
import com.naihe.repkggui.core.StorageAccess
import com.naihe.repkggui.core.WallpaperItem
import com.naihe.repkggui.core.WallpaperProjectJson
import com.naihe.repkggui.root.IRootRepkgService
import com.naihe.repkggui.root.RootRepkgClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream

sealed interface LibraryImportJobItem {
    val displayName: String

    data class LibraryItem(val item: WallpaperItem) : LibraryImportJobItem {
        override val displayName: String
            get() = item.title.ifBlank { item.fileName }
    }

    data class ExternalUri(
        val uri: Uri
    ) : LibraryImportJobItem {
        override val displayName: String
            get() = uri.lastPathSegment?.substringAfterLast('/').orEmpty()
    }
}

data class LibraryImportState(
    val batchId: Long = 0L,
    val isRunning: Boolean = false,
    val currentFileIndex: Int = 0,
    val totalFiles: Int = 0,
    val currentFileName: String = "",
    val currentFileProgressPermille: Int = 0,
    val currentFileHasByteProgress: Boolean = false,
    val completed: Boolean = false,
    val cancelled: Boolean = false,
    val targetDir: String = "",
    val importedCount: Int = 0,
    val duplicateCount: Int = 0,
    val skippedUnsupportedCount: Int = 0,
    val deletedSourceCount: Int = 0,
    val deleteSourceFailedCount: Int = 0,
    val failedCount: Int = 0,
    val errors: List<String> = emptyList(),
    val batchError: String? = null
) {
    fun hasActiveSession(): Boolean = isRunning || completed || cancelled
    fun hasErrors(): Boolean = failedCount > 0 || deleteSourceFailedCount > 0 || batchError != null
}

internal fun formatLibraryImportSummary(context: Context, state: LibraryImportState): String {
    val parts = buildList {
        if (state.importedCount > 0) {
            add(context.getString(R.string.library_import_success_fmt, state.importedCount))
        }
        if (state.duplicateCount > 0) {
            add(context.getString(R.string.library_import_duplicates_fmt, state.duplicateCount))
        }
        if (state.skippedUnsupportedCount > 0) {
            add(context.getString(R.string.library_import_unsupported_fmt, state.skippedUnsupportedCount))
        }
        if (state.deletedSourceCount > 0) {
            add(context.getString(R.string.import_deleted_sources_fmt, state.deletedSourceCount))
        }
        if (state.deleteSourceFailedCount > 0) {
            add(context.getString(R.string.import_delete_source_failed_fmt, state.deleteSourceFailedCount))
        }
        if (state.failedCount > 0) {
            add(context.getString(R.string.import_failed_count_fmt, state.failedCount))
        }
        state.batchError?.let { add(0, context.getString(R.string.library_import_failed, it)) }
    }
    return parts.joinToString(" · ").ifEmpty {
        state.errors.firstOrNull().orEmpty()
    }
}

@MainThread
object LibraryImportCoordinator {
    private val cancelScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    internal class PendingBatch(
        val id: Long,
        val items: List<LibraryImportJobItem>,
        val settings: AppSettings,
        val deleteSourceAfterImport: Boolean = false
    ) {
        @Volatile
        var cancelled = false
            private set
        var cancelDocumentOpen: (() -> Unit)? = null

        fun cancel() {
            cancelled = true
            cancelDocumentOpen?.let { cancel -> cancelScope.launch { cancel() } }
        }
    }

    private val _state = MutableStateFlow(LibraryImportState())
    val state: StateFlow<LibraryImportState> = _state.asStateFlow()

    private val _completedBatches = MutableSharedFlow<LibraryImportState>(extraBufferCapacity = 4)
    val completedBatches: SharedFlow<LibraryImportState> = _completedBatches.asSharedFlow()

    internal var batch: PendingBatch? = null
        private set
    private var lastBatchId = 0L
    private var lastRequest: PendingBatch? = null

    fun startImport(
        context: Context,
        items: List<LibraryImportJobItem>,
        settings: AppSettings,
        deleteSourceAfterImport: Boolean = false
    ): Boolean {
        return startImport(items, settings, deleteSourceAfterImport) { batchId ->
            val intent = Intent(context, LibraryImportForegroundService::class.java).apply {
                action = LibraryImportForegroundService.ACTION_START
                putExtra(LibraryImportForegroundService.EXTRA_BATCH, batchId)
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }

    internal fun startImport(
        items: List<LibraryImportJobItem>,
        settings: AppSettings,
        deleteSourceAfterImport: Boolean = false,
        launch: (Long) -> Unit
    ): Boolean {
        if (items.isEmpty() || _state.value.isRunning) return false
        val pending = PendingBatch(++lastBatchId, items, settings, deleteSourceAfterImport)
        lastRequest = pending
        batch = pending
        _state.value = LibraryImportState(
            batchId = pending.id,
            isRunning = true,
            currentFileIndex = 1,
            totalFiles = items.size,
            currentFileName = items.first().displayName,
            targetDir = settings.managedLibraryDir
        )
        try {
            launch(pending.id)
        } catch (error: RuntimeException) {
            fail(pending, error)
            return false
        }
        return true
    }

    fun requestCancel() {
        if (_state.value.isRunning) batch?.cancel()
    }

    fun retry(context: Context, id: Long) {
        val previous = lastRequest?.takeIf { it.id == id } ?: return
        if (!_state.value.isRunning && !previous.deleteSourceAfterImport) startImport(context, previous.items, previous.settings)
    }

    fun canRetry(id: Long): Boolean = lastRequest?.let { it.id == id && !it.deleteSourceAfterImport } == true && !_state.value.isRunning

    fun dismissResult(context: Context? = null) {
        if (!_state.value.isRunning) {
            batch = null
            _state.value = LibraryImportState()
            if (context != null) {
                ExtractionNotifications.clearImportFinished(context)
            }
        }
    }

    internal fun fail(pending: PendingBatch, error: RuntimeException) {
        update(pending) {
            it.copy(
                isRunning = false,
                completed = true,
                failedCount = pending.items.size,
                batchError = error.message ?: error.javaClass.simpleName
            )
        }
        val finalState = _state.value
        if (batch === pending) batch = null
        _completedBatches.tryEmit(finalState)
    }

    internal fun timeout(pending: PendingBatch, message: String) {
        pending.cancel()
        update(pending) {
            it.copy(batchError = message)
        }
    }

    internal fun finish(pending: PendingBatch): LibraryImportState {
        update(pending) {
            it.copy(isRunning = false, completed = !pending.cancelled, cancelled = pending.cancelled)
        }
        return _state.value.also(_completedBatches::tryEmit)
    }

    internal fun update(pending: PendingBatch, transform: (LibraryImportState) -> LibraryImportState) {
        if (batch === pending) _state.value = transform(_state.value)
    }
}

class LibraryImportForegroundService : Service() {
    companion object {
        const val ACTION_START = "com.naihe.repkggui.action.START_LIBRARY_IMPORT"
        const val ACTION_CANCEL = "com.naihe.repkggui.action.CANCEL_LIBRARY_IMPORT"
        internal const val EXTRA_BATCH = "batchId"
        private const val TAG = "LibraryImportService"
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private class ActiveBatch(val batch: LibraryImportCoordinator.PendingBatch, var startId: Int) {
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
        val batch = LibraryImportCoordinator.batch
        val current = active
        if (current != null) current.startId = startId
        if (batch == null || intent?.getLongExtra(EXTRA_BATCH, -1L) != batch.id) {
            if (current == null) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        when (intent.action) {
            ACTION_CANCEL -> {
                LibraryImportCoordinator.requestCancel()
                if (current == null) stopSelfResult(startId)
            }
            ACTION_START -> if (current == null) {
                try {
                    val initial = notifications.startRunningImport(
                        LibraryImportCoordinator.state.value,
                        batch.id,
                        batch.settings
                    )
                    startForeground(
                        ExtractionNotifications.NOTIF_ID_IMPORT_RUNNING,
                        initial,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                } catch (error: RuntimeException) {
                    LibraryImportCoordinator.fail(batch, error)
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
        LibraryImportCoordinator.timeout(run.batch, getString(R.string.import_timeout))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelfResult(startId)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        active?.let(::updateRunningNotification)
    }

    private fun updateRunningNotification(run: ActiveBatch) {
        if (run.batch.cancelled) return
        notifications.updateRunningImport(
            LibraryImportCoordinator.state.value,
            run.batch.id,
            run.notificationSettings
        )
    }

    private fun byteProgressReporter(run: ActiveBatch, fileNumber: Int, expectedSize: Long?): (Long) -> Unit {
        if (expectedSize == null || expectedSize <= 0L) return {}
        var lastProgressAt = -250L
        var sentFullProgress = false
        // The blocking copy invokes this callback serially for a single file.
        return report@{ copied ->
            val progress = ((copied.coerceAtMost(expectedSize) * PROGRESS_PERMILLE_MAX) / expectedSize)
                .toInt().coerceIn(0, PROGRESS_PERMILLE_MAX)
            val now = SystemClock.elapsedRealtime()
            val isFirstFull = progress == PROGRESS_PERMILLE_MAX && !sentFullProgress
            if (!isFirstFull && now - lastProgressAt < 200L) return@report
            if (isFirstFull) sentFullProgress = true
            lastProgressAt = now
            mainHandler.post {
                if (active !== run || run.batch.cancelled) return@post
                if (LibraryImportCoordinator.state.value.currentFileIndex != fileNumber) return@post
                LibraryImportCoordinator.update(run.batch) {
                    it.copy(currentFileProgressPermille = progress, currentFileHasByteProgress = true)
                }
                updateRunningNotification(run)
            }
        }
    }

    private suspend fun deleteImportedSource(
        item: WallpaperItem,
        managedDir: File,
        sourceStat: StructStat?,
        isCancelled: () -> Boolean,
        liveRootService: suspend () -> IRootRepkgService?
    ): Boolean? {
        val stat = sourceStat ?: return false
        if (item.requiresRoot) {
            val service = liveRootService()
            if (isCancelled()) return null
            return service?.deletePackage(
                item.filePath,
                managedDir.absolutePath,
                stat.st_dev,
                stat.st_ino,
                stat.st_size,
                stat.st_mtime,
                stat.st_mtim.tv_nsec
            ) ?: false
        }
        val source = File(item.filePath)
        if (!ManagedWallpaperFiles.isExternalImportSource(source, managedDir)) return false
        if (isCancelled()) return null
        return ManagedWallpaperFiles.deleteSourceFile(source, stat)
    }

    private fun runBatch(run: ActiveBatch) {
        val batch = run.batch
        val documentSignal = CancellationSignal()
        batch.cancelDocumentOpen = documentSignal::cancel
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
                if (batch.cancelled || active !== run) return@launch
                val importSettings = if (batch.items.first() is LibraryImportJobItem.ExternalUri) {
                    SettingsStore(applicationContext).settingsFlow.first()
                } else {
                    batch.settings
                }
                val managedDir = File(importSettings.managedLibraryDir)
                LibraryImportCoordinator.update(batch) { it.copy(targetDir = managedDir.path) }
                val isCancelled = { batch.cancelled || active !== run }
                val duplicateIndex = withContext(Dispatchers.IO) {
                    ManagedWallpaperFiles.createDuplicateIndex(managedDir)
                }
                var rootService: IRootRepkgService? = null
                suspend fun liveRootService(): IRootRepkgService? {
                    val alive = rootService?.takeIf { runCatching { it.asBinder().isBinderAlive }.getOrDefault(false) }
                    if (alive != null) return alive
                    return RootRepkgClient.ensureConnected(applicationContext).also { rootService = it }
                }

                for ((index, jobItem) in batch.items.withIndex()) {
                    if (isCancelled()) break
                    val fileNumber = index + 1
                    val (displayName, expectedSize) = when (jobItem) {
                        is LibraryImportJobItem.LibraryItem -> jobItem.displayName to jobItem.item.fileSize
                        is LibraryImportJobItem.ExternalUri -> withContext(Dispatchers.IO) {
                            val uri = jobItem.uri
                            val name = StorageAccess.queryDisplayName(this@LibraryImportForegroundService, uri, documentSignal)
                                ?.takeIf { it.isNotBlank() } ?: jobItem.displayName
                            name to StorageAccess.queryFileSize(this@LibraryImportForegroundService, uri, documentSignal)
                        }
                    }
                    if (isCancelled()) break
                    LibraryImportCoordinator.update(batch) {
                        it.copy(
                            currentFileIndex = fileNumber,
                            currentFileName = displayName,
                            currentFileProgressPermille = 0,
                            currentFileHasByteProgress = expectedSize != null && expectedSize > 0L
                        )
                    }
                    updateRunningNotification(run)

                    val reportBytesCopied = byteProgressReporter(run, fileNumber, expectedSize)

                    // Let committed I/O return to Main for accounting even while the service is stopping.
                    withContext(NonCancellable) itemWork@{
                        val item = (jobItem as? LibraryImportJobItem.LibraryItem)?.item
                        val deleteOriginal = batch.deleteSourceAfterImport && item != null && !item.isManaged
                        var sourceStat: StructStat? = null
                        var destination: File? = null
                        var duplicateHash: String? = null
                        fun importSource(name: String, open: () -> InputStream): PackageImportOutcome =
                            ManagedWallpaperFiles.importPackage(
                                root = managedDir,
                                displayName = name,
                                duplicateIndex = duplicateIndex,
                                durableDirectory = deleteOriginal,
                                isCancelled = isCancelled,
                                onBytesCopied = reportBytesCopied,
                                onDestination = { file, hash ->
                                    destination = file
                                    duplicateHash = hash
                                },
                                open = open
                            )

                        val outcome = try {
                            withContext(Dispatchers.IO) {
                                when (jobItem) {
                                    is LibraryImportJobItem.LibraryItem -> {
                                        val sourceItem = jobItem.item
                                        if (sourceItem.isManaged) return@withContext PackageImportOutcome.DUPLICATE
                                        val targetName = ManagedWallpaperFiles.preferredLibraryImportFileName(
                                            sourceItem.title,
                                            sourceItem.fileName
                                        )
                                        if (sourceItem.requiresRoot) {
                                            val service = liveRootService()
                                                ?: throw IOException(getString(R.string.root_auth_failed_error))
                                            importSource(targetName) {
                                                val pfd = service.openPackage(sourceItem.filePath)
                                                    ?: throw IOException(sourceItem.fileName)
                                                sourceStat = runCatching { Os.fstat(pfd.fileDescriptor) }.getOrNull()
                                                ParcelFileDescriptor.AutoCloseInputStream(pfd)
                                            }
                                        } else {
                                            importSource(targetName) {
                                                val stream = ManagedWallpaperFiles.openImportSource(File(sourceItem.filePath))
                                                val stat = runCatching { Os.fstat(stream.fd) }.getOrNull()
                                                if (stat == null || !OsConstants.S_ISREG(stat.st_mode)) {
                                                    stream.close()
                                                    throw IOException(sourceItem.fileName)
                                                }
                                                sourceStat = stat
                                                stream
                                            }
                                        }
                                    }
                                    is LibraryImportJobItem.ExternalUri -> importSource(displayName) {
                                        openImportDocument(contentResolver, jobItem.uri, documentSignal, isCancelled)
                                    }
                                }
                            }
                        } catch (_: CancellationException) {
                            batch.cancel()
                            return@itemWork
                        } catch (error: Exception) {
                            if (error is OperationCanceledException && isCancelled()) return@itemWork
                            val message = error.message ?: error.javaClass.simpleName
                            LibraryImportCoordinator.update(batch) { state ->
                                state.copy(
                                    failedCount = state.failedCount + 1,
                                    deleteSourceFailedCount = state.deleteSourceFailedCount +
                                        if (deleteOriginal && error is ImportFileSyncException) 1 else 0,
                                    errors = state.errors + "$displayName: $message"
                                )
                            }
                            return@itemWork
                        }

                        LibraryImportCoordinator.update(batch) { it.recordOutcome(outcome) }
                        val target = destination
                        if (item != null && target != null && !item.isTex) {
                            try {
                                withContext(Dispatchers.IO) {
                                    if (duplicateHash == null || ManagedWallpaperMetadata.read(target) == null) {
                                        ManagedWallpaperMetadata.write(target, WallpaperProjectJson(
                                            title = item.title,
                                            description = item.description,
                                            type = item.type,
                                            contentrating = item.contentRating,
                                            tags = item.tags
                                        ))
                                    }
                                }
                            } catch (error: IOException) {
                                LibraryImportCoordinator.update(batch) {
                                    it.copy(
                                        failedCount = it.failedCount + 1,
                                        deleteSourceFailedCount = it.deleteSourceFailedCount + if (deleteOriginal) 1 else 0,
                                        errors = it.errors + "$displayName: ${error.message}"
                                    )
                                }
                                return@itemWork
                            }
                        }
                        if (!deleteOriginal || target == null) return@itemWork
                        val deleted = withContext(Dispatchers.IO) {
                            deleteAfterDurableImport(
                                isCancelled = isCancelled,
                                sync = { ManagedWallpaperFiles.syncImportDestination(managedDir, target, duplicateHash) },
                                delete = {
                                    deleteImportedSource(item, managedDir, sourceStat, isCancelled, ::liveRootService)
                                }
                            )
                        }
                        if (deleted != null) {
                            LibraryImportCoordinator.update(batch) { it.recordDeletion(deleted) }
                        }
                    }
                }
            } catch (error: CancellationException) {
                batch.cancel()
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Import batch stopped", error)
                LibraryImportCoordinator.update(batch) {
                    it.copy(batchError = error.message ?: error.javaClass.simpleName)
                }
            } finally {
                batch.cancelDocumentOpen = null
                themeObserver.cancel()
                if (active === run) {
                    active = null
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelfResult(run.startId)
                    val finalState = LibraryImportCoordinator.finish(batch)
                    if (!finalState.isRunning) {
                        notifications.postImportCompletion(
                            finalState,
                            (application as RePkgApp).isAppInForeground,
                            run.notificationSettings
                        )
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        active?.batch?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }
}

private const val PROGRESS_PERMILLE_MAX = 1000

internal fun LibraryImportState.recordOutcome(outcome: PackageImportOutcome): LibraryImportState =
    copy(
        importedCount = importedCount + if (outcome == PackageImportOutcome.IMPORTED) 1 else 0,
        duplicateCount = duplicateCount + if (outcome == PackageImportOutcome.DUPLICATE) 1 else 0,
        skippedUnsupportedCount = skippedUnsupportedCount + if (outcome == PackageImportOutcome.UNSUPPORTED) 1 else 0,
        currentFileProgressPermille = PROGRESS_PERMILLE_MAX
    )

internal fun LibraryImportState.recordDeletion(deleted: Boolean): LibraryImportState =
    if (deleted) copy(deletedSourceCount = deletedSourceCount + 1)
    else copy(deleteSourceFailedCount = deleteSourceFailedCount + 1)

internal suspend fun deleteAfterDurableImport(
    isCancelled: () -> Boolean,
    sync: () -> Unit,
    delete: suspend () -> Boolean?
): Boolean? {
    if (isCancelled()) return null
    return try {
        sync()
        if (isCancelled()) null else delete()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        false
    }
}
