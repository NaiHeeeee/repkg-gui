package com.naihe.repkggui.core

import android.content.Context
import android.net.Uri
import com.naihe.repkggui.root.RootRepkgClient
import com.naihe.repkggui.root.decodeRootResponse
import kotlinx.coroutines.CancellationException
import com.naihe.repkggui.root.RootScannedFileDto
import com.naihe.repkggui.root.RootWallpaperInspectDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlinx.coroutines.ensureActive
import java.security.MessageDigest
import java.util.Locale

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
    val extractedSourceKey: String = id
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

class WallpaperRepository(private val context: Context) {
    private val previewCacheDir: File
        get() = File(context.cacheDir, "wallpaper_previews").apply { mkdirs() }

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

        // 1. Scan normal accessible storage paths directly in-process
        for (root in normalRoots) {
            val files = StorageAccess.scanFilesRecursive(
                File(root),
                StorageAccess.SUPPORTED_LIBRARY_EXTENSIONS
            )
            for (file in files) {
                val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
                if (!itemsById.containsKey(canonical)) {
                    inspectWallpaperFile(file, managedCanonical)?.let { item ->
                        itemsById[item.id] = item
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
                            rootService.scanDirectory(root, "pkg,mpkg", 8)
                                .decodeRootResponse<List<RootScannedFileDto>>()
                        } catch (error: Exception) {
                            errors.add("$root: " + (error.message ?: "Root scan failed"))
                            continue
                        }
                        for (file in scanned) {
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
                                    extractedSourceKey = ExtractedWallpaperStore.normalizeSourceKey(dto.filePath)
                                )
                            } catch (error: Exception) {
                                errors.add(file.path + ": " + (error.message ?: "Root inspection failed"))
                            }
                        }
                    }
                }
            }
        }

        LibraryScanResult(
            items = deduplicateWallpapers(itemsById.values.toList()),
            blockedRootPaths = blockedRootPaths,
            rootAuthFailed = rootAuthFailed,
            errors = errors
        )
    }

    private fun inspectWallpaperFile(file: File, managedCanonical: String): WallpaperItem? {
        if (!file.isFile || !file.canRead()) return null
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

        val project = projectJsonText?.let { text ->
            runCatching {
                NativeRepkg.json.decodeFromString<WallpaperProjectJson>(text)
            }.getOrNull()
        }

        val previewPath = resolvePreviewImage(
            file = file,
            isMpkg = isMpkg,
            declaredPreview = project?.preview,
            embeddedPreviewEntry = inspection?.embeddedPreviewEntry
        )

        val canonical = ExtractedWallpaperStore.normalizeSourceKey(file.absolutePath)
        val isManaged = managedCanonical.isNotBlank() &&
            (canonical.startsWith("$managedCanonical/") || canonical == managedCanonical)

        val fallbackTitle = file.nameWithoutExtension
        return WallpaperItem(
            id = canonical,
            filePath = file.absolutePath,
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
        embeddedPreviewEntry: String?
    ): String? {
        fun siblingPreview(): String? {
            val parent = file.parentFile ?: return null
            val candidates = buildList {
                if (!declaredPreview.isNullOrBlank() && !declaredPreview.contains('/') && !declaredPreview.contains('\\')) {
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

        fun embeddedPreview(): String? {
            val entry = embeddedPreviewEntry ?: return null
            val ext = entry.substringAfterLast('.', "jpg").lowercase(Locale.ROOT)
                .takeIf { it.matches(Regex("[a-z0-9]{2,5}")) } ?: "jpg"
            val hash = sha1Hex("${file.absolutePath}|${file.lastModified()}|${file.length()}|$entry")
            val cached = File(previewCacheDir, "$hash.$ext")
            if (cached.isFile && cached.length() > 0L) {
                return cached.absolutePath
            }
            val extracted = NativeRepkg.extractPreviewToFile(
                pkgPath = file.absolutePath,
                entryName = entry,
                outPath = cached.absolutePath
            )
            return if (extracted && cached.isFile && cached.length() > 0L) cached.absolutePath else null
        }

        return if (isMpkg) {
            embeddedPreview() ?: siblingPreview()
        } else {
            siblingPreview() ?: embeddedPreview()
        }
    }

    internal data class ImportResult(
        val imported: Int,
        val duplicates: Int,
        val skippedUnsupported: Int,
        val firstError: String?
    )

    internal suspend fun importWallpaperUris(
        uris: List<Uri>,
        managedDirPath: String
    ): ImportResult = withContext(Dispatchers.IO) {
        val managedDir = File(managedDirPath)
        val duplicateIndex = ManagedWallpaperFiles.createDuplicateIndex(managedDir)
        var imported = 0
        var duplicates = 0
        var skippedUnsupported = 0
        var firstError: String? = null
        for (uri in uris) {
            ensureActive()
            try {
                when (
                    ManagedWallpaperFiles.importPackage(
                        root = managedDir,
                        displayName = StorageAccess.queryDisplayName(context, uri),
                        duplicateIndex = duplicateIndex
                    ) {
                        context.contentResolver.openInputStream(uri) ?: throw IOException(uri.toString())
                    }
                ) {
                    PackageImportOutcome.IMPORTED -> imported++
                    PackageImportOutcome.DUPLICATE -> duplicates++
                    PackageImportOutcome.UNSUPPORTED -> skippedUnsupported++
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (firstError == null) firstError = error.message ?: error.javaClass.simpleName
            }
        }
        ImportResult(imported, duplicates, skippedUnsupported, firstError)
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
