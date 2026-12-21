package com.naihe.repkggui.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.naihe.repkggui.BuildConfig
import com.naihe.repkggui.R
import com.naihe.repkggui.core.AgeRatingFilter
import com.naihe.repkggui.core.AppLanguage
import com.naihe.repkggui.core.AppPermissions
import com.naihe.repkggui.core.AppPermissionsSnapshot
import com.naihe.repkggui.core.AppSettings
import com.naihe.repkggui.core.AppUpdateInstaller
import com.naihe.repkggui.core.ExtractedRecordAvailability
import com.naihe.repkggui.core.ExtractedWallpaperRecord
import com.naihe.repkggui.core.ExtractedWallpaperStore
import com.naihe.repkggui.core.InAppUpdater
import com.naihe.repkggui.core.LibrarySortMode
import com.naihe.repkggui.core.ManagedLibraryStats
import com.naihe.repkggui.core.MobilePackDirectoryRequest
import com.naihe.repkggui.core.MobilePackMediaRequest
import com.naihe.repkggui.core.MobileRepackRequest
import com.naihe.repkggui.core.MobileReplacementDto
import com.naihe.repkggui.core.MobileTexOptionsDto
import com.naihe.repkggui.core.NativeRepkg
import com.naihe.repkggui.core.PackDirectoryInfoDto
import com.naihe.repkggui.core.PackFormatting
import com.naihe.repkggui.core.PackMediaItem
import com.naihe.repkggui.core.PackUiState
import com.naihe.repkggui.core.SettingsStore
import com.naihe.repkggui.core.StagedReplacement
import com.naihe.repkggui.core.SortDirection
import com.naihe.repkggui.core.StorageAccess
import com.naihe.repkggui.core.UpdateChecker
import com.naihe.repkggui.core.UpdateDownloadState
import com.naihe.repkggui.core.UpdateError
import com.naihe.repkggui.core.UpdateException
import com.naihe.repkggui.core.WallpaperItem
import com.naihe.repkggui.core.WallpaperRepository
import com.naihe.repkggui.root.RootRepkgClient
import com.naihe.repkggui.root.RootScannedFileDto
import com.naihe.repkggui.root.RootStatus
import com.naihe.repkggui.root.decodeRootResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import com.naihe.repkggui.service.ExtractionCoordinator
import com.naihe.repkggui.service.ExtractionJobItem
import com.naihe.repkggui.service.ExtractionNotifications
import com.naihe.repkggui.service.ExtractionState
import com.naihe.repkggui.service.LibraryImportCoordinator
import com.naihe.repkggui.service.LibraryImportJobItem
import com.naihe.repkggui.service.LibraryImportState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import java.text.Collator
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

data class QueueFileItem(
    val path: String,
    val name: String,
    val sizeBytes: Long,
    val cached: Boolean = false,
    val previewPath: String? = null,
    val detailLabel: String? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val settingsStore = SettingsStore(appContext)
    private val repository = WallpaperRepository(appContext)
    private val extractedStore = ExtractedWallpaperStore.getInstance(appContext)
    private val taskHistory = com.naihe.repkggui.core.TaskHistory.get(appContext)
    val taskRecords = taskHistory.records
    val wallpaperCollections = com.naihe.repkggui.core.WallpaperCollections(appContext)

    val settings: StateFlow<AppSettings> = settingsStore.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = AppSettings()
    )

    private val _liveAccentPreviewArgb = MutableStateFlow<Int?>(null)
    val liveAccentPreviewArgb: StateFlow<Int?> = _liveAccentPreviewArgb.asStateFlow()

    val extractionState: StateFlow<ExtractionState> = ExtractionCoordinator.state
    val libraryImportState: StateFlow<LibraryImportState> = LibraryImportCoordinator.state
    val extractedRecords: StateFlow<Map<String, ExtractedWallpaperRecord>> = extractedStore.records
    val rootStatus: StateFlow<RootStatus> = RootRepkgClient.status

    private val _permissions = MutableStateFlow(AppPermissions.snapshot(appContext))
    val permissions: StateFlow<AppPermissionsSnapshot> = _permissions.asStateFlow()

    val hasAllFilesAccess: StateFlow<Boolean> = permissions
        .map { it.allFilesAccessGranted }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = _permissions.value.allFilesAccessGranted
        )

    private val _showFirstRunPermissions = MutableStateFlow(false)
    val showFirstRunPermissions: StateFlow<Boolean> = _showFirstRunPermissions.asStateFlow()

    private val _notificationPermissionPreviouslyRequested = MutableStateFlow(false)
    val notificationPermissionPreviouslyRequested: StateFlow<Boolean> =
        _notificationPermissionPreviouslyRequested.asStateFlow()

    private val _mediaPermissionPreviouslyRequested = MutableStateFlow(false)
    val mediaPermissionPreviouslyRequested: StateFlow<Boolean> =
        _mediaPermissionPreviouslyRequested.asStateFlow()

    private val _notificationAttemptedInOnboarding = MutableStateFlow(false)
    val notificationAttemptedInOnboarding: StateFlow<Boolean> =
        _notificationAttemptedInOnboarding.asStateFlow()

    private val _mediaAttemptedInOnboarding = MutableStateFlow(false)
    val mediaAttemptedInOnboarding: StateFlow<Boolean> =
        _mediaAttemptedInOnboarding.asStateFlow()

    private val _blockedRootPaths = MutableStateFlow<List<String>>(emptyList())
    val blockedRootPaths: StateFlow<List<String>> = _blockedRootPaths.asStateFlow()

    private val _rootAuthFailed = MutableStateFlow(false)
    val rootAuthFailed: StateFlow<Boolean> = _rootAuthFailed.asStateFlow()

    private val _selectedTab = MutableStateFlow(0)
    val selectedTab: StateFlow<Int> = _selectedTab.asStateFlow()

    private val _packState = MutableStateFlow(PackUiState())
    val packState: StateFlow<PackUiState> = _packState.asStateFlow()

    private val _packMediaItems = MutableStateFlow<List<PackMediaItem>>(emptyList())
    val packMediaItems: StateFlow<List<PackMediaItem>> = _packMediaItems.asStateFlow()

    private val _packInputDir = MutableStateFlow("")
    val packInputDir: StateFlow<String> = _packInputDir.asStateFlow()

    private val _packDirInfo = MutableStateFlow<PackDirectoryInfoDto?>(null)
    val packDirInfo: StateFlow<PackDirectoryInfoDto?> = _packDirInfo.asStateFlow()

    @Volatile private var activePackToken: Long = 0L
    private var packJob: Job? = null
    private val retryMedia = com.naihe.repkggui.core.PackRetryInputs()
    private val packRetries = java.util.concurrent.ConcurrentHashMap<Long, () -> Unit>()

    private val _allWallpapers = MutableStateFlow<List<WallpaperItem>>(emptyList())
    val allWallpapers: StateFlow<List<WallpaperItem>> = _allWallpapers.asStateFlow()
    data class ManagedDirectoryChange(val source: String, val target: String)

    private val managedStorageMutex = Mutex()
    private val _managedLibraryStats = MutableStateFlow<ManagedLibraryStats?>(null)
    val managedLibraryStats = _managedLibraryStats.asStateFlow()
    private val _managedDirectoryChange = MutableStateFlow<ManagedDirectoryChange?>(null)
    val managedDirectoryChange = _managedDirectoryChange.asStateFlow()
    private val _managedStorageBusy = MutableStateFlow(false)
    val managedStorageBusy: StateFlow<Boolean> = combine(
        _managedStorageBusy,
        libraryImportState
    ) { storageBusy, importState ->
        storageBusy || importState.isRunning
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = false
    )

    private val _isScanningLibrary = MutableStateFlow(false)
    val isScanningLibrary: StateFlow<Boolean> = _isScanningLibrary.asStateFlow()
    private val _libraryScanError = MutableStateFlow<String?>(null)
    val libraryScanError: StateFlow<String?> = _libraryScanError.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    val sortMode: StateFlow<LibrarySortMode> = settings
        .map { it.librarySortMode }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = LibrarySortMode.MODIFIED
        )

    val sortDirection: StateFlow<SortDirection> = settings
        .map { it.librarySortDirection }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = SortDirection.ASCENDING
        )

    private val _ageRatingFilter = MutableStateFlow(AgeRatingFilter.ALL)
    val ageRatingFilter: StateFlow<AgeRatingFilter> = _ageRatingFilter.asStateFlow()

    val filteredWallpapers: StateFlow<List<WallpaperItem>> = combine(
        _allWallpapers,
        _searchQuery,
        settings,
        _ageRatingFilter
    ) { items, query, currentSettings, rating ->
        filterAndSortWallpapers(
            items = items,
            query = query,
            sortMode = currentSettings.librarySortMode,
            sortDirection = currentSettings.librarySortDirection,
            ratingFilter = rating,
            locale = resolveSortLocale(currentSettings.language)
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList()
    )

    private val _extractQueue = MutableStateFlow<List<QueueFileItem>>(emptyList())
    val extractQueue: StateFlow<List<QueueFileItem>> = _extractQueue.asStateFlow()

    private val _updateState = MutableStateFlow<UpdateChecker.CheckResult>(UpdateChecker.CheckResult.Idle)
    val updateState: StateFlow<UpdateChecker.CheckResult> = _updateState.asStateFlow()
    private val _updateDownloadState = MutableStateFlow<UpdateDownloadState>(UpdateDownloadState.Idle)
    val updateDownloadState: StateFlow<UpdateDownloadState> = _updateDownloadState.asStateFlow()
    private var updateDownloadJob: Job? = null

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var autoUpdateChecked = false
    private var scanGeneration = 0L
    private var pendingScan: AppSettings? = null
    private var queueGeneration = 0L
    private var queuePreviewJob: Job? = null

    init {
        viewModelScope.launch {
            extractionState.collect { state ->
                if (state.batchId > 0) taskHistory.update("extract", state.batchId, state.currentFileName,
                    when { state.isRunning -> "running"; state.cancelled -> "cancelled"; state.failedCount > 0 -> "error"; else -> "success" },
                    if (state.totalFiles > 0) (state.processedCount * 100 / state.totalFiles).coerceIn(0, 100) else 0,
                    state.errors.joinToString("\n"), state.lastOutputDir)
            }
        }
        viewModelScope.launch {
            libraryImportState.collect { state ->
                if (state.batchId > 0) taskHistory.update("import", state.batchId, state.currentFileName,
                    when { state.isRunning -> "running"; state.cancelled -> "cancelled"; state.hasErrors() -> "error"; else -> "success" },
                    if (state.totalFiles > 0) ((state.currentFileIndex - 1) * 100 / state.totalFiles).coerceIn(0, 100) else 0,
                    (state.errors + listOfNotNull(state.batchError)).joinToString("\n"), state.targetDir)
            }
        }
        viewModelScope.launch(Dispatchers.IO) { extractedStore.loadIfNeeded() }
        viewModelScope.launch {
            val onboarding = settingsStore.permissionOnboardingFlow.first()
            _notificationPermissionPreviouslyRequested.value = onboarding.notificationPermissionRequested
            _mediaPermissionPreviouslyRequested.value = onboarding.mediaPermissionRequested
            val currentPermissions = AppPermissions.snapshot(appContext)
            _permissions.value = currentPermissions
            if (AppPermissions.shouldShowFirstRunOnboarding(onboarding.onboardingCompleted, currentPermissions)) {
                _showFirstRunPermissions.value = true
            } else if (!onboarding.onboardingCompleted && currentPermissions.hasAllCorePermissions) {
                settingsStore.markPermissionOnboardingCompleted()
            }
        }
        viewModelScope.launch {
            val initial = settingsStore.settingsFlow.first()
            refreshLibraryInternal(initial)
            if (initial.autoCheckUpdates && !autoUpdateChecked) {
                autoUpdateChecked = true
                checkForUpdates()
            }
        }
        viewModelScope.launch {
            LibraryImportCoordinator.completedBatches.collect { state ->
                val current = settingsStore.settingsFlow.first()
                managedStorageMutex.withLock {
                    updateManagedLibraryStats(current)
                }
                if (state.importedCount > 0 || state.deletedSourceCount > 0) {
                    refreshLibraryInternal(current)
                }
            }
        }
    }

    fun selectTab(index: Int) {
        _selectedTab.value = index.coerceIn(0, 3)
    }

    fun addPackMediaUris(uris: List<Uri>) {
        if (uris.isEmpty() || _packState.value.isRunning) return
        viewModelScope.launch(Dispatchers.IO) {
            val added = uris.take(StorageAccess.MAX_INCOMING_BATCH).mapNotNull { uri ->
                val resolved = StorageAccess.resolvePickerFile(
                    appContext,
                    uri,
                    StorageAccess.SUPPORTED_PACK_MEDIA_EXTENSIONS
                ) ?: return@mapNotNull null
                PackMediaItem(
                    path = resolved.file.absolutePath,
                    name = resolved.displayName,
                    sizeBytes = resolved.file.length(),
                    cached = resolved.cached
                )
            }
            if (added.isEmpty()) {
                _messages.tryEmit(appContext.getString(R.string.pack_no_media))
                return@launch
            }
            val merged = (_packMediaItems.value + added).distinctBy { it.path }
            _packMediaItems.value = merged
        }
    }

    fun scanPackMediaFolder(dirPath: String) {
        if (_packState.value.isRunning) return
        viewModelScope.launch(Dispatchers.IO) {
            val files = StorageAccess.collectPackMediaInDirectory(dirPath)
            if (files.isEmpty()) {
                _messages.tryEmit(appContext.getString(R.string.pack_no_media))
                return@launch
            }
            val added = files.map { file ->
                PackMediaItem(path = file.absolutePath, name = file.name, sizeBytes = file.length(), cached = false)
            }
            _packMediaItems.value = (_packMediaItems.value + added).distinctBy { it.path }
        }
    }

    fun removePackMediaItem(path: String) {
        if (_packState.value.isRunning) return
        val removed = _packMediaItems.value.filter { it.path == path }
        _packMediaItems.value = _packMediaItems.value.filterNot { it.path == path }
        cleanupPackCachedItems(removed)
    }

    fun clearPackMediaItems() {
        if (_packState.value.isRunning) return
        val removed = _packMediaItems.value
        _packMediaItems.value = emptyList()
        cleanupPackCachedItems(removed)
    }

    private fun cleanupPackCachedItems(items: List<PackMediaItem>) {
        val paths = retryMedia.deletable(items)
        if (paths.isEmpty()) return
        CoroutineScope(Dispatchers.IO).launch {
            paths.forEach { StorageAccess.deletePackCache(File(it)) }
        }
    }

    fun selectPackInputDirectory(path: String) {
        if (_packState.value.isRunning) return
        _packInputDir.value = path
        _packDirInfo.value = null
        viewModelScope.launch(Dispatchers.IO) {
            val response = NativeRepkg.inspectPackDirectoryParsed(path)
            if (_packInputDir.value != path) return@launch
            if (response.ok && response.data != null) {
                _packDirInfo.value = response.data
                _packState.update { it.copy(error = null) }
            } else {
                _packState.update { it.copy(error = response.error ?: "Invalid directory") }
            }
        }
    }

    fun verifyPackageUri(uri: Uri) {
        if (_packState.value.isRunning) return
        viewModelScope.launch(Dispatchers.IO) {
            val resolved = StorageAccess.resolvePickerFile(appContext, uri, setOf("pkg", "mpkg"))
            if (resolved == null) {
                _messages.tryEmit(appContext.getString(R.string.extract_no_supported_found))
                return@launch
            }
            try {
                verifyPackagePathInternal(resolved.file.absolutePath, publishToPackState = true)
            } finally {
                if (resolved.cached) StorageAccess.deletePackCache(resolved.file)
            }
        }
    }

    fun verifyPackagePath(path: String) {
        viewModelScope.launch(Dispatchers.IO) {
            verifyPackagePathInternal(path, publishToPackState = false)
        }
    }

    private fun verifyPackagePathInternal(path: String, publishToPackState: Boolean) {
        val response = NativeRepkg.verifyPackageParsed(path)
        val data = response.data
        if (response.ok && data != null) {
            val summary = "${appContext.getString(R.string.pack_verified)} · ${data.magic} · ${data.entries} · ${PackFormatting.formatSize(data.bytes)}\nSHA-256 ${data.sha256}"
            if (publishToPackState) {
                _packState.update { if (it.isRunning) it else it.copy(resultSummary = summary, error = null) }
            }
            _messages.tryEmit(summary)
        } else {
            val err = response.error ?: "Verification failed"
            if (publishToPackState) {
                _packState.update { if (it.isRunning) it else it.copy(error = err) }
            }
            _messages.tryEmit(err)
        }
    }

    fun startPackMedia(outputDir: String, format: Int, lz4: Boolean, noGif: Boolean, conflict: String) {
        startPackMedia(_packMediaItems.value.toList(), outputDir, format, lz4, noGif, conflict)
    }

    @OptIn(DelicateCoroutinesApi::class)
    private fun startPackMedia(items: List<PackMediaItem>, outputDir: String, format: Int, lz4: Boolean, noGif: Boolean, conflict: String) {
        if (items.isEmpty() || _packState.value.isRunning) return
        val batch = taskHistory.nextPackBatch()
        val label = items.joinToString(", ") { it.name }.take(120)
        val visibleBatches = taskHistory.records.value.filter { it.kind == "pack" }.mapNotNull(taskHistory::currentBatch).toSet()
        packRetries.keys.filter { it !in visibleBatches }.forEach { old ->
            packRetries.remove(old)
            val released = retryMedia.remove(old)
            cleanupPackCachedItems(released.filter { item -> _packMediaItems.value.none { it.path == item.path } && items.none { it.path == item.path } })
        }
        val snapshot = retryMedia.remember(batch, items)
        packRetries[batch] = { startPackMedia(snapshot, outputDir, format, lz4, noGif, conflict) }
        val token = NativeRepkg.nextTokenId()
        activePackToken = token
        _packState.value = PackUiState(isRunning = true, current = 0, total = items.size)
        taskHistory.update("pack", batch, label, "running", 0, "", outputDir)
        packJob = viewModelScope.launch(Dispatchers.IO, start = CoroutineStart.ATOMIC) {
            try {
                val request = MobilePackMediaRequest(
                    inputs = items.map { it.path },
                    outputDir = outputDir,
                    options = MobileTexOptionsDto(format = format, lz4 = lz4, noGif = noGif),
                    conflict = conflict
                )
                val response = NativeRepkg.packMediaBatchParsed(request, token, object : NativeRepkg.ProgressCallback {
                    override fun onProgress(current: Int, total: Int, entryPath: String) {
                        val pct = if (total > 0) (current * 100 / total).coerceIn(0, 100) else 0
                        _packState.update { it.copy(current = current, total = total, entryPath = entryPath) }
                        taskHistory.update("pack", batch, label, "running", pct, entryPath, outputDir)
                    }
                })
                val report = response.data
                if (response.ok && report != null) {
                    val base = appContext.getString(R.string.pack_batch_result, report.completed, report.skipped, report.errors.size)
                    val summary = PackFormatting.formatBatchResult(base, report, appContext.getString(R.string.action_cancel))
                    val out = if (report.completed > 0 || report.skipped > 0) outputDir else ""
                    _packState.value = PackUiState(isRunning = true, resultSummary = summary, lastOutputDir = out)
                    val status = when {
                        report.cancelled -> "cancelled"
                        report.errors.isNotEmpty() && report.completed == 0 -> "error"
                        else -> "success"
                    }
                    taskHistory.update("pack", batch, label, status, 100, summary, out)
                    if (status == "success") {
                        packRetries.remove(batch)
                        val released = retryMedia.remove(batch)
                        cleanupPackCachedItems(released.filter { old -> _packMediaItems.value.none { it.path == old.path } })
                    }
                    _messages.tryEmit(summary.lineSequence().firstOrNull() ?: base)
                } else {
                    val err = response.error ?: "Packing failed"
                    _packState.value = PackUiState(isRunning = true, error = if (response.cancelled) null else err)
                    taskHistory.update("pack", batch, label, if (response.cancelled) "cancelled" else "error", 0, err, "")
                    _messages.tryEmit(err)
                }
            } catch (e: CancellationException) {
                taskHistory.update("pack", batch, label, "cancelled", 0, "", "")
                throw e
            } catch (e: Exception) {
                val error = e.message ?: "Packing failed"
                _packState.update { it.copy(error = error) }
                taskHistory.update("pack", batch, label, "error", 0, error, "")
                _messages.tryEmit(error)
            } finally {
                if (activePackToken == token) {
                    activePackToken = 0L
                    _packState.update { it.copy(isRunning = false) }
                }
            }
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    fun startPackDirectory(inputDir: String, outputDir: String, fileName: String, format: String) {
        if (inputDir.isBlank() || _packState.value.isRunning) return
        val batch = taskHistory.nextPackBatch()
        val ext = if (format == "mpkg") "mpkg" else "pkg"
        val label = File(inputDir).name.ifBlank { fileName }
        packRetries[batch] = { startPackDirectory(inputDir, outputDir, fileName, format) }
        val token = NativeRepkg.nextTokenId()
        activePackToken = token
        _packState.value = PackUiState(isRunning = true)
        taskHistory.update("pack", batch, label, "running", 0, "", outputDir)
        packJob = viewModelScope.launch(Dispatchers.IO, start = CoroutineStart.ATOMIC) {
            try {
                val target = PackFormatting.resolveUniqueOutputFile(outputDir, fileName, ext)
                val request = MobilePackDirectoryRequest(
                    inputDir = inputDir,
                    outputPath = target.absolutePath,
                    format = ext
                )
                val response = NativeRepkg.packDirectoryParsed(request, token, object : NativeRepkg.ProgressCallback {
                    override fun onProgress(current: Int, total: Int, entryPath: String) {
                        val pct = if (total > 0) (current * 100 / total).coerceIn(0, 100) else 0
                        _packState.update { it.copy(current = current, total = total, entryPath = entryPath) }
                        taskHistory.update("pack", batch, label, "running", pct, entryPath, outputDir)
                    }
                })
                val report = response.data
                if (response.ok && report != null) {
                    val summary = "${report.magic} · ${report.entries} · ${target.name}\n${PackFormatting.formatSizeReport(report.payloadBytes, report.outputBytes)}\n${appContext.getString(R.string.pack_verified)}"
                    _packState.value = PackUiState(isRunning = true, resultSummary = summary, lastOutputDir = outputDir)
                    taskHistory.update("pack", batch, label, "success", 100, summary, outputDir)
                    _messages.tryEmit(summary.lineSequence().firstOrNull() ?: target.name)
                } else {
                    val err = response.error ?: "Packing failed"
                    val cancelled = response.cancelled
                    _packState.value = PackUiState(isRunning = true, error = if (cancelled) null else err)
                    taskHistory.update("pack", batch, label, if (cancelled) "cancelled" else "error", 0, err, "")
                    _messages.tryEmit(err)
                }
            } catch (e: CancellationException) {
                taskHistory.update("pack", batch, label, "cancelled", 0, "", "")
                throw e
            } catch (e: Exception) {
                val error = e.message ?: "Packing failed"
                _packState.update { it.copy(error = error) }
                taskHistory.update("pack", batch, label, "error", 0, error, "")
                _messages.tryEmit(error)
            } finally {
                if (activePackToken == token) {
                    activePackToken = 0L
                    _packState.update { it.copy(isRunning = false) }
                }
            }
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    fun startRepackPackage(
        sourcePath: String,
        version: String,
        replacements: List<StagedReplacement>,
        onFinished: (outputDir: String?) -> Unit
    ) {
        if (replacements.isEmpty() || _packState.value.isRunning) {
            onFinished(null)
            return
        }
        val outputDir = settings.value.outputDir
        val sourceFile = File(sourcePath)
        val ext = if (sourceFile.extension.equals("mpkg", ignoreCase = true)) "mpkg" else "pkg"
        val batch = taskHistory.nextPackBatch()
        val label = sourceFile.nameWithoutExtension + ".edited." + ext
        val token = NativeRepkg.nextTokenId()
        activePackToken = token
        _packState.value = PackUiState(isRunning = true)
        taskHistory.update("pack", batch, label, "running", 0, "", outputDir)
        packJob = viewModelScope.launch(Dispatchers.IO, start = CoroutineStart.ATOMIC) {
            var output: String? = null
            try {
                val target = PackFormatting.resolveUniqueOutputFile(outputDir, "${sourceFile.nameWithoutExtension}.edited", ext)
                val request = MobileRepackRequest(
                    sourcePath = sourcePath,
                    version = version,
                    outputPath = target.absolutePath,
                    stagingDir = appContext.cacheDir.absolutePath,
                    replacements = replacements.map { item ->
                        MobileReplacementDto(
                            index = item.index,
                            source = item.sourcePath,
                            encode = item.encode,
                            options = MobileTexOptionsDto(format = item.format, lz4 = item.lz4, noGif = item.noGif)
                        )
                    }
                )
                val response = NativeRepkg.repackPackageParsed(request, token, object : NativeRepkg.ProgressCallback {
                    override fun onProgress(current: Int, total: Int, entryPath: String) {
                        val pct = if (total > 0) (current * 100 / total).coerceIn(0, 100) else 0
                        _packState.update { it.copy(current = current, total = total, entryPath = entryPath) }
                        taskHistory.update("pack", batch, label, "running", pct, entryPath, outputDir)
                    }
                })
                val report = response.data
                if (response.ok && report != null) {
                    val summary = "${report.magic} · ${report.entries} · ${target.name}\n${PackFormatting.formatSizeReport(report.payloadBytes, report.outputBytes)}\n${appContext.getString(R.string.pack_verified)}"
                    _packState.value = PackUiState(isRunning = true, resultSummary = summary, lastOutputDir = outputDir)
                    taskHistory.update("pack", batch, label, "success", 100, summary, outputDir)
                    _messages.tryEmit(summary)
                    output = outputDir
                } else {
                    val err = response.error ?: "Repack failed"
                    val cancelled = response.cancelled
                    _packState.value = PackUiState(isRunning = true, error = if (cancelled) null else err)
                    taskHistory.update("pack", batch, label, if (cancelled) "cancelled" else "error", 0, err, "")
                    _messages.tryEmit(err)
                }
            } catch (e: CancellationException) {
                taskHistory.update("pack", batch, label, "cancelled", 0, "", "")
                throw e
            } catch (e: Exception) {
                val error = e.message ?: "Packing failed"
                _packState.update { it.copy(error = error) }
                taskHistory.update("pack", batch, label, "error", 0, error, "")
                _messages.tryEmit(error)
            } finally {
                if (output != null) replacements.filter { it.cached }.forEach { StorageAccess.deletePackCache(File(it.sourcePath)) }
                if (activePackToken == token) {
                    activePackToken = 0L
                    _packState.update { it.copy(isRunning = false) }
                }
                withContext(NonCancellable + Dispatchers.Main) { onFinished(output) }
            }
        }
    }

    fun cancelPacking() {
        val token = activePackToken
        if (token != 0L) NativeRepkg.cancelExtraction(token)
    }

    fun refreshPermissions() {
        val prev = _permissions.value
        val now = AppPermissions.snapshot(appContext)
        _permissions.value = now
        refreshUpdateInstallPermission()
        refreshExtractedRecords()
        if ((!prev.allFilesAccessGranted && now.allFilesAccessGranted) ||
            (!prev.mediaAccessGranted && now.mediaAccessGranted)
        ) {
            refreshLibrary()
        }
    }

    fun markNotificationPermissionRequested(fromOnboarding: Boolean = false) {
        if (fromOnboarding) {
            _notificationAttemptedInOnboarding.value = true
        }
        if (!_notificationPermissionPreviouslyRequested.value) {
            _notificationPermissionPreviouslyRequested.value = true
            viewModelScope.launch {
                settingsStore.markNotificationPermissionRequested()
            }
        }
    }

    fun markMediaPermissionRequested(fromOnboarding: Boolean = false) {
        if (fromOnboarding) {
            _mediaAttemptedInOnboarding.value = true
        }
        if (!_mediaPermissionPreviouslyRequested.value) {
            _mediaPermissionPreviouslyRequested.value = true
            viewModelScope.launch {
                settingsStore.markMediaPermissionRequested()
            }
        }
    }

    fun completePermissionOnboarding() {
        _showFirstRunPermissions.value = false
        _notificationAttemptedInOnboarding.value = false
        _mediaAttemptedInOnboarding.value = false
        viewModelScope.launch {
            settingsStore.markPermissionOnboardingCompleted()
        }
    }

    fun refreshExtractedRecords() {
        viewModelScope.launch(Dispatchers.IO) {
            extractedStore.pruneMissing()
        }
    }

    internal fun checkExtractedDirectoryAvailability(dirPath: String): ExtractedRecordAvailability =
        extractedStore.checkDirectoryAvailability(dirPath)

    fun extractedRecordFor(
        item: WallpaperItem,
        records: Map<String, ExtractedWallpaperRecord>
    ): ExtractedWallpaperRecord? = Companion.extractedRecordFor(item, records)

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setSortMode(mode: LibrarySortMode) {
        if (settings.value.librarySortMode == mode) return
        updateSettings { current ->
            if (current.librarySortMode == mode) current
            else current.copy(
                librarySortMode = mode,
                librarySortDirection = mode.defaultDirection()
            )
        }
    }

    fun setSortDirection(direction: SortDirection) {
        if (settings.value.librarySortDirection == direction) return
        updateSettings { current ->
            if (current.librarySortDirection == direction) current
            else current.copy(librarySortDirection = direction)
        }
    }

    fun resetLibrarySortAndFilter() {
        _ageRatingFilter.value = AgeRatingFilter.ALL
        updateSettings { current ->
            current.copy(
                librarySortMode = LibrarySortMode.MODIFIED,
                librarySortDirection = LibrarySortMode.MODIFIED.defaultDirection()
            )
        }
    }

    fun setAgeRatingFilter(filter: AgeRatingFilter) {
        _ageRatingFilter.value = filter
    }

    fun refreshLibrary() = viewModelScope.launch {
        refreshLibraryInternal(settingsStore.settingsFlow.first())
    }

    private suspend fun refreshLibraryInternal(currentSettings: AppSettings) {
        scanGeneration++
        pendingScan = currentSettings
        if (_isScanningLibrary.value) return
        _isScanningLibrary.value = true
        try {
            while (true) {
                val next = pendingScan ?: break
                pendingScan = null
                val generation = scanGeneration
                try {
                    val result = repository.scanLibrary(
                        scanDirs = next.scanDirectories,
                        managedDir = next.managedLibraryDir,
                        rootModeEnabled = next.rootModeEnabled
                    )
                    withContext(Dispatchers.IO) {
                        extractedStore.pruneMissing()
                    }
                    if (generation != scanGeneration) continue
                    _allWallpapers.value = result.items
                    _blockedRootPaths.value = result.blockedRootPaths
                    _rootAuthFailed.value = result.rootAuthFailed
                    _libraryScanError.value = result.errors.firstOrNull()?.let {
                        appContext.getString(R.string.library_scan_failed, it)
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    if (generation == scanGeneration) {
                        _libraryScanError.value = appContext.getString(
                            R.string.library_scan_failed, error.message ?: error.javaClass.simpleName
                        )
                    }
                }
            }
        } finally {
            _isScanningLibrary.value = false
        }
    }

    private fun reportScanError(message: String) {
        _messages.tryEmit(appContext.getString(R.string.library_scan_failed, message))
    }

    fun dismissRootHint() {
        viewModelScope.launch {
            _rootAuthFailed.value = false
            settingsStore.update { it.copy(rootHintDismissed = true) }
        }
    }

    fun setRootModeEnabled(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled) {
                val rootService = RootRepkgClient.ensureConnected(appContext)
                if (rootService == null) {
                    _rootAuthFailed.value = true
                    settingsStore.update { it.copy(rootModeEnabled = false, rootHintDismissed = false) }
                    _messages.tryEmit(appContext.getString(R.string.root_auth_failed_error))
                    return@launch
                }
                _rootAuthFailed.value = false
                settingsStore.update { current ->
                    val withWeDir = if (current.hasWallpaperEngineScanDir()) {
                        current.scanDirectories
                    } else {
                        current.scanDirectories + AppSettings.WALLPAPER_ENGINE_DOWNLOADS_DIR
                    }
                    current.copy(
                        rootModeEnabled = true,
                        rootHintDismissed = false,
                        scanDirectories = withWeDir.distinct()
                    )
                }
                _messages.tryEmit(appContext.getString(R.string.root_enabled_toast))
                refreshLibraryInternal(settingsStore.settingsFlow.first())
            } else {
                RootRepkgClient.disconnect(appContext)
                _rootAuthFailed.value = false
                settingsStore.update { it.copy(rootModeEnabled = false) }
                _messages.tryEmit(appContext.getString(R.string.root_disabled_toast))
                refreshLibraryInternal(settingsStore.settingsFlow.first())
            }
        }
    }

    fun toggleWallpaperEngineScanDir(include: Boolean) {
        viewModelScope.launch {
            if (include) {
                if (!settings.value.rootModeEnabled) {
                    setRootModeEnabled(true)
                } else {
                    settingsStore.update { current ->
                        current.copy(
                            scanDirectories = (current.scanDirectories + AppSettings.WALLPAPER_ENGINE_DOWNLOADS_DIR)
                                .distinct()
                        )
                    }
                    refreshLibraryInternal(settingsStore.settingsFlow.first())
                }
            } else {
                settingsStore.update { current ->
                    val remaining = current.scanDirectories.filterNot {
                        it.trimEnd('/') == AppSettings.WALLPAPER_ENGINE_DOWNLOADS_DIR
                    }
                    current.copy(
                        scanDirectories = remaining.ifEmpty { AppSettings.defaultScanDirectories() }
                    )
                }
                refreshLibraryInternal(settingsStore.settingsFlow.first())
            }
        }
    }

    fun showMessage(message: String) {
        if (message.isNotBlank()) {
            _messages.tryEmit(message)
        }
    }

    fun refreshManagedLibraryStats() {
        viewModelScope.launch {
            managedStorageMutex.withLock {
                updateManagedLibraryStats(settingsStore.settingsFlow.first())
            }
        }
    }

    private suspend fun updateManagedLibraryStats(settings: AppSettings) {
        _managedLibraryStats.value = repository.managedLibraryStats(settings.managedLibraryDir)
    }

    private fun changeManagedStorage(message: Int, operation: suspend (AppSettings) -> AppSettings?) {
        viewModelScope.launch {
            val rescan = managedStorageMutex.withLock {
                if (libraryImportState.value.isRunning) {
                    _messages.tryEmit(appContext.getString(R.string.managed_busy_notice))
                    return@withLock null
                }
                _managedStorageBusy.value = true
                try {
                    operation(settingsStore.settingsFlow.first())
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    _messages.emit(appContext.getString(message, error.message ?: error.javaClass.simpleName))
                    null
                } finally {
                    _managedStorageBusy.value = false
                }
            }
            if (rescan != null) refreshLibraryInternal(rescan)
        }
    }

    fun importWallpapers(uris: List<Uri>) {
        if (uris.isEmpty()) return
        if (_managedStorageBusy.value || libraryImportState.value.isRunning) {
            _messages.tryEmit(appContext.getString(R.string.managed_busy_notice))
            return
        }
        val jobs = uris.map { LibraryImportJobItem.ExternalUri(it) }
        LibraryImportCoordinator.startImport(appContext, jobs, settings.value)
    }

    fun importLibraryWallpapers(
        items: List<WallpaperItem>,
        deleteSourceAfterImport: Boolean? = null
    ) {
        val candidates = items.filterNot { it.isManaged }
        if (candidates.isEmpty()) return
        viewModelScope.launch {
            managedStorageMutex.withLock {
                if (libraryImportState.value.isRunning) {
                    _messages.tryEmit(appContext.getString(R.string.managed_busy_notice))
                    return@withLock
                }
                _managedStorageBusy.value = true
                try {
                    val current = settingsStore.settingsFlow.first()
                    val jobs = candidates.map { LibraryImportJobItem.LibraryItem(it) }
                    val deleteOriginals = deleteSourceAfterImport ?: current.deleteSourceOnLibraryImport
                    LibraryImportCoordinator.startImport(
                        context = appContext,
                        items = jobs,
                        settings = current,
                        deleteSourceAfterImport = deleteOriginals
                    )
                } finally {
                    _managedStorageBusy.value = false
                }
            }
        }
    }

    fun deleteManagedWallpaper(item: WallpaperItem) {
        changeManagedStorage(R.string.library_delete_failed) { current ->
            val deleted = repository.deleteManagedWallpaper(item, current.managedLibraryDir)
            updateManagedLibraryStats(current)
            if (deleted) {
                withContext(Dispatchers.IO) { extractedStore.remove(item.filePath) }
                _allWallpapers.value = _allWallpapers.value.filterNot { it.id == item.id }
                current
            } else {
                _messages.emit(appContext.getString(R.string.library_delete_failed, item.title))
                null
            }
        }
    }

    fun clearManagedLibrary() {
        changeManagedStorage(R.string.managed_operation_failed) { current ->
            val result = repository.clearManagedLibrary(current.managedLibraryDir)
            updateManagedLibraryStats(current)
            _messages.emit(appContext.getString(R.string.managed_clear_result, result.completed, result.failed))
            current
        }
    }

    fun requestManagedDirectoryChange(candidate: String) {
        changeManagedStorage(R.string.managed_operation_failed) { current ->
            val target = repository.managedDirectoryChange(current.managedLibraryDir, candidate.trim())
                ?: return@changeManagedStorage null
            val stats = repository.managedLibraryStats(current.managedLibraryDir)
            _managedLibraryStats.value = stats
            if (stats.count > 0) {
                _managedDirectoryChange.value = ManagedDirectoryChange(current.managedLibraryDir, target)
                null
            } else {
                switchManagedDirectory(target)
            }
        }
    }

    fun cancelManagedDirectoryChange() {
        _managedDirectoryChange.value = null
    }

    fun confirmManagedDirectoryChange(migrate: Boolean) {
        val change = _managedDirectoryChange.value ?: return
        _managedDirectoryChange.value = null
        changeManagedStorage(R.string.managed_operation_failed) { current ->
            if (current.managedLibraryDir != change.source) return@changeManagedStorage null
            val target = repository.managedDirectoryChange(change.source, change.target)
                ?: return@changeManagedStorage null
            if (migrate) {
                val result = repository.migrateManagedLibrary(change.source, target) {
                    settingsStore.update { it.copy(managedLibraryDir = target) }
                }
                _messages.emit(appContext.getString(R.string.managed_migrate_result, result.completed, result.failed))
                settingsStore.settingsFlow.first().also { updateManagedLibraryStats(it) }
            } else {
                switchManagedDirectory(target)
            }
        }
    }

    private suspend fun switchManagedDirectory(target: String): AppSettings {
        settingsStore.update { it.copy(managedLibraryDir = target) }
        return settingsStore.settingsFlow.first().also { updateManagedLibraryStats(it) }
    }

    val resourceJob = MutableStateFlow<ExtractionJobItem?>(null)

    fun extractResources(job: ExtractionJobItem) {
        ExtractionCoordinator.startExtraction(appContext, listOf(job), settings.value)
    }

    fun extractWallpaper(item: WallpaperItem) = extractWallpapers(listOf(item))

    fun extractWallpapers(items: List<WallpaperItem>) {
        if (items.isEmpty()) return
        val jobs = items.map { item -> ExtractionJobItem(
            path = item.filePath,
            displayName = item.title,
            fallbackFolderName = File(item.filePath).nameWithoutExtension,
            sourceFingerprint = item.contentFingerprint
        ) }
        ExtractionCoordinator.startExtraction(appContext, jobs, settings.value)
    }

    fun addUrisToQueue(uris: List<Uri>, switchToExtractTab: Boolean = false, fromPicker: Boolean = false) {
        if (uris.isEmpty()) return
        val generation = queueGeneration
        viewModelScope.launch {
            val resolved = mutableListOf<QueueFileItem>()
            var merged = false
            try {
                withContext(Dispatchers.IO) {
                    for (uri in uris.take(StorageAccess.MAX_INCOMING_BATCH).distinct()) {
                        ensureActive()
                        val incoming = StorageAccess.resolveIncomingFile(appContext, uri, fromPicker) ?: continue
                        resolved.add(QueueFileItem(incoming.file.absolutePath, incoming.displayName,
                            incoming.file.length(), incoming.cached))
                    }
                }
                if (generation != queueGeneration) return@launch
                val added = mergeIntoQueue(resolved)
                merged = true
                if (added > 0) {
                    _messages.tryEmit(appContext.getString(R.string.extract_added_files_fmt, added))
                    if (switchToExtractTab) _selectedTab.value = 1
                } else {
                    _messages.tryEmit(appContext.getString(R.string.extract_no_supported_found))
                }
            } finally {
                if (!merged) withContext(NonCancellable + Dispatchers.IO) {
                    resolved.filter { it.cached }.forEach { File(it.path).delete() }
                }
            }
        }
    }

    fun scanFolderIntoQueue(dirPath: String) {
        if (dirPath.isBlank()) return
        viewModelScope.launch {
            val ownDataDir = appContext.dataDir.absolutePath
            val needsRoot = StorageAccess.isRootProtectedPath(dirPath, ownDataDir)
            if (needsRoot) {
                if (!settings.value.rootModeEnabled) {
                    _messages.tryEmit(appContext.getString(R.string.root_required_error))
                    return@launch
                }
                val found = try {
                    val rootService = RootRepkgClient.ensureConnected(appContext)
                    if (rootService == null) {
                        _messages.tryEmit(appContext.getString(R.string.root_auth_failed_error))
                        return@launch
                    }
                    withContext(Dispatchers.IO) {
                        rootService.scanDirectory(dirPath, "pkg,mpkg,tex", 8)
                            .decodeRootResponse<List<RootScannedFileDto>>()
                            .map { QueueFileItem(it.path, it.name, it.size) }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    reportScanError(error.message ?: error.javaClass.simpleName)
                    return@launch
                }
                val added = mergeIntoQueue(found)
                if (added > 0) {
                    _messages.tryEmit(appContext.getString(R.string.extract_added_files_fmt, added))
                } else {
                    _messages.tryEmit(appContext.getString(R.string.extract_no_supported_found))
                }
                return@launch
            }

            val found = withContext(Dispatchers.IO) {
                StorageAccess.scanFilesRecursive(
                    File(dirPath),
                    StorageAccess.SUPPORTED_EXTRACT_EXTENSIONS
                ).map { file ->
                    QueueFileItem(
                        path = file.absolutePath,
                        name = file.name,
                        sizeBytes = file.length()
                    )
                }
            }
            val added = mergeIntoQueue(found)
            if (added > 0) {
                _messages.tryEmit(appContext.getString(R.string.extract_added_files_fmt, added))
            } else {
                _messages.tryEmit(appContext.getString(R.string.extract_no_supported_found))
            }
        }
    }

    private fun mergeIntoQueue(items: List<QueueFileItem>): Int {
        if (items.isEmpty()) return 0
        val current = _extractQueue.value
        val existingPaths = current.mapTo(HashSet()) { it.path }
        val fresh = items.filter { existingPaths.add(it.path) }
        if (fresh.isNotEmpty()) {
            _extractQueue.value = current + fresh
            loadQueuePreviewsAsync(fresh)
        }
        return fresh.size
    }

    private fun loadQueuePreviewsAsync(items: List<QueueFileItem>) {
        val generation = queueGeneration
        val previousJob = queuePreviewJob
        queuePreviewJob = viewModelScope.launch {
            previousJob?.join()
            for (item in items) {
                if (generation != queueGeneration) break
                if (_extractQueue.value.none { it.path == item.path }) continue
                val info = try {
                    repository.inspectQueueFilePreview(item.path, settings.value.rootModeEnabled)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    continue
                }
                if (info.previewPath == null && info.detailLabel == null) continue
                if (generation != queueGeneration) break
                val currentQueue = _extractQueue.value
                if (currentQueue.none { it.path == item.path }) continue
                _extractQueue.value = currentQueue.map { existing ->
                    if (existing.path == item.path) {
                        existing.copy(
                            previewPath = info.previewPath ?: existing.previewPath,
                            detailLabel = info.detailLabel ?: existing.detailLabel
                        )
                    } else {
                        existing
                    }
                }
            }
        }
    }

    fun removeQueueItem(path: String) {
        val removed = _extractQueue.value.filter { it.path == path }
        _extractQueue.value = _extractQueue.value.filterNot { it.path == path }
        removeCachedItems(removed)
    }

    fun clearQueue() {
        queueGeneration++
        queuePreviewJob?.cancel()
        queuePreviewJob = null
        val removed = _extractQueue.value
        _extractQueue.value = emptyList()
        removeCachedItems(removed)
    }

    private fun removeCachedItems(removed: List<QueueFileItem>) {
        val paths = removed.filter { it.cached }.map { it.path }
        if (paths.isEmpty()) return
        CoroutineScope(Dispatchers.IO).launch {
            extractionState.first { !it.isRunning }
            paths.forEach { File(it).delete() }
        }
    }

    override fun onCleared() {
        cancelPacking()
        removeCachedItems(_extractQueue.value)
        val job = packJob
        val files = (_packMediaItems.value + retryMedia.all()).filter { it.cached }.map { it.path }.distinct()
        CoroutineScope(Dispatchers.IO).launch {
            job?.join()
            files.forEach { StorageAccess.deletePackCache(File(it)) }
        }
        super.onCleared()
    }

    fun startQueueExtraction() {
        val queue = _extractQueue.value
        if (queue.isEmpty()) return
        val jobs = queue.map { item ->
            ExtractionJobItem(
                path = item.path,
                displayName = item.name,
                fallbackFolderName = File(item.name).nameWithoutExtension
            )
        }
        ExtractionCoordinator.startExtraction(appContext, jobs, settings.value)
    }

    fun cancelExtraction() {
        ExtractionCoordinator.requestCancel()
    }

    fun dismissExtractionResult() {
        ExtractionCoordinator.dismissResult()
        ExtractionNotifications.clearFinished(appContext)
    }

    fun cancelImport() {
        LibraryImportCoordinator.requestCancel()
    }

    fun retryTask(record: com.naihe.repkggui.core.TaskRecord) {
        val batch = taskHistory.currentBatch(record) ?: return
        when (record.kind) {
            "extract" -> ExtractionCoordinator.retry(appContext, batch)
            "import" -> LibraryImportCoordinator.retry(appContext, batch)
            "pack" -> if (!_packState.value.isRunning) packRetries[batch]?.invoke() else Unit
        }
    }

    fun canRetryTask(record: com.naihe.repkggui.core.TaskRecord): Boolean =
        (record.kind != "pack" || !_packState.value.isRunning) && hasRetryTask(record)

    fun hasRetryTask(record: com.naihe.repkggui.core.TaskRecord): Boolean = taskHistory.currentBatch(record)?.let { id ->
        when (record.kind) {
            "extract" -> ExtractionCoordinator.canRetry(id)
            "import" -> LibraryImportCoordinator.canRetry(id)
            "pack" -> packRetries.containsKey(id)
            else -> false
        }
    } ?: false

    fun dismissImportResult() {
        LibraryImportCoordinator.dismissResult(appContext)
    }

    fun setLiveAccentPreview(argb: Int?) {
        _liveAccentPreviewArgb.value = argb
    }

    fun commitCustomAccent(argb: Int?) {
        _liveAccentPreviewArgb.value = null
        updateSettings { it.copy(useDynamicColor = false, customAccentArgb = argb) }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            val prev = settings.value
            settingsStore.update(transform)
            val updated = settingsStore.settingsFlow.first()
            if (prev.scanDirectories != updated.scanDirectories ||
                prev.managedLibraryDir != updated.managedLibraryDir ||
                prev.rootModeEnabled != updated.rootModeEnabled
            ) {
                refreshLibraryInternal(updated)
            }
        }
    }

    fun resetSettings() {
        viewModelScope.launch {
            val defaults = managedStorageMutex.withLock {
                if (libraryImportState.value.isRunning) {
                    _messages.tryEmit(appContext.getString(R.string.managed_busy_notice))
                    return@withLock null
                }
                _managedStorageBusy.value = true
                try {
                    _liveAccentPreviewArgb.value = null
                    RootRepkgClient.disconnect(appContext)
                    _rootAuthFailed.value = false
                    settingsStore.resetToDefaults()
                    settingsStore.settingsFlow.first().also { updateManagedLibraryStats(it) }
                } finally {
                    _managedStorageBusy.value = false
                }
            }
            if (defaults != null) refreshLibraryInternal(defaults)
        }
    }

    fun checkForUpdates() {
        if (_updateState.value is UpdateChecker.CheckResult.Checking ||
            _updateDownloadState.value is UpdateDownloadState.Installing ||
            updateDownloadJob?.isCompleted == false
        ) return
        val previous = _updateState.value.available
        _updateState.value = UpdateChecker.CheckResult.Checking(previous)
        viewModelScope.launch {
            val next = UpdateChecker.checkLatest(BuildConfig.VERSION_NAME)
            if (next is UpdateChecker.CheckResult.Failed) {
                _updateState.value = next.copy(previous = previous)
            } else {
                if (next.available != previous) _updateDownloadState.value = UpdateDownloadState.Idle
                _updateState.value = next
            }
        }
    }

    fun startUpdateDownload() {
        val current = _updateState.value
        if (current is UpdateChecker.CheckResult.Checking) return
        val release = current.available ?: return
        if (updateDownloadJob?.isCompleted == false ||
            _updateDownloadState.value !is UpdateDownloadState.Idle &&
            _updateDownloadState.value !is UpdateDownloadState.Error
        ) return
        updateDownloadJob = viewModelScope.launch {
            _updateDownloadState.value = UpdateDownloadState.Downloading(0, release.assetSize.takeIf { it > 0 })
            try {
                _updateDownloadState.value = InAppUpdater.download(appContext, release) { progress ->
                    _updateDownloadState.value = progress
                }
            } catch (cancelled: CancellationException) {
                _updateDownloadState.value = UpdateDownloadState.Idle
                throw cancelled
            } catch (error: UpdateException) {
                _updateDownloadState.value = UpdateDownloadState.Error(error.reason)
            } catch (_: Exception) {
                _updateDownloadState.value = UpdateDownloadState.Error(UpdateError.DOWNLOAD_FAILED)
            }
        }
    }

    fun cancelUpdateDownload() {
        updateDownloadJob?.cancel()
    }

    fun installDownloadedUpdate(context: Context) {
        if (_updateState.value is UpdateChecker.CheckResult.Checking) return
        val ready = when (val current = _updateDownloadState.value) {
            is UpdateDownloadState.Ready -> current
            is UpdateDownloadState.Error -> current.retryInstall
            else -> null
        } ?: return
        if (!AppUpdateInstaller.hasPermission(context)) {
            _updateDownloadState.value = UpdateDownloadState.PermissionRequired(ready)
            return
        }
        viewModelScope.launch {
            _updateDownloadState.value = UpdateDownloadState.Installing(ready)
            _updateDownloadState.value = AppUpdateInstaller.install(context, ready)
        }
    }

    fun requestUpdateInstallPermission(context: Context) {
        val required = _updateDownloadState.value as? UpdateDownloadState.PermissionRequired ?: return
        try {
            context.startActivity(AppUpdateInstaller.permissionIntent(context))
        } catch (_: Exception) {
            _updateDownloadState.value = UpdateDownloadState.Error(UpdateError.INSTALL_FAILED, required.ready)
        }
    }

    fun refreshUpdateInstallPermission() {
        val required = _updateDownloadState.value as? UpdateDownloadState.PermissionRequired ?: return
        if (AppUpdateInstaller.hasPermission(appContext)) _updateDownloadState.value = required.ready
    }

    companion object {
        internal fun extractedRecordFor(
            item: WallpaperItem,
            records: Map<String, ExtractedWallpaperRecord>
        ): ExtractedWallpaperRecord? =
            records[item.extractedSourceKey]?.takeIf { it.matchesSourceFingerprint(item.contentFingerprint) }

        internal fun resolveSortLocale(language: AppLanguage): Locale = when (language) {
            AppLanguage.ZH_CN -> Locale.SIMPLIFIED_CHINESE
            AppLanguage.ZH_TW -> Locale.TRADITIONAL_CHINESE
            AppLanguage.EN_US -> Locale.US
            AppLanguage.JA_JP -> Locale.JAPAN
            AppLanguage.SYSTEM -> Locale.getDefault()
        }

        internal fun naturalCompare(a: String, b: String, collator: Collator): Int {
            var ia = 0
            var ib = 0
            val lenA = a.length
            val lenB = b.length
            while (ia < lenA && ib < lenB) {
                val ca = a[ia]
                val cb = b[ib]
                val aDigit = ca in '0'..'9'
                val bDigit = cb in '0'..'9'
                if (aDigit && bDigit) {
                    val startA = ia
                    while (ia < lenA && a[ia] in '0'..'9') ia++
                    val startB = ib
                    while (ib < lenB && b[ib] in '0'..'9') ib++

                    var nzA = startA
                    while (nzA < ia && a[nzA] == '0') nzA++
                    var nzB = startB
                    while (nzB < ib && b[nzB] == '0') nzB++

                    val sigLenA = ia - nzA
                    val sigLenB = ib - nzB
                    if (sigLenA != sigLenB) return sigLenA.compareTo(sigLenB)
                    for (k in 0 until sigLenA) {
                        val diff = a[nzA + k].compareTo(b[nzB + k])
                        if (diff != 0) return diff
                    }
                    val rawLenDiff = (ia - startA).compareTo(ib - startB)
                    if (rawLenDiff != 0) return rawLenDiff
                } else {
                    val startA = ia
                    while (ia < lenA && a[ia] !in '0'..'9') ia++
                    val startB = ib
                    while (ib < lenB && b[ib] !in '0'..'9') ib++
                    val cmp = collator.compare(a.substring(startA, ia), b.substring(startB, ib))
                    if (cmp != 0) return cmp
                }
            }
            if (ia != lenA || ib != lenB) return (lenA - ia).compareTo(lenB - ib)
            return a.compareTo(b)
        }

        internal fun filterAndSortWallpapers(
            items: List<WallpaperItem>,
            query: String,
            sortMode: LibrarySortMode,
            sortDirection: SortDirection = SortDirection.ASCENDING,
            ratingFilter: AgeRatingFilter,
            locale: Locale = Locale.getDefault()
        ): List<WallpaperItem> {
            val trimmed = query.trim().lowercase(Locale.ROOT)
            val filtered = items.filter { item ->
                val ratingOk = ratingFilter == AgeRatingFilter.ALL || item.normalizedRating() == ratingFilter
                if (!ratingOk) return@filter false
                if (trimmed.isEmpty()) return@filter true
                item.title.lowercase(Locale.ROOT).contains(trimmed) ||
                    item.fileName.lowercase(Locale.ROOT).contains(trimmed) ||
                    item.tags.any { it.lowercase(Locale.ROOT).contains(trimmed) }
            }
            val collator = Collator.getInstance(locale).apply {
                strength = Collator.PRIMARY
            }
            val direction = if (sortDirection == SortDirection.ASCENDING) 1 else -1

            fun tieBreak(a: WallpaperItem, b: WallpaperItem): Int {
                val byTitle = naturalCompare(a.title, b.title, collator)
                if (byTitle != 0) return byTitle
                return naturalCompare(a.id, b.id, collator)
            }

            return filtered.sortedWith { a, b ->
                when (sortMode) {
                    LibrarySortMode.MODIFIED -> {
                        val aValid = a.lastModified > 0L
                        val bValid = b.lastModified > 0L
                        if (aValid != bValid) {
                            if (aValid) -1 else 1
                        } else if (aValid && a.lastModified != b.lastModified) {
                            direction * a.lastModified.compareTo(b.lastModified)
                        } else {
                            tieBreak(a, b)
                        }
                    }
                    LibrarySortMode.NAME -> {
                        val byTitle = naturalCompare(a.title, b.title, collator)
                        if (byTitle != 0) direction * byTitle
                        else naturalCompare(a.id, b.id, collator)
                    }
                    LibrarySortMode.SIZE -> {
                        if (a.fileSize != b.fileSize) {
                            direction * a.fileSize.compareTo(b.fileSize)
                        } else {
                            tieBreak(a, b)
                        }
                    }
                }
            }
        }
    }
}
