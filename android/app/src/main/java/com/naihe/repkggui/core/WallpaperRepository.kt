package com.naihe.repkggui.core

import android.content.Context
import android.util.AtomicFile
import com.naihe.repkggui.root.RootRepkgClient
import com.naihe.repkggui.root.decodeRootResponse
import kotlinx.coroutines.CancellationException
import com.naihe.repkggui.root.RootScannedFileDto
import com.naihe.repkggui.root.RootWallpaperInspectDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.util.Locale

@Serializable
data class WallpaperItem(
    val id: String,
    val filePath: String,
    val fileName: String,
    val title: String,
    val description: String?,
    val type: String?,
    val contentRating: String,
    val tags: List<String>,
    val previewPath: String?,
    val fileSize: Long,
    val lastModified: Long,
    val entryCount: Int,
    val texCount: Int,
    val isMpkg: Boolean,
    val isManaged: Boolean,
    val requiresRoot: Boolean = false,
    val contentFingerprint: String? = null,
    val extractedSourceKey: String = id,
    val isTex: Boolean = false,
    val texWidth: Int? = null,
    val texHeight: Int? = null,
    val texFormat: String? = null,
    val texIsGif: Boolean = false,
    val texIsVideo: Boolean = false
) {
    fun normalizedRating(): AgeRatingFilter {
        return when (contentRating.trim().lowercase(Locale.ROOT)) {
            "mature" -> AgeRatingFilter.MATURE
            "questionable" -> AgeRatingFilter.QUESTIONABLE
            else -> AgeRatingFilter.EVERYONE
        }
    }
}

data class LibraryScanResult(
    val items: List<WallpaperItem>,
    val blockedRootPaths: List<String> = emptyList(),
    val rootAuthFailed: Boolean = false,
    val errors: List<String> = emptyList()
)

data class QueuePreviewInfo(
    val previewPath: String? = null,
    val detailLabel: String? = null
)

class WallpaperRepository(private val context: Context) {
    private val previewCacheDir: File
        get() = File(context.cacheDir, "wallpaper_previews").apply { mkdirs() }

    @Serializable
    private data class FileStamp(val size: Long, val modified: Long)

    @Serializable
    private data class LibraryStamp(val source: FileStamp, val parentModified: Long, val project: FileStamp?, val sidecar: FileStamp?)

    @Serializable
    private data class CachedWallpaper(val stamp: LibraryStamp, val item: WallpaperItem)

    private val cacheFile = AtomicFile(File(context.cacheDir, "wallpaper-library-v1.json"))
    private val cacheJson = Json { ignoreUnknownKeys = true }

    private fun libraryStamp(file: File): LibraryStamp {
        fun stamp(path: File) = if (path.isFile) FileStamp(path.length(), path.lastModified()) else null
        return LibraryStamp(
            FileStamp(file.length(), file.lastModified()),
            file.parentFile?.lastModified() ?: 0L,
            file.parentFile?.let { stamp(File(it, "project.json")) },
            stamp(ManagedWallpaperMetadata.sidecar(file))
        )
    }

    private fun readLibraryCache(): Map<String, CachedWallpaper> = synchronized(cacheFile) {
        runCatching {
            if (cacheFile.baseFile.length() > 32L * 1024 * 1024) return@synchronized emptyMap()
            cacheJson.decodeFromString<Map<String, CachedWallpaper>>(cacheFile.readFully().decodeToString())
        }.getOrDefault(emptyMap())
    }

    private fun saveLibraryCache(entries: Map<String, CachedWallpaper>) = synchronized(cacheFile) {
        val data = cacheJson.encodeToString(entries).encodeToByteArray()
        if (data.size > 32 * 1024 * 1024) return@synchronized
        runCatching {
            val stream = cacheFile.startWrite()
            try {
                stream.write(data)
                cacheFile.finishWrite(stream)
            } catch (error: Exception) {
                cacheFile.failWrite(stream)
                throw error
            }
        }
    }

    suspend fun scanLibrary(
        scanDirs: List<String>,
        managedDir: String,
        rootModeEnabled: Boolean
    ): LibraryScanResult = withContext(Dispatchers.IO) {
        val ownDataDir = context.dataDir.absolutePath
        val roots = LinkedHashSet<String>()
        if (managedDir.isNotBlank()) roots.add(managedDir)
        scanDirs.filter { it.isNotBlank() }.forEach { roots.add(it) }

        val managedCanonical = runCatching { File(managedDir).canonicalPath }
            .getOrDefault(managedDir)
        val extractionStore = ExtractedWallpaperStore.getInstance(context)
        extractionStore.loadIfNeeded()
        val extractedTex = extractionStore.records.value.values.sortedBy { it.extractedAt }
            .flatMap { it.texOutputs.entries }.associate { it.key to it.value }

        val normalRoots = mutableListOf<String>()
        val rootProtectedRoots = mutableListOf<String>()
        for (root in roots) {
            if (StorageAccess.isRootProtectedPath(root, ownDataDir)) {
                rootProtectedRoots.add(root)
            } else {
                normalRoots.add(root)
            }
        }

        val itemsById = LinkedHashMap<String, WallpaperItem>()
        val previousCache = readLibraryCache()
        val currentCache = LinkedHashMap<String, CachedWallpaper>()

        // 1. Scan normal accessible storage paths directly in-process
        for (root in normalRoots) {
            val files = StorageAccess.scanFilesRecursive(
                File(root),
                StorageAccess.SUPPORTED_LIBRARY_EXTENSIONS
            )
            for (file in files) {
                val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
                val isTex = file.extension.equals("tex", ignoreCase = true)
                if (isTex && shouldSkipExtractedTex(canonical, file.length(), file.lastModified(), extractedTex, managedCanonical)) {
                    continue
                }
                if (!itemsById.containsKey(canonical)) {
                    val stamp = libraryStamp(file)
                    val isManaged = managedCanonical.isNotBlank() &&
                        (canonical.startsWith("$managedCanonical/") || canonical == managedCanonical)
                    val cached = previousCache[canonical]?.takeIf { it.stamp == stamp && it.item.isManaged == isManaged &&
                        it.item.previewPath?.let { path -> File(path).isFile && File(path).length() > 0L } == true }
                    val item = cached?.item ?: inspectWallpaperFile(file, managedCanonical)
                    item?.let {
                        itemsById[item.id] = item
                        if (libraryStamp(file) == stamp) currentCache[canonical] = CachedWallpaper(stamp, item)
                    }
                }
            }
        }

        // 2. Scan sandbox-protected paths (e.g. /data/user/0/io.wallpaperengine.weclient/files/downloads)
        val blockedRootPaths = mutableListOf<String>()
        var rootAuthFailed = false
        val errors = mutableListOf<String>()
        if (rootProtectedRoots.isNotEmpty()) {
            if (!rootModeEnabled) {
                blockedRootPaths.addAll(rootProtectedRoots)
            } else {
                val rootService = try {
                    RootRepkgClient.ensureConnected(context)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    errors.add(error.message ?: "Root connection failed")
                    null
                }
                if (rootService == null) {
                    rootAuthFailed = true
                    blockedRootPaths.addAll(rootProtectedRoots)
                } else {
                    for (root in rootProtectedRoots) {
                        val scanned = try {
                            rootService.scanDirectory(root, "pkg,mpkg,tex", 8)
                                .decodeRootResponse<List<RootScannedFileDto>>()
                        } catch (error: Exception) {
                            errors.add("$root: " + (error.message ?: "Root scan failed"))
                            continue
                        }
                        for (file in scanned) {
                            if (shouldSkipRootScannedFile(file, extractedTex, managedCanonical)) continue
                            if (itemsById.containsKey(file.path)) continue
                            try {
                                val dto = rootService.inspectWallpaper(file.path)
                                    .decodeRootResponse<RootWallpaperInspectDto>()
                                check(dto.ok) { dto.error ?: "Root inspection failed" }
                                itemsById[dto.filePath] = WallpaperItem(
                                    id = dto.filePath,
                                    filePath = dto.filePath,
                                    fileName = dto.fileName,
                                    title = dto.title.ifBlank { File(dto.filePath).nameWithoutExtension },
                                    description = dto.description,
                                    type = dto.type,
                                    contentRating = dto.contentRating,
                                    tags = dto.tags,
                                    previewPath = RootRepkgClient.cachePreview(context, rootService, dto),
                                    fileSize = dto.fileSize,
                                    lastModified = dto.lastModified,
                                    entryCount = dto.entryCount,
                                    texCount = dto.texCount,
                                    isMpkg = dto.isMpkg,
                                    isManaged = false,
                                    requiresRoot = true,
                                    contentFingerprint = dto.contentFingerprint,
                                    extractedSourceKey = ExtractedWallpaperStore.normalizeSourceKey(dto.filePath),
                                    isTex = dto.isTex,
                                    texWidth = dto.texWidth,
                                    texHeight = dto.texHeight,
                                    texFormat = dto.texFormat,
                                    texIsGif = dto.texIsGif,
                                    texIsVideo = dto.texIsVideo
                                )
                            } catch (error: Exception) {
                                errors.add(file.path + ": " + (error.message ?: "Root inspection failed"))
                            }
                        }
                    }
                }
            }
        }

        if (currentCache != previousCache) saveLibraryCache(currentCache)
        LibraryScanResult(
            items = deduplicateWallpapers(itemsById.values.toList()),
            blockedRootPaths = blockedRootPaths,
            rootAuthFailed = rootAuthFailed,
            errors = errors
        )
    }

    suspend fun inspectQueueFilePreview(
        path: String,
        rootModeEnabled: Boolean
    ): QueuePreviewInfo = withContext(Dispatchers.IO) {
        val ownDataDir = context.dataDir.absolutePath
        val file = File(path)
        val needsRoot = StorageAccess.isRootProtectedPath(path, ownDataDir) || !file.canRead()
        if (needsRoot) {
            if (!rootModeEnabled) return@withContext QueuePreviewInfo()
            val rootService = try {
                RootRepkgClient.ensureConnected(context)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            } ?: return@withContext QueuePreviewInfo()
            val dto = runCatching {
                rootService.inspectWallpaper(path).decodeRootResponse<RootWallpaperInspectDto>()
            }.getOrNull()?.takeIf { it.ok } ?: return@withContext QueuePreviewInfo()
            val preview = runCatching { RootRepkgClient.cachePreview(context, rootService, dto) }.getOrNull()
            return@withContext QueuePreviewInfo(
                previewPath = preview,
                detailLabel = buildQueueDetailLabel(
                    isTex = dto.isTex,
                    texWidth = dto.texWidth,
                    texHeight = dto.texHeight,
                    texFormat = dto.texFormat,
                    texCount = dto.texCount
                )
            )
        }
        val item = inspectWallpaperFile(file, managedCanonical = "") ?: return@withContext QueuePreviewInfo()
        QueuePreviewInfo(
            previewPath = item.previewPath,
            detailLabel = buildQueueDetailLabel(
                isTex = item.isTex,
                texWidth = item.texWidth,
                texHeight = item.texHeight,
                texFormat = item.texFormat,
                texCount = item.texCount
            )
        )
    }

    private fun buildQueueDetailLabel(
        isTex: Boolean,
        texWidth: Int?,
        texHeight: Int?,
        texFormat: String?,
        texCount: Int
    ): String? = if (isTex) {
        listOfNotNull(
            if (texWidth != null && texHeight != null && texWidth > 0 && texHeight > 0) "${texWidth}×${texHeight}" else null,
            texFormat?.takeIf { it.isNotBlank() }
        ).joinToString(" · ").takeIf { it.isNotEmpty() }
    } else if (texCount > 0) {
        "$texCount TEX"
    } else {
        null
    }

    private fun inspectWallpaperFile(file: File, managedCanonical: String): WallpaperItem? {
        if (!file.isFile || !file.canRead()) return null
        val canonical = ExtractedWallpaperStore.normalizeSourceKey(file.absolutePath)
        val isManaged = managedCanonical.isNotBlank() &&
            (canonical.startsWith("$managedCanonical/") || canonical == managedCanonical)

        if (file.extension.equals("tex", ignoreCase = true)) {
            val texResp = NativeRepkg.inspectTexParsed(file.absolutePath)
            if (!texResp.ok) return null
            val tex = texResp.inspection
            val previewPath = resolveRenderedPreview(file, entryName = null)
            val texType = when {
                tex?.isVideo == true -> "TEX (MP4)"
                tex?.isGif == true -> "TEX (GIF)"
                else -> "TEX"
            }
            return WallpaperItem(
                id = canonical,
                filePath = canonical,
                fileName = file.name,
                title = file.nameWithoutExtension,
                description = null,
                type = texType,
                contentRating = "Everyone",
                tags = emptyList(),
                previewPath = previewPath,
                fileSize = file.length(),
                lastModified = file.lastModified(),
                entryCount = 1,
                texCount = 1,
                isMpkg = false,
                isManaged = isManaged,
                requiresRoot = false,
                contentFingerprint = StorageAccess.computeQuickContentFingerprint(file),
                isTex = true,
                texWidth = tex?.width?.takeIf { it > 0 },
                texHeight = tex?.height?.takeIf { it > 0 },
                texFormat = tex?.format?.takeIf { it.isNotBlank() },
                texIsGif = tex?.isGif == true,
                texIsVideo = tex?.isVideo == true
            )
        }

        val inspectResp = NativeRepkg.inspectPackageParsed(file.absolutePath)
        val inspection = inspectResp.inspection
        val isMpkg = file.extension.equals("mpkg", ignoreCase = true)

        val siblingDir = file.parentFile
        val diskProjectBytes = siblingDir?.let { File(it, "project.json") }
            ?.takeIf { it.isFile && it.length() <= 4L * 1024 * 1024 }
            ?.let { runCatching { it.readText() }.getOrNull() }
            ?.removePrefix("\uFEFF")

        val projectJsonText = if (isMpkg) {
            inspection?.embeddedProjectJson ?: diskProjectBytes
        } else {
            diskProjectBytes ?: inspection?.embeddedProjectJson
        }

        val project = (if (isManaged) ManagedWallpaperMetadata.read(file) else null) ?: projectJsonText?.let { text ->
            runCatching {
                NativeRepkg.json.decodeFromString<WallpaperProjectJson>(text)
            }.getOrNull()
        }

        val previewPath = resolvePreviewImage(
            file = file,
            isMpkg = isMpkg,
            declaredPreview = project?.preview,
            inspection = inspection
        )

        val fallbackTitle = file.nameWithoutExtension
        return WallpaperItem(
            id = canonical,
            filePath = canonical,
            fileName = file.name,
            title = project?.title?.takeIf { it.isNotBlank() } ?: fallbackTitle,
            description = project?.description?.takeIf { it.isNotBlank() },
            type = project?.type?.takeIf { it.isNotBlank() },
            contentRating = project?.contentrating?.takeIf { it.isNotBlank() } ?: "Everyone",
            tags = project?.tags?.filter { it.isNotBlank() } ?: emptyList(),
            previewPath = previewPath,
            fileSize = file.length(),
            lastModified = file.lastModified(),
            entryCount = inspection?.entryCount ?: 0,
            texCount = inspection?.texCount ?: 0,
            isMpkg = isMpkg,
            isManaged = isManaged,
            requiresRoot = false,
            contentFingerprint = StorageAccess.computeQuickContentFingerprint(file)
        )
    }

    private fun resolvePreviewImage(
        file: File,
        isMpkg: Boolean,
        declaredPreview: String?,
        inspection: PackageInspectionDto?
    ): String? {
        fun siblingPreview(): String? {
            val parent = file.parentFile ?: return null
            val candidates = buildList {
                if (!declaredPreview.isNullOrBlank() &&
                    !declaredPreview.contains('/') &&
                    !declaredPreview.contains('\\') &&
                    !declaredPreview.equals("project.json", ignoreCase = true)
                ) {
                    add(declaredPreview)
                }
                add("preview.jpg")
                add("preview.png")
                add("preview.gif")
                add("preview.webp")
                add("preview.jpeg")
            }
            return candidates.map { File(parent, it) }
                .firstOrNull { it.isFile && it.length() > 0L }
                ?.absolutePath
        }

        val sibling = siblingPreview()?.let { WallpaperPreviewCandidate(it, embedded = false) }
        return inspection.orderedPreviews(isMpkg, sibling).firstNotNullOfOrNull { candidate ->
            if (candidate.embedded) resolveRenderedPreview(file, entryName = candidate.entry) else candidate.entry
        }
    }

    private fun resolveRenderedPreview(file: File, entryName: String?): String? {
        val hash = sha1Hex("render-v3|${file.absolutePath}|${file.lastModified()}|${file.length()}|${entryName.orEmpty()}")
        val basePath = File(previewCacheDir, hash).absolutePath
        for (ext in listOf("jpg", "png", "gif", "webp")) {
            val existing = File("$basePath.$ext")
            if (existing.isFile && existing.length() > 0L) {
                return existing.absolutePath
            }
        }
        val tempBase = File(previewCacheDir, "tmp-${java.util.UUID.randomUUID()}").absolutePath
        val renderedPath = NativeRepkg.renderPreviewToFile(
            inputPath = file.absolutePath,
            entryName = entryName,
            maxEdge = 720,
            outBasePath = tempBase
        ) ?: return null
        val renderedFile = File(renderedPath)
        return try {
            if (!renderedFile.isFile || renderedFile.length() == 0L) return null
            if (renderedFile.extension.equals("mp4", ignoreCase = true)) {
                val jpgTarget = File("$basePath.jpg")
                val ok = StorageAccess.extractVideoFirstFrame(renderedFile, jpgTarget, maxEdge = 720)
                if (ok && jpgTarget.isFile && jpgTarget.length() > 0L) jpgTarget.absolutePath else null
            } else {
                val ext = renderedFile.extension.lowercase(Locale.ROOT)
                    .takeIf { it in setOf("jpg", "png", "gif", "webp") } ?: return null
                val finalTarget = File("$basePath.$ext")
                java.nio.file.Files.move(
                    renderedFile.toPath(),
                    finalTarget.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING
                )
                finalTarget.absolutePath
            }
        } finally {
            renderedFile.delete()
        }
    }

    suspend fun managedLibraryStats(path: String): ManagedLibraryStats = withContext(Dispatchers.IO) {
        ManagedWallpaperFiles.stats(File(path))
    }

    internal suspend fun clearManagedLibrary(path: String): ManagedFileResult = withContext(Dispatchers.IO) {
        ManagedWallpaperFiles.clear(ManagedWallpaperFiles.directory(path))
    }

    internal suspend fun managedDirectoryChange(current: String, candidate: String): String? =
        withContext(Dispatchers.IO) {
            val target = ManagedWallpaperFiles.directory(candidate, writable = true)
            target.path.takeUnless { target.canonicalFile == File(current).canonicalFile }
        }

    internal suspend fun migrateManagedLibrary(
        current: String,
        target: String,
        switchDirectory: suspend () -> Unit
    ): ManagedFileResult = withContext(Dispatchers.IO) {
        ManagedWallpaperFiles.migrate(
            ManagedWallpaperFiles.directory(current),
            ManagedWallpaperFiles.directory(target, writable = true),
            switchDirectory
        )
    }

    suspend fun deleteManagedWallpaper(item: WallpaperItem, managedDir: String): Boolean =
        withContext(Dispatchers.IO) {
            item.isManaged && managedDir.isNotBlank() &&
                ManagedWallpaperFiles.delete(File(managedDir), File(item.filePath))
        }

    private fun sha1Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(input.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        internal fun shouldSkipRootScannedFile(
            file: RootScannedFileDto,
            extractedTex: Map<String, ExtractedTexOutput>,
            managedCanonical: String
        ): Boolean = File(file.name).extension.equals("tex", ignoreCase = true) &&
            shouldSkipExtractedTex(file.path, file.size, file.lastModified, extractedTex, managedCanonical)

        internal fun shouldSkipExtractedTex(
            fileCanonical: String,
            size: Long,
            lastModified: Long,
            extractedTex: Map<String, ExtractedTexOutput>,
            managedCanonical: String
        ): Boolean {
            val output = extractedTex[fileCanonical] ?: return false
            return output.size == size && output.lastModified == lastModified &&
                !isPathInside(fileCanonical, managedCanonical)
        }

        private fun isPathInside(path: String, root: String): Boolean {
            val normalizedPath = path.replace('\\', '/').trimEnd('/')
            val normalizedRoot = root.replace('\\', '/').trimEnd('/')
            if (normalizedRoot.isEmpty()) return false
            return normalizedPath == normalizedRoot || normalizedPath.startsWith("$normalizedRoot/")
        }

        /**
         * Collapses duplicate package copies across different scan directories (including across
         * normal storage and Root-protected directories) by content fingerprint, keeping the best
         * copy (managed > local non-Root > Root, preferring items with a valid preview).
         */
        internal fun deduplicateWallpapers(items: List<WallpaperItem>): List<WallpaperItem> {
            val result = mutableListOf<WallpaperItem>()
            val indexByFingerprint = HashMap<String, Int>()
            for (item in items) {
                val fp = item.contentFingerprint?.takeIf { it.isNotBlank() }
                if (fp == null) {
                    result.add(item)
                    continue
                }
                val existingIdx = indexByFingerprint[fp]
                if (existingIdx == null) {
                    indexByFingerprint[fp] = result.size
                    result.add(item)
                } else {
                    val existing = result[existingIdx]
                    if (isPreferredDuplicate(candidate = item, current = existing)) {
                        result[existingIdx] = item
                    }
                }
            }
            return result
        }

        private fun isPreferredDuplicate(candidate: WallpaperItem, current: WallpaperItem): Boolean {
            val candRank = duplicateSourceRank(candidate)
            val currRank = duplicateSourceRank(current)
            if (candRank != currRank) return candRank > currRank
            val candHasPreview = !candidate.previewPath.isNullOrBlank()
            val currHasPreview = !current.previewPath.isNullOrBlank()
            if (candHasPreview != currHasPreview) return candHasPreview
            return candidate.lastModified > current.lastModified
        }

        private fun duplicateSourceRank(item: WallpaperItem): Int = when {
            item.isManaged -> 3
            !item.requiresRoot -> 2
            else -> 1
        }
    }
}
