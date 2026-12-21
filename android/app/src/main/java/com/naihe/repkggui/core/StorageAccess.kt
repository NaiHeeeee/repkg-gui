package com.naihe.repkggui.core

import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.core.graphics.scale
import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.LinkOption
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object StorageAccess {
    const val MAX_INCOMING_BATCH = 64
    private const val MAX_INCOMING_FILE_BYTES = 1024L * 1024 * 1024
    private const val MAX_INCOMING_CACHE_BYTES = 4L * MAX_INCOMING_FILE_BYTES
    private const val SHARE_RETENTION_MS = 24L * 60 * 60 * 1000
    private val incomingLock = Any()
    private var incomingInitialized = false
    val SUPPORTED_EXTRACT_EXTENSIONS = setOf("pkg", "mpkg", "tex")
    val SUPPORTED_LIBRARY_EXTENSIONS = setOf("pkg", "mpkg", "tex")
    val SUPPORTED_PACK_MEDIA_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "bmp", "gif", "mp4")
    private val GALLERY_EXTENSIONS = setOf(
        "png", "jpg", "jpeg", "gif", "webp", "bmp", "mp4", "webm", "mkv", "mov", "avi"
    )

    fun hasAllFilesAccess(): Boolean = Environment.isExternalStorageManager()

    fun createAllFilesAccessIntent(context: Context): Intent {
        return runCatching {
            Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
        }.getOrElse {
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
        }
    }

    fun isSupportedExtractFile(nameOrPath: String): Boolean {
        val ext = nameOrPath.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in SUPPORTED_EXTRACT_EXTENSIONS
    }

    fun isSupportedLibraryFile(nameOrPath: String): Boolean {
        val ext = nameOrPath.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in SUPPORTED_LIBRARY_EXTENSIONS
    }

    fun isSupportedPackMediaFile(nameOrPath: String): Boolean {
        val ext = nameOrPath.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in SUPPORTED_PACK_MEDIA_EXTENSIONS
    }

    internal fun cleanupPackStage(context: Context) {
        synchronized(incomingLock) {
            File(context.cacheDir, "pack-stage").deleteRecursively()
            val cutoff = System.currentTimeMillis() - SHARE_RETENTION_MS
            File(context.cacheDir, "shared_resources").listFiles().orEmpty()
                .filter { it.lastModified() < cutoff }.forEach { it.deleteRecursively() }
        }
    }

    internal fun deletePackCache(file: File) {
        file.delete()
        file.parentFile?.takeIf { it.parentFile?.name == "pack-stage" }?.delete()
    }

    internal fun resolvePickerFile(
        context: Context,
        uri: Uri,
        allowedExtensions: Set<String>? = null
    ): IncomingFile? {
        if (uri.scheme != "content") return null
        val displayName = queryDisplayName(context, uri)?.takeIf { it.isNotBlank() } ?: "file.bin"
        if (allowedExtensions != null) {
            val ext = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
            if (ext !in allowedExtensions) return null
        }
        if (hasAllFilesAccess()) {
            val direct = resolveTrustedPickerFile(context, uri)
            if (direct != null) return IncomingFile(direct, displayName, false)
        }
        return synchronized(incomingLock) {
            runCatching {
                val stage = File(context.cacheDir, "pack-stage").apply { mkdirs() }
                val existing = stage.listFiles().orEmpty()
                val available = MAX_INCOMING_CACHE_BYTES - existing.sumOf { it.walkTopDown().filter(File::isFile).sumOf(File::length) }
                require(available > 0)
                val folder = File(stage, java.util.UUID.randomUUID().toString()).apply { mkdirs() }
                val safeName = sanitizeLocalFileName(displayName).takeUnless { it == "." || it == ".." } ?: "file.bin"
                val target = File(folder, safeName)
                try {
                    val input = requireNotNull(context.contentResolver.openInputStream(uri))
                    input.use { source ->
                        target.outputStream().use { dest ->
                            copyBounded(source, dest, minOf(available, MAX_INCOMING_FILE_BYTES))
                        }
                    }
                    IncomingFile(target, displayName, true)
                } catch (error: Exception) {
                    target.delete()
                    folder.delete()
                    throw error
                }
            }.getOrNull()
        }
    }

    fun collectPackMediaInDirectory(dirPath: String, maxFiles: Int = 512): List<File> {
        val root = File(dirPath)
        if (!root.isDirectory) return emptyList()
        val results = mutableListOf<File>()
        val stack = ArrayDeque<File>()
        stack.add(root)
        while (stack.isNotEmpty() && results.size < maxFiles) {
            val current = stack.removeLast()
            val children = current.listFiles() ?: continue
            for (child in children) {
                if (Files.isSymbolicLink(child.toPath())) continue
                if (child.isDirectory) {
                    stack.add(child)
                } else if (child.isFile && isSupportedPackMediaFile(child.name)) {
                    results.add(child)
                    if (results.size >= maxFiles) break
                }
            }
        }
        results.sortBy { it.absolutePath }
        return results
    }

    /**
     * Identifies Android sandbox-protected paths that normal apps cannot read directly even with
     * MANAGE_EXTERNAL_STORAGE (e.g. another app's `/data/user/0/<pkg>/...` or Android/data).
     */
    fun isRootProtectedPath(path: String, ownAppDataDir: String? = null): Boolean {
        val normalized = path.trim().replace(Regex("/+"), "/")
        if (!normalized.startsWith("/")) return false
        val own = ownAppDataDir?.trim()?.replace(Regex("/+"), "/")?.trimEnd('/')
        if (!own.isNullOrEmpty() && (normalized == own || normalized.startsWith("$own/"))) {
            return false
        }
        return listOf("/data/user", "/data/user_de", "/data/data", "/data/media", "/data/misc",
            "/sdcard/Android/data", "/sdcard/Android/obb").any {
            normalized == it || normalized.startsWith("$it/")
        } || Regex("^/storage/emulated/[0-9]+/Android/(data|obb)(/|$)")
            .containsMatchIn(normalized)
    }

    /**
     * Converts a SAF tree URI (from OpenDocumentTree) into a real POSIX path on primary external
     * storage when possible (e.g., primary:Download/Wallpapers -> /storage/emulated/0/Download/Wallpapers).
     */
    fun resolveTreeUriToPath(uri: Uri): String? {
        if (uri.scheme != "content" || uri.authority != "com.android.externalstorage.documents") return null
        return runCatching {
            val docId = DocumentsContract.getTreeDocumentId(uri)
            resolveDocumentIdToPath(docId)
        }.getOrNull()
    }

    internal fun resolveDocumentIdToPath(docId: String): String? {
        val parts = docId.split(':', limit = 2)
        if (parts.size != 2) return null
        val volume = parts[0]
        val raw = parts[1]
        if (raw.split('/').any { it == "." || it == ".." } || '\u0000' in raw) return null
        val rel = raw.trimStart('/')
        return when {
            volume.equals("primary", ignoreCase = true) -> {
                val base = Environment.getExternalStorageDirectory().absolutePath
                if (rel.isEmpty()) base else "$base/$rel"
            }
            volume.equals("raw", ignoreCase = true) -> {
                raw.takeIf { it.startsWith("/") }
            }
            volume.matches(Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")) -> {
                if (rel.isEmpty()) "/storage/$volume" else "/storage/$volume/$rel"
            }
            else -> null
        }
    }

    fun queryDisplayName(context: Context, uri: Uri, signal: android.os.CancellationSignal? = null): String? {
        if (uri.scheme == "file") {
            return uri.path?.let { File(it).name }
        }
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null, signal)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    fun queryFileSize(context: Context, uri: Uri, signal: android.os.CancellationSignal? = null): Long? {
        if (uri.scheme == "file") {
            return uri.path?.let { File(it).length().takeIf { len -> len > 0L } }
        }
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null, signal)
                ?.use { cursor ->
                    if (cursor.moveToFirst() && !cursor.isNull(0)) {
                        cursor.getLong(0).takeIf { it > 0L }
                    } else null
                }
        }.getOrNull()
    }

    internal data class IncomingFile(val file: File, val displayName: String, val cached: Boolean)

    /** Only the in-app system picker can opt into path-based reads from external storage. */
    internal fun resolveIncomingFile(context: Context, uri: Uri, fromPicker: Boolean): IncomingFile? {
        if (uri.scheme != "content") return null
        val displayName = queryDisplayName(context, uri)?.takeIf { it.isNotBlank() } ?: "incoming.pkg"
        if (!isSupportedExtractFile(displayName)) return null

        if (fromPicker && hasAllFilesAccess()) {
            val direct = resolveTrustedPickerFile(context, uri)
            if (direct != null) return IncomingFile(direct, displayName, false)
        }

        return synchronized(incomingLock) {
            runCatching {
                val stage = File(context.cacheDir, "incoming").apply { mkdirs() }
                val files = requireNotNull(stage.listFiles())
                if (!incomingInitialized) {
                    // Files from a previous process no longer belong to a queue.
                    files.filter(File::isFile).forEach(File::delete)
                    incomingInitialized = true
                }
                val available = MAX_INCOMING_CACHE_BYTES - files.sumOf(File::length)
                require(available > 0)
                val ext = displayName.substringAfterLast('.').lowercase(Locale.ROOT)
                val target = File.createTempFile("incoming-", ".$ext", stage)
                try {
                    val input = requireNotNull(context.contentResolver.openInputStream(uri))
                    input.use { source ->
                        target.outputStream().use { dest ->
                            copyBounded(source, dest, minOf(available, MAX_INCOMING_FILE_BYTES))
                        }
                    }
                    IncomingFile(target, displayName, true)
                } catch (error: Exception) {
                    target.delete()
                    throw error
                }
            }.getOrNull()
        }
    }

    private val TRUSTED_PICKER_AUTHORITIES = setOf(
        "com.android.externalstorage.documents",
        "com.android.providers.downloads.documents",
        "com.android.providers.media.documents"
    )

    private fun resolveTrustedPickerFile(context: Context, uri: Uri): File? {
        val authority = uri.authority ?: return null
        if (authority !in TRUSTED_PICKER_AUTHORITIES) return null
        val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return null
        val candidatePath = when {
            docId.startsWith("primary:", ignoreCase = true) ||
                docId.startsWith("raw:", ignoreCase = true) ||
                docId.substringBefore(':').matches(Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")) -> {
                resolveDocumentIdToPath(docId)
            }
            authority == "com.android.providers.downloads.documents" -> {
                val numericId = docId.removePrefix("msf:").takeIf { it.all(Char::isDigit) && it.isNotEmpty() }
                numericId?.let { queryMediaStorePath(context, it) }
            }
            authority == "com.android.providers.media.documents" -> {
                val numericId = docId.substringAfter(':', "").takeIf { it.all(Char::isDigit) && it.isNotEmpty() }
                numericId?.let { queryMediaStorePath(context, it) }
            }
            else -> null
        } ?: return null

        val primaryRoot = Environment.getExternalStorageDirectory()
        val roots = buildList {
            add(primaryRoot)
            val volume = docId.substringBefore(':')
            if (volume.matches(Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}"))) {
                add(File("/storage/$volume"))
            }
        }
        return validateDirectExternalFile(File(candidatePath), roots)
    }

    @Suppress("DEPRECATION")
    private fun queryMediaStorePath(context: Context, mediaId: String): String? = runCatching {
        context.contentResolver.query(
            MediaStore.Files.getContentUri("external"),
            arrayOf(MediaStore.MediaColumns.DATA),
            "${MediaStore.MediaColumns._ID} = ?",
            arrayOf(mediaId),
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.startsWith("/") } else null
        }
    }.getOrNull()

    internal fun validateDirectExternalFile(candidate: File, allowedRoots: List<File>): File? {
        for (root in allowedRoots) {
            val safe = containedRegularFile(root, candidate) ?: continue
            val relative = runCatching {
                safe.relativeTo(root.canonicalFile).invariantSeparatorsPath
            }.getOrNull() ?: continue
            val top = relative.substringBefore('/')
            val second = relative.substringAfter('/', "").substringBefore('/').lowercase(Locale.ROOT)
            val inRestrictedAndroidDir = top.equals("Android", ignoreCase = true) &&
                second in setOf("data", "obb", "media")
            if (!inRestrictedAndroidDir && safe.canRead() && !isRootProtectedPath(safe.path)) {
                return safe
            }
        }
        return null
    }

    internal fun copyBounded(input: InputStream, output: OutputStream, limit: Long) {
        val buffer = ByteArray(64 * 1024)
        var remaining = limit
        while (true) {
            val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining + 1).toInt())
            if (count < 0) return
            if (count > remaining) throw java.io.IOException("File exceeds the byte limit")
            output.write(buffer, 0, count)
            remaining -= count
        }
    }

    internal fun containedRegularFile(root: File, file: File): File? {
        val rootPath = root.absoluteFile.toPath()
        val filePath = file.absoluteFile.toPath()
        if (rootPath != rootPath.normalize() || filePath != filePath.normalize()) return null
        if (filePath == rootPath || !filePath.startsWith(rootPath)) return null
        if (generateSequence(filePath) { it.parent }.any(Files::isSymbolicLink)) return null
        if (!Files.isRegularFile(filePath, LinkOption.NOFOLLOW_LINKS)) return null
        val canonicalRoot = root.canonicalFile.toPath()
        val canonicalFile = file.canonicalFile
        return canonicalFile.takeIf { it.toPath().startsWith(canonicalRoot) && it.toPath() != canonicalRoot }
    }

    fun uniqueFile(dir: File, fileName: String): File {
        var candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate
        val dot = fileName.lastIndexOf('.')
        val stem = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        var idx = 1
        while (candidate.exists()) {
            candidate = File(dir, "${stem}_${idx}${ext}")
            idx++
        }
        return candidate
    }

    fun sanitizeLocalFileName(name: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim()
        return cleaned.ifEmpty { "file.pkg" }
    }

    /**
     * Computes a fast SHA-256 content fingerprint from total byte size plus head, middle, and tail
     * 64 KiB slices (hashing 100% of files <= 192 KiB, and < 1 ms even for multi-hundred-MB MPKGs).
     */
    fun computeQuickContentFingerprint(channel: FileChannel): String {
        val size = channel.size()
        val digest = MessageDigest.getInstance("SHA-256")
        val sizeBuf = ByteBuffer.allocate(8).putLong(size)
        digest.update(sizeBuf.array())

        val chunkSize = 64 * 1024
        val offsets = when {
            size <= 0L -> emptyList()
            size <= chunkSize.toLong() -> listOf(0L)
            size <= chunkSize.toLong() * 2L -> listOf(0L, size - chunkSize)
            else -> listOf(0L, (size - chunkSize) / 2L, size - chunkSize)
        }
        val readBuf = ByteBuffer.allocate(chunkSize)
        for (offset in offsets) {
            val remaining = (size - offset).coerceAtMost(chunkSize.toLong()).toInt()
            if (remaining <= 0) continue
            readBuf.clear()
            readBuf.limit(remaining)
            var pos = offset
            while (readBuf.hasRemaining()) {
                val n = channel.read(readBuf, pos)
                if (n <= 0) break
                pos += n
            }
            readBuf.flip()
            if (readBuf.hasRemaining()) {
                digest.update(readBuf)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun computeQuickContentFingerprint(file: File): String? = runCatching {
        if (!file.isFile) return null
        FileChannel.open(file.toPath(), StandardOpenOption.READ).use { channel ->
            computeQuickContentFingerprint(channel)
        }
    }.getOrNull()

    /**
     * Recursively scans a directory for supported files while strictly skipping symbolic links
     * and hidden RePKG staging directories to avoid loops or temporary noise.
     */
    fun scanFilesRecursive(
        rootDir: File,
        allowedExtensions: Set<String>,
        maxDepth: Int = 8
    ): List<File> {
        if (!rootDir.exists() || !rootDir.isDirectory) return emptyList()
        val visited = HashSet<String>()
        val results = mutableListOf<File>()

        fun walk(dir: File, depth: Int) {
            if (depth > maxDepth) return
            if (runCatching { Files.isSymbolicLink(dir.toPath()) }.getOrDefault(false)) return
            val canonical = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
            if (!visited.add(canonical)) return

            val children = dir.listFiles() ?: return
            for (child in children) {
                val name = child.name
                if (name.startsWith(".repkg-") || name == "Android") continue
                if (runCatching { Files.isSymbolicLink(child.toPath()) }.getOrDefault(false)) continue
                if (child.isDirectory) {
                    walk(child, depth + 1)
                } else if (child.isFile) {
                    val ext = child.extension.lowercase(Locale.ROOT)
                    if (ext in allowedExtensions) {
                        results.add(child)
                    }
                }
            }
        }

        walk(rootDir, 0)
        return results
    }

    fun scanMediaFiles(context: Context, paths: List<String>) {
        val mediaPaths = paths.filter { path ->
            val ext = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
            ext in GALLERY_EXTENSIONS && File(path).isFile
        }
        if (mediaPaths.isEmpty()) return
        val mimeTypes = mediaPaths.map { path ->
            val ext = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        }.toTypedArray()
        MediaScannerConnection.scanFile(context, mediaPaths.toTypedArray(), mimeTypes, null)
    }

    internal fun toExternalStorageDocumentId(
        dirPath: String,
        primaryRoot: String = Environment.getExternalStorageDirectory().absolutePath
    ): String? {
        val rawDir = dirPath
        val segments = storagePathSegments(rawDir) ?: return null
        val normalizedPrimary = normalizeAbsoluteStoragePath(primaryRoot.trim())
            ?.takeUnless { it == "/" } ?: return null

        fun documentId(path: String): String? {
            for (root in listOf(normalizedPrimary, "/sdcard")) {
                if (path == root || path.startsWith("$root/")) {
                    return "primary:" + path.removePrefix(root).trimStart('/')
                }
            }
            if (!path.startsWith("/storage/")) return null
            val subpath = path.removePrefix("/storage/")
            val volume = subpath.substringBefore('/')
            if (!Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}").matches(volume)) return null
            return "$volume:" + subpath.substringAfter('/', "")
        }

        val rawId = documentId(segments.joinToString("/", prefix = "/"))
        val lexicalId by lazy { normalizeAbsoluteStoragePath(rawDir)?.let(::documentId) }
        val originalId = rawId ?: lexicalId ?: return null
        val nativePath = if (File.separatorChar == '\\' && Regex("^/[A-Za-z]:/").containsMatchIn(rawDir)) {
            rawDir.drop(1)
        } else rawDir
        val candidate = File(nativePath)
        if (!candidate.isAbsolute) {
            // Android-style paths have no local filesystem on Windows.
            return lexicalId?.takeIf { it.substringBefore(':') == originalId.substringBefore(':') }
        }

        val resolved = runCatching {
            val path = candidate.toPath()
            var current = path.root ?: return null
            var missingDepth = 0
            for (part in path) {
                when (part.toString()) {
                    "." -> Unit
                    ".." -> {
                        current = current.parent ?: return null
                        if (missingDepth > 0) missingDepth--
                    }
                    else -> {
                        val next = current.resolve(part)
                        current = if (missingDepth > 0) {
                            missingDepth++
                            next
                        } else {
                            val attributes = try {
                                Files.readAttributes(next, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                            } catch (_: NoSuchFileException) {
                                null
                            }
                            if (attributes == null) {
                                missingDepth = 1
                                next
                            } else {
                                next.toRealPath().also {
                                    if (!Files.isDirectory(it)) return null
                                }
                            }
                        }
                    }
                }
            }
            current.toFile().invariantSeparatorsPath.let { if (it.startsWith('/')) it else "/$it" }
        }.getOrNull() ?: return null
        val resolvedId = documentId(resolved) ?: return null
        return resolvedId.takeIf { it.substringBefore(':') == originalId.substringBefore(':') }
    }

    private fun storagePathSegments(path: String): List<String>? {
        if (!path.startsWith('/') || '\\' in path || '\u0000' in path) return null
        return path.split('/').filter { it.isNotEmpty() && it != "." }
    }

    private fun normalizeAbsoluteStoragePath(path: String): String? {
        val raw = storagePathSegments(path) ?: return null
        val segments = ArrayDeque<String>()
        for (segment in raw) {
            when (segment) {
                ".." -> if (segments.removeLastOrNull() == null) return null
                else -> segments.addLast(segment)
            }
        }
        return segments.joinToString("/", prefix = "/")
    }


    fun openFolder(context: Context, dirPath: String): Boolean {
        val documentId = toExternalStorageDocumentId(dirPath)
        if (documentId != null) {
            val docUri = DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents",
                documentId
            )
            // Do NOT attach FLAG_GRANT_READ_URI_PERMISSION for a manually constructed
            // ExternalStorageProvider URI: Android throws SecurityException because the caller
            // does not hold a SAF grant, whereas DocumentsUI already holds MANAGE_DOCUMENTS.
            val preferredPackages = listOf("com.google.android.documentsui", "com.android.documentsui")
            for (pkg in preferredPackages) {
                val targeted = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(docUri, DocumentsContract.Document.MIME_TYPE_DIR)
                    setPackage(pkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                if (targeted.resolveActivity(context.packageManager) != null &&
                    runCatching { context.startActivity(targeted) }.isSuccess
                ) {
                    return true
                }
            }
            val generic = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(docUri, DocumentsContract.Document.MIME_TYPE_DIR)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (generic.resolveActivity(context.packageManager) != null &&
                runCatching { context.startActivity(generic) }.isSuccess
            ) {
                return true
            }
        }
        // Fallback: open generic system Downloads / Files app
        val downloadsIntent = Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(downloadsIntent) }.isSuccess
    }

    fun createZipArchive(
        cacheRootDir: File,
        baseOutputDir: String,
        filePaths: List<String>
    ): File? {
        if (filePaths.isEmpty()) return null
        val baseDir = File(baseOutputDir)
        val validFiles = runCatching {
            filePaths.map { path ->
                containedRegularFile(baseDir, File(path))?.takeIf(File::canRead) ?: return null
            }
        }.getOrNull() ?: return null
        val shareDir = File(cacheRootDir, "shared_archives").apply { mkdirs() }
        val expiresBefore = System.currentTimeMillis() - SHARE_RETENTION_MS
        shareDir.listFiles()?.filter {
            it.extension == "zip" && it.lastModified() < expiresBefore
        }?.forEach { it.delete() }

        val rawStem = baseDir.name.takeIf { it.isNotBlank() && it != "RePKG-GUI" }
            ?: validFiles.first().parentFile?.name?.takeIf { it.isNotBlank() }
            ?: "RePKG_Extracted"
        val safeStem = sanitizeLocalFileName(rawStem).removeSuffix(".zip").take(40)
            .ifBlank { "RePKG_Extracted" }
        val baseCanonical = runCatching { baseDir.canonicalFile }.getOrNull() ?: return null
        val zipFile = runCatching { File.createTempFile(safeStem.padEnd(3, '_') + "-", ".part", shareDir) }
            .getOrNull() ?: return null
        val usedEntryNames = HashSet<String>()
        return runCatching {
            ZipOutputStream(BufferedOutputStream(zipFile.outputStream(), 64 * 1024)).use { zos ->
                zos.setLevel(Deflater.BEST_SPEED)
                val buffer = ByteArray(64 * 1024)
                for (file in validFiles) {
                    check(containedRegularFile(baseDir, file) != null)
                    var entryName = file.relativeTo(baseCanonical).invariantSeparatorsPath
                    if (!usedEntryNames.add(entryName.lowercase(Locale.ROOT))) {
                        val dot = entryName.lastIndexOf('.')
                        val prefix = if (dot > 0) entryName.substring(0, dot) else entryName
                        val suffix = if (dot > 0) entryName.substring(dot) else ""
                        var idx = 1
                        while (!usedEntryNames.add("${prefix}_${idx}${suffix}".lowercase(Locale.ROOT))) {
                            idx++
                        }
                        entryName = "${prefix}_${idx}${suffix}"
                    }
                    zos.putNextEntry(ZipEntry(entryName))
                    Files.newInputStream(file.toPath(), LinkOption.NOFOLLOW_LINKS).use { input ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            zos.write(buffer, 0, read)
                        }
                    }
                    zos.closeEntry()
                }
            }
            val archive = File(shareDir, zipFile.nameWithoutExtension + ".zip")
            Files.move(zipFile.toPath(), archive.toPath()).toFile()
        }.onFailure { zipFile.delete() }.getOrNull()
    }

    fun shareZipArchive(context: Context, zipFile: File): Boolean {
        if (!zipFile.isFile) return false
        val authority = "${context.packageName}.fileprovider"
        val uri = runCatching { FileProvider.getUriForFile(context, authority, zipFile) }.getOrNull()
            ?: return false
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TITLE, zipFile.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, null).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(chooser) }.isSuccess
    }

    internal fun videoThumbnailSize(width: Int, height: Int, maxEdge: Int): Pair<Int, Int> {
        val longest = maxOf(width, height)
        if (longest <= maxEdge) return width to height
        return (width.toLong() * maxEdge / longest).toInt().coerceAtLeast(1) to
            (height.toLong() * maxEdge / longest).toInt().coerceAtLeast(1)
    }

    fun extractVideoFirstFrame(videoFile: File, targetJpg: File, maxEdge: Int = 720): Boolean {
        if (maxEdge <= 0) return false
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            retriever.setDataSource(videoFile.absolutePath)
            val bitmap = retriever.getScaledFrameAtTime(
                0L,
                android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                maxEdge,
                maxEdge
            ) ?: retriever.getFrameAtTime(0L)?.let { original ->
                val (width, height) = videoThumbnailSize(original.width, original.height, maxEdge)
                if (width == original.width && height == original.height) {
                    original
                } else {
                    try {
                        original.scale(width, height, filter = true)
                    } finally {
                        original.recycle()
                    }
                }
            } ?: return false
            try {
                targetJpg.parentFile?.mkdirs()
                val temp = File.createTempFile("vthumb-", ".part", targetJpg.parentFile)
                try {
                    temp.outputStream().use { out ->
                        bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 86, out)
                    }
                    if (temp.length() == 0L) return false
                    Files.move(
                        temp.toPath(),
                        targetJpg.toPath(),
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING
                    )
                    true
                } finally {
                    temp.delete()
                }
            } finally {
                bitmap.recycle()
            }
        } catch (_: Exception) {
            false
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun detectImageOrVideoExtension(file: File, fallbackExt: String = "jpg"): String {
        val header = ByteArray(16)
        val read = runCatching {
            file.inputStream().use { it.read(header) }
        }.getOrDefault(0)
        if (read >= 8 && header[0] == 0x89.toByte() && header[1] == 'P'.code.toByte() &&
            header[2] == 'N'.code.toByte() && header[3] == 'G'.code.toByte()
        ) return "png"
        if (read >= 3 && header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte() &&
            header[2] == 0xFF.toByte()
        ) return "jpg"
        if (read >= 6 && header[0] == 'G'.code.toByte() && header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() && header[3] == '8'.code.toByte()
        ) return "gif"
        if (read >= 12 && header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte() &&
            header[8] == 'W'.code.toByte() && header[9] == 'E'.code.toByte() &&
            header[10] == 'B'.code.toByte() && header[11] == 'P'.code.toByte()
        ) return "webp"
        if (read >= 12 && header[4] == 'f'.code.toByte() && header[5] == 't'.code.toByte() &&
            header[6] == 'y'.code.toByte() && header[7] == 'p'.code.toByte()
        ) {
            val brand = String(header, 8, 4, Charsets.US_ASCII)
            if (MP4_BRANDS.any { it.equals(brand, ignoreCase = true) }) {
                return "mp4"
            }
        }
        return fallbackExt
    }

    private val MP4_BRANDS = arrayOf(
        "isom", "msnv", "mp42", "mp41", "iso2", "iso3", "iso4", "iso5", "iso6",
        "avc1", "M4V ", "dash", "qt  "
    )

    fun formatFileSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }
}
