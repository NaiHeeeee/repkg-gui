package com.naihe.repkggui.core

import android.content.Context
import android.os.Environment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.CharacterCodingException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.BasicFileAttributes
import java.util.logging.Level
import java.util.logging.Logger

@Serializable
data class ExtractedWallpaperRecord(
    val outputDir: String,
    val extractedAt: Long = 0L,
    val fileCount: Int = 0,
    val dedicatedFolder: Boolean = true,
    val sampleFilePath: String? = null,
    val sourceFingerprint: String? = null,
    val sampleFilePaths: List<String> = emptyList(),
    val texOutputs: Map<String, ExtractedTexOutput> = emptyMap()
) {
    internal fun matchesSourceFingerprint(currentFingerprint: String?): Boolean =
        sourceFingerprint == null || sourceFingerprint == currentFingerprint

    internal fun samples(): List<String> =
        sampleFilePaths.ifEmpty { listOfNotNull(sampleFilePath?.takeIf { it.isNotBlank() }) }
}

@Serializable
data class ExtractedTexOutput(val size: Long, val lastModified: Long)

internal enum class ExtractedRecordAvailability { VALID, MISSING, UNAVAILABLE }

class ExtractedWallpaperStore private constructor(
    storageFileProvider: () -> File,
    private val storageAvailable: (File) -> Boolean,
    private val replaceSnapshot: (Path, Path) -> Unit
) {
    internal constructor(
        storageFile: File,
        storageAvailable: (File) -> Boolean = { true },
        replaceSnapshot: (Path, Path) -> Unit = ::moveSnapshot
    ) : this({ storageFile }, storageAvailable, replaceSnapshot)

    private val storageFile by lazy(storageFileProvider)
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private var loaded = false
    private val _records = MutableStateFlow<Map<String, ExtractedWallpaperRecord>>(emptyMap())
    val records: StateFlow<Map<String, ExtractedWallpaperRecord>> = _records.asStateFlow()

    fun loadIfNeeded() {
        synchronized(lock) { ensureLoadedLocked() }
    }

    fun recordExtraction(
        sourcePath: String,
        outputDir: String,
        baseOutputDir: String,
        extractedFiles: List<String>,
        skippedCount: Int = 0,
        extractedAt: Long = System.currentTimeMillis(),
        sourceFingerprint: String? = null
    ): ExtractedWallpaperRecord? = synchronized(lock) {
        if (!ensureLoadedLocked()) return null
        val key = normalizeSourceKey(sourcePath)
        if (key.isEmpty()) return null

        val output = canonicalPath(outputDir) ?: return null
        val current = _records.value
        if (extractedFiles.isEmpty()) {
            return current[key]?.takeIf {
                skippedCount > 0 && canonicalPath(it.outputDir) == output &&
                    it.matchesSourceFingerprint(sourceFingerprint) &&
                    recordStatus(it) == ExtractedRecordAvailability.VALID
            }
        }

        val base = canonicalPath(baseOutputDir)
        val writtenPaths = extractedFiles.mapNotNullTo(mutableSetOf(), ::canonicalPath)
        val samples = writtenPaths.asSequence()
            .filter { isSampleInOutput(it, output) }
            .take(8)
            .map(Path::toString)
            .toList()
        val previousTexOutputs = current[key]?.takeIf { canonicalPath(it.outputDir) == output }
            ?.texOutputs.orEmpty()
        val record = samples.firstOrNull()?.let { firstSample ->
            ExtractedWallpaperRecord(
                outputDir = outputDir,
                extractedAt = extractedAt,
                fileCount = extractedFiles.size,
                dedicatedFolder = base != null && output != base && output.startsWith(base),
                sampleFilePath = firstSample,
                sourceFingerprint = sourceFingerprint,
                sampleFilePaths = samples,
                texOutputs = previousTexOutputs + writtenPaths.asSequence()
                    .filter { isSampleInOutput(it, output) && it.toFile().extension.equals("tex", ignoreCase = true) }
                    .mapNotNull { path ->
                        val file = path.toFile()
                        if (file.isFile) path.toString() to ExtractedTexOutput(file.length(), file.lastModified()) else null
                    }.toMap()
            )
        }
        val retained = withoutOverwrittenSamples(current, key, writtenPaths)
        val updated = if (record == null) retained else retained + (key to record)
        if (updated == current) return record
        if (!persistLocked(updated)) {
            _records.value = retained
            return null
        }
        _records.value = updated
        record
    }

    internal fun invalidateOverwrittenSamples(sourcePath: String, extractedFiles: List<String>) {
        synchronized(lock) {
            if (!ensureLoadedLocked()) return
            val current = _records.value
            val updated = withoutOverwrittenSamples(
                current,
                normalizeSourceKey(sourcePath),
                extractedFiles.mapNotNullTo(mutableSetOf(), ::canonicalPath)
            )
            if (updated != current) {
                persistLocked(updated)
                _records.value = updated
            }
        }
    }

    private fun withoutOverwrittenSamples(
        current: Map<String, ExtractedWallpaperRecord>,
        key: String,
        writtenPaths: Set<Path>
    ): MutableMap<String, ExtractedWallpaperRecord> {
        val updated = current.toMutableMap()
        for ((otherKey, otherRecord) in current) {
            if (otherKey == key) continue
            val previous = otherRecord.samples()
            val remaining = previous.filterNot { canonicalPath(it) in writtenPaths }
            if (remaining.size == previous.size) continue
            if (remaining.isEmpty()) {
                updated.remove(otherKey)
            } else {
                updated[otherKey] = otherRecord.copy(
                    sampleFilePath = remaining.first(),
                    sampleFilePaths = remaining
                )
            }
        }
        return updated
    }

    fun remove(sourcePath: String) {
        synchronized(lock) {
            if (!ensureLoadedLocked()) return
            val key = normalizeSourceKey(sourcePath)
            val current = _records.value
            if (key !in current) return
            val updated = current - key
            if (persistLocked(updated)) _records.value = updated
        }
    }

    fun pruneMissing(): Map<String, ExtractedWallpaperRecord> = synchronized(lock) {
        if (ensureLoadedLocked()) {
            val current = _records.value
            val retained = current.filterValues { recordStatus(it) != ExtractedRecordAvailability.MISSING }
            if (retained.size != current.size && persistLocked(retained)) _records.value = retained
        }
        _records.value
    }

    fun resolveValidRecord(sourcePath: String): ExtractedWallpaperRecord? = synchronized(lock) {
        if (!ensureLoadedLocked()) return null
        _records.value[normalizeSourceKey(sourcePath)]
            ?.takeIf { recordStatus(it) == ExtractedRecordAvailability.VALID }
    }

    internal fun checkDirectoryAvailability(dirPath: String): ExtractedRecordAvailability =
        checkStorage { directoryStatus(File(dirPath)) }

    private fun ensureLoadedLocked(): Boolean {
        if (loaded) return true
        val snapshot = try {
            Files.newBufferedReader(storageFile.toPath()).use { it.readText() }
        } catch (_: NoSuchFileException) {
            null
        } catch (error: CharacterCodingException) {
            _records.value = recoverCorruptSnapshot(error)
            loaded = true
            return true
        } catch (error: IOException) {
            logger.log(Level.WARNING, "Could not read the extracted wallpaper index", error)
            return false
        } catch (error: SecurityException) {
            logger.log(Level.WARNING, "Could not access the extracted wallpaper index", error)
            return false
        }
        _records.value = if (snapshot == null) {
            emptyMap()
        } else {
            try {
                json.decodeFromString<Map<String, ExtractedWallpaperRecord>>(snapshot)
            } catch (error: SerializationException) {
                recoverCorruptSnapshot(error)
            } catch (error: IllegalArgumentException) {
                recoverCorruptSnapshot(error)
            }
        }
        loaded = true
        return true
    }

    private fun recoverCorruptSnapshot(error: Exception): Map<String, ExtractedWallpaperRecord> {
        logger.log(Level.WARNING, "Resetting the corrupt extracted wallpaper index", error)
        runCatching {
            val target = storageFile.toPath()
            Files.move(target, target.resolveSibling(target.fileName.toString() + ".corrupt"), REPLACE_EXISTING)
        }.onFailure { backupError ->
            logger.log(Level.WARNING, "Could not back up the corrupt extracted wallpaper index", backupError)
        }
        return emptyMap()
    }

    private fun persistLocked(map: Map<String, ExtractedWallpaperRecord>): Boolean {
        var temp: Path? = null
        return try {
            val target = storageFile.absoluteFile.toPath()
            Files.createDirectories(target.parent)
            val pending = Files.createTempFile(target.parent, ".extracted-wallpapers-", ".tmp")
            temp = pending
            FileOutputStream(pending.toFile()).use { stream ->
                stream.write(json.encodeToString(map).toByteArray(Charsets.UTF_8))
                stream.fd.sync()
            }
            replaceSnapshot(pending, target)
            true
        } catch (error: Exception) {
            logger.log(Level.WARNING, "Could not write the extracted wallpaper index", error)
            false
        } finally {
            temp?.let {
                runCatching { Files.deleteIfExists(it) }.onFailure { error ->
                    logger.log(Level.WARNING, "Could not remove the temporary extracted wallpaper index", error)
                }
            }
        }
    }

    private fun directoryStatus(dir: File): ExtractedRecordAvailability =
        if (storageAvailable(dir)) {
            pathStatus(dir.canonicalFile.toPath(), directory = true)
        } else {
            ExtractedRecordAvailability.UNAVAILABLE
        }

    private fun recordStatus(record: ExtractedWallpaperRecord): ExtractedRecordAvailability = checkStorage {
        val dir = File(record.outputDir)
        val outputStatus = directoryStatus(dir)
        if (outputStatus != ExtractedRecordAvailability.VALID) return@checkStorage outputStatus
        val output = dir.canonicalFile.toPath()
        var status = ExtractedRecordAvailability.MISSING
        for (sample in record.samples()) {
            val sampleStatus = checkStorage {
                val path = File(sample).canonicalFile.toPath()
                if (path == output || !path.startsWith(output)) ExtractedRecordAvailability.MISSING
                else pathStatus(path, directory = false)
            }
            if (sampleStatus == ExtractedRecordAvailability.VALID) return@checkStorage sampleStatus
            if (sampleStatus == ExtractedRecordAvailability.UNAVAILABLE) status = sampleStatus
        }
        status
    }

    private inline fun checkStorage(check: () -> ExtractedRecordAvailability): ExtractedRecordAvailability =
        try {
            check()
        } catch (_: IOException) {
            ExtractedRecordAvailability.UNAVAILABLE
        } catch (_: SecurityException) {
            ExtractedRecordAvailability.UNAVAILABLE
        }

    private fun pathStatus(path: Path, directory: Boolean): ExtractedRecordAvailability {
        val attributes = try {
            Files.readAttributes(path, BasicFileAttributes::class.java)
        } catch (_: NoSuchFileException) {
            // Emulated storage can hide entries when a parent is inaccessible.
            val parent = path.parent ?: return ExtractedRecordAvailability.UNAVAILABLE
            return when (pathStatus(parent, directory = true)) {
                ExtractedRecordAvailability.UNAVAILABLE -> ExtractedRecordAvailability.UNAVAILABLE
                else -> ExtractedRecordAvailability.MISSING
            }
        }
        if (!Files.isReadable(path)) return ExtractedRecordAvailability.UNAVAILABLE
        val matchesKind = if (directory) attributes.isDirectory else attributes.isRegularFile
        return if (matchesKind) ExtractedRecordAvailability.VALID else ExtractedRecordAvailability.MISSING
    }

    companion object {
        private val logger = Logger.getLogger(ExtractedWallpaperStore::class.java.name)

        @Volatile
        private var sharedInstance: ExtractedWallpaperStore? = null

        fun getInstance(context: Context): ExtractedWallpaperStore =
            sharedInstance ?: synchronized(this) {
                val appContext = context.applicationContext
                sharedInstance ?: run {
                    val appDataDir = appContext.dataDir.canonicalPath
                    val appExternalDirs = (appContext.getExternalFilesDirs(null) + appContext.externalCacheDirs)
                        .mapNotNull { it?.path?.let(::canonicalPath) }
                    ExtractedWallpaperStore(
                        storageFileProvider = { File(appContext.filesDir, "extracted_wallpapers.json") },
                        storageAvailable = { dir ->
                            isAndroidStorageAvailable(dir, appDataDir, appExternalDirs)
                        },
                        replaceSnapshot = ::moveSnapshot
                    ).also { sharedInstance = it }
                }
            }

        internal fun normalizeSourceKey(path: String): String {
            if (path.isBlank()) return ""
            return canonicalPath(path)?.toString() ?: path
        }

        private fun canonicalPath(path: String): Path? =
            path.takeUnless { it.isBlank() }?.let {
                runCatching { File(it).canonicalFile.toPath() }.getOrNull()
            }

        private fun isSampleInOutput(sample: Path, output: Path): Boolean =
            sample != output && sample.startsWith(output) &&
                Files.isRegularFile(sample) && Files.isReadable(sample)

        internal fun isAndroidStorageAvailable(
            dir: File,
            appDataDir: String,
            appExternalDirs: List<Path>,
            state: String = Environment.getExternalStorageState(dir),
            hasAllFilesAccess: () -> Boolean = StorageAccess::hasAllFilesAccess
        ): Boolean {
            val canonicalDir = dir.canonicalFile
            val path = canonicalDir.path
            if (path == appDataDir || path.startsWith("$appDataDir/")) return true
            val isAppExternal = appExternalDirs.any(canonicalDir.toPath()::startsWith)
            val isMounted = state == Environment.MEDIA_MOUNTED || state == Environment.MEDIA_MOUNTED_READ_ONLY
            if (isAppExternal) return isMounted
            if (StorageAccess.isRootProtectedPath(path, appDataDir)) return false
            if (isMounted) return hasAllFilesAccess()
            // Unknown is normal for internal storage and for removed external volumes.
            return state == Environment.MEDIA_UNKNOWN &&
                listOf("/storage", "/sdcard", "/mnt", "/data/media").none {
                    path == it || path.startsWith("$it/")
                }
        }

        private fun moveSnapshot(temp: Path, target: Path) {
            try {
                Files.move(temp, target, ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, target, REPLACE_EXISTING)
            }
        }
    }
}
