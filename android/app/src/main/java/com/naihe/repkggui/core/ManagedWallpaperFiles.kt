package com.naihe.repkggui.core

import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.attribute.BasicFileAttributes
import java.security.DigestInputStream
import java.security.MessageDigest

data class ManagedLibraryStats(val count: Int = 0, val bytes: Long = 0L)

internal data class ManagedFileResult(val completed: Int, val failed: Int)

internal class ImportFileSyncException(cause: IOException) : IOException(cause.message, cause)

internal enum class PackageImportOutcome {
    IMPORTED,
    DUPLICATE,
    UNSUPPORTED
}

internal class ImportDuplicateIndex internal constructor(
    private val root: File,
    private val filesBySize: MutableMap<Long, MutableList<File>>
) {
    private val fileHashes = HashMap<File, String>()
    private val filesByHash = HashMap<String, File>()

    fun findDuplicate(size: Long, sha256Hex: String): File? {
        filesByHash[sha256Hex]?.let { return it }
        val candidates = filesBySize[size] ?: return null
        for (candidate in candidates) {
            val hash = fileHashes.getOrPut(candidate) {
                ManagedWallpaperFiles.sha256Hex(root, candidate) ?: ""
            }
            if (hash.isNotEmpty()) {
                filesByHash[hash] = candidate
                if (hash == sha256Hex) return candidate
            }
        }
        return null
    }

    fun recordImported(file: File, size: Long, sha256Hex: String) {
        filesByHash[sha256Hex] = file
        fileHashes[file] = sha256Hex
        filesBySize.getOrPut(size) { mutableListOf() }.add(file)
    }
}

internal object ManagedWallpaperFiles {
    fun createDuplicateIndex(root: File): ImportDuplicateIndex {
        val grouped = HashMap<Long, MutableList<File>>()
        for (file in packages(root)) {
            val size = runCatching { Files.size(file.toPath()) }.getOrNull() ?: continue
            grouped.getOrPut(size) { mutableListOf() }.add(file)
        }
        return ImportDuplicateIndex(root, grouped)
    }

    internal fun sha256Hex(root: File, file: File): String? = runCatching {
        val safe = StorageAccess.containedRegularFile(root, file) ?: return null
        Files.newInputStream(safe.toPath(), NOFOLLOW_LINKS).use(::sha256Hex)
    }.getOrNull()

    private fun sha256Hex(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val digested = DigestInputStream(input, digest)
        val buffer = ByteArray(64 * 1024)
        while (digested.read(buffer) != -1) {
            // Streaming updates the SHA-256 digest.
        }
        return digest.digest().toHexStringLower()
    }

    fun directory(path: String, writable: Boolean = false): File {
        val root = File(path)
        require(root.isAbsolute) { "The directory path must be absolute" }
        val normalized = root.toPath().normalize()
        require(generateSequence(normalized) { it.parent }.none(Files::isSymbolicLink)) {
            "Symbolic links are not supported in managed directory paths"
        }
        val existing = generateSequence(normalized) { it.parent }.first { Files.exists(it, NOFOLLOW_LINKS) }
        require(Files.isDirectory(existing, NOFOLLOW_LINKS)) { "The path is not a directory" }
        if (writable) {
            require(Files.isReadable(existing) && Files.isWritable(existing)) { "The directory is inaccessible" }
        }
        return normalized.toFile()
    }

    fun stats(root: File): ManagedLibraryStats {
        val files = packages(root)
        return ManagedLibraryStats(files.size, files.sumOf(File::length))
    }

    fun clear(root: File): ManagedFileResult {
        val files = packages(root)
        val deleted = files.count { delete(root, it) }
        return ManagedFileResult(deleted, files.size - deleted)
    }

    fun delete(root: File, file: File): Boolean = runCatching {
        val safe = StorageAccess.containedRegularFile(root, file) ?: return false
        if (!StorageAccess.isSupportedLibraryFile(safe.name) || !Files.deleteIfExists(safe.toPath())) return false
        runCatching { ManagedWallpaperMetadata.remove(safe) }
        true
    }.getOrDefault(false)

    fun openImportSource(source: File): FileInputStream =
        Os.open(source.path, OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or
            OsConstants.O_NONBLOCK or OsConstants.O_CLOEXEC, 0).let { fd ->
            try {
                ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(fd))
            } finally {
                Os.close(fd)
            }
        }

    fun isExternalImportSource(source: File, managedRoot: File): Boolean {
        if (!source.isAbsolute || !StorageAccess.isSupportedLibraryFile(source.name)) return false
        val path = source.toPath()
        return path == path.normalize() &&
            !path.startsWith(managedRoot.toPath().normalize()) &&
            !source.canonicalFile.toPath().startsWith(managedRoot.canonicalFile.toPath())
    }

    fun deleteSourceFile(
        source: File,
        expected: StructStat
    ): Boolean = NativeRepkg.unlinkRegularIfUnchanged(
            path = source.path,
            expectedDev = expected.st_dev,
            expectedIno = expected.st_ino,
            expectedSize = expected.st_size,
            expectedMtimeSec = expected.st_mtime,
            expectedMtimeNsec = expected.st_mtim.tv_nsec
        )

    fun syncImportDestination(root: File, destination: File, duplicateHash: String?) {
        val safe = StorageAccess.containedRegularFile(root, destination)
            ?: throw IOException("Import destination is inaccessible")
        if (duplicateHash != null) {
            openImportSource(safe).use {
                if (sha256Hex(it) != duplicateHash) throw IOException("Duplicate import destination changed")
                it.fd.sync()
            }
        }
        syncDirectory(safe.parentFile!!)
    }

    internal fun syncDirectory(directory: File) {
        val parent = Os.open(directory.path, OsConstants.O_RDONLY or
            OsConstants.O_NONBLOCK or OsConstants.O_NOFOLLOW or OsConstants.O_CLOEXEC, 0)
        try {
            if (!OsConstants.S_ISDIR(Os.fstat(parent).st_mode)) {
                throw IOException("Import destination parent is not a directory")
            }
            Os.fsync(parent)
        } finally {
            Os.close(parent)
        }
    }

    fun preferredLibraryImportFileName(title: String?, fallbackFileName: String): String {
        val safeFallback = StorageAccess.sanitizeLocalFileName(fallbackFileName.trim())
        val ext = File(safeFallback).extension.lowercase()
        if (ext !in StorageAccess.SUPPORTED_LIBRARY_EXTENSIONS) {
            return safeFallback
        }
        val rawTitle = title?.trim().orEmpty()
        if (rawTitle.isEmpty()) return safeFallback
        val sanitizedTitle = StorageAccess.sanitizeLocalFileName(rawTitle)
        val withoutDupExt = if (sanitizedTitle.endsWith(".$ext", ignoreCase = true)) {
            sanitizedTitle.dropLast(ext.length + 1)
        } else {
            sanitizedTitle
        }
        val trimmed = withoutDupExt.trim('.', ' ', '_')
        val stem = truncateUtf8Bytes(trimmed, MAX_IMPORT_TITLE_STEM_UTF8_BYTES)
            .trimEnd('.', ' ', '_')
        return if (stem.isNotEmpty() && stem != "." && stem != "..") {
            "$stem.$ext"
        } else {
            safeFallback
        }
    }

    private fun truncateUtf8Bytes(value: String, maxBytes: Int): String {
        if (value.toByteArray(Charsets.UTF_8).size <= maxBytes) return value
        val out = StringBuilder()
        var usedBytes = 0
        var offset = 0
        while (offset < value.length) {
            val codePoint = value.codePointAt(offset)
            val charCount = Character.charCount(codePoint)
            val utf8Len = when {
                codePoint <= 0x7F -> 1
                codePoint <= 0x7FF -> 2
                codePoint <= 0xFFFF -> 3
                else -> 4
            }
            if (usedBytes + utf8Len > maxBytes) break
            out.appendCodePoint(codePoint)
            usedBytes += utf8Len
            offset += charCount
        }
        return out.toString()
    }

    private const val MAX_IMPORT_TITLE_STEM_UTF8_BYTES = 200

    fun importPackage(
        root: File,
        displayName: String?,
        duplicateIndex: ImportDuplicateIndex? = null,
        durableDirectory: Boolean = false,
        isCancelled: () -> Boolean = { false },
        onBytesCopied: (Long) -> Unit = {},
        onDestination: (File, String?) -> Unit = { _, _ -> },
        open: () -> InputStream
    ): PackageImportOutcome {
        val rawName = displayName?.trim() ?: return PackageImportOutcome.UNSUPPORTED
        if (!StorageAccess.isSupportedLibraryFile(rawName)) return PackageImportOutcome.UNSUPPORTED
        val name = StorageAccess.sanitizeLocalFileName(rawName)
        val index = duplicateIndex ?: createDuplicateIndex(root)
        val directory = directory(root.path, writable = true).toPath()
        if (durableDirectory) createDurableImportDirectory(directory.toFile()) else Files.createDirectories(directory)
        val temporary = Files.createTempFile(directory, ".repkg-", ".tmp")
        var published = false
        try {
            if (isCancelled()) throw CancellationException("Import cancelled")
            val digest = MessageDigest.getInstance("SHA-256")
            val copied = open().use { input ->
                DigestInputStream(input, digest).use { hashedInput ->
                    FileOutputStream(temporary.toFile()).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var totalCopied = 0L
                        while (true) {
                            if (isCancelled()) throw CancellationException("Import cancelled")
                            val read = hashedInput.read(buffer)
                            if (read < 0) break
                            if (read > 0) {
                                output.write(buffer, 0, read)
                                totalCopied += read
                                onBytesCopied(totalCopied)
                            }
                        }
                        if (isCancelled()) throw CancellationException("Import cancelled")
                        try {
                            output.fd.sync()
                        } catch (error: IOException) {
                            throw ImportFileSyncException(error)
                        }
                        totalCopied
                    }
                }
            }
            if (isCancelled()) throw CancellationException("Import cancelled")
            val sha256Hex = digest.digest().toHexStringLower()
            val duplicate = index.findDuplicate(copied, sha256Hex)
            if (duplicate != null) {
                onDestination(duplicate, sha256Hex)
                return PackageImportOutcome.DUPLICATE
            }
            val destination = resolveUniqueDestination(directory, name)
            if (isCancelled()) throw CancellationException("Import cancelled")
            val destinationFile = Files.move(temporary, destination, ATOMIC_MOVE).toFile()
            published = true
            index.recordImported(destinationFile, copied, sha256Hex)
            onDestination(destinationFile, null)
            return PackageImportOutcome.IMPORTED
        } finally {
            if (!published) Files.deleteIfExists(temporary)
        }
    }

    internal fun createDurableImportDirectory(directory: File, sync: (File) -> Unit = ::syncDirectory) {
        val requested = directory.toPath()
        val missing = generateSequence(requested) { it.parent }
            .takeWhile { !Files.exists(it, NOFOLLOW_LINKS) }.toList()
        val created = mutableListOf<java.nio.file.Path>()
        try {
            for (path in missing.asReversed()) {
                try {
                    Files.createDirectory(path)
                    created.add(path)
                } catch (error: java.nio.file.FileAlreadyExistsException) {
                    if (!Files.isDirectory(path, NOFOLLOW_LINKS)) throw error
                }
                sync(path.parent.toFile())
            }
        } catch (error: Exception) {
            created.asReversed().forEach { runCatching { Files.deleteIfExists(it) } }
            throw ImportFileSyncException(IOException(error))
        }
    }

    suspend fun migrate(source: File, target: File, switchDirectory: suspend () -> Unit): ManagedFileResult {
        val sourcePath = source.canonicalFile.toPath()
        val targetPath = target.canonicalFile.toPath()
        if (sourcePath == targetPath) return ManagedFileResult(0, 0)
        val targetInsideSource = targetPath.startsWith(sourcePath)
        val files = packages(source).filterNot { targetInsideSource && it.toPath().startsWith(targetPath) }
        val copies = mutableListOf<File>()
        val originals = mutableListOf<Pair<File, BasicFileAttributes>>()
        var switched = false
        try {
            for (file in files) {
                currentCoroutineContext().ensureActive()
                val safe = StorageAccess.containedRegularFile(source, file) ?: throw IOException(file.name)
                val before = attributes(safe)
                val copy = publish(target, safe.name, verify = true) {
                    Files.newInputStream(safe.toPath(), NOFOLLOW_LINKS)
                }
                copies += copy
                ManagedWallpaperMetadata.read(safe)?.let { ManagedWallpaperMetadata.write(copy, it) }
                check(unchanged(source, file, before)) { file.name }
                originals += file to before
            }
            currentCoroutineContext().ensureActive()
            return withContext(NonCancellable) {
                switchDirectory()
                switched = true
                val deleted = originals.count { (file, before) ->
                    unchanged(source, file, before) && delete(source, file)
                }
                ManagedFileResult(deleted, originals.size - deleted)
            }
        } catch (error: Exception) {
            if (!switched) copies.forEach { delete(target, it) }
            throw error
        }
    }

    private fun packages(root: File): List<File> {
        val safeRoot = runCatching { directory(root.path) }.getOrNull() ?: return emptyList()
        return StorageAccess.scanFilesRecursive(safeRoot, StorageAccess.SUPPORTED_LIBRARY_EXTENSIONS)
            .mapNotNull { StorageAccess.containedRegularFile(safeRoot, it) }
    }

    private fun attributes(file: File): BasicFileAttributes =
        Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)

    private fun unchanged(root: File, file: File, before: BasicFileAttributes): Boolean = runCatching {
        val safe = StorageAccess.containedRegularFile(root, file) ?: return false
        val now = attributes(safe)
        now.isRegularFile && now.fileKey() == before.fileKey() &&
            now.size() == before.size() && now.lastModifiedTime() == before.lastModifiedTime()
    }.getOrDefault(false)

    private fun publish(root: File, name: String, verify: Boolean = false, open: () -> InputStream): File {
        val directory = directory(root.path, writable = true).toPath()
        Files.createDirectories(directory)
        val temporary = Files.createTempFile(directory, ".repkg-", ".tmp")
        try {
            val digest = if (verify) MessageDigest.getInstance("SHA-256") else null
            val copied = open().use { input ->
                val source = if (digest == null) input else DigestInputStream(input, digest)
                Files.newOutputStream(temporary).use { output ->
                    source.copyTo(output, bufferSize = 64 * 1024)
                }
            }
            if (digest != null) {
                val expected = digest.digest()
                DigestInputStream(Files.newInputStream(temporary, NOFOLLOW_LINKS), digest).use { staged ->
                    val buffer = ByteArray(64 * 1024)
                    while (staged.read(buffer) != -1) {
                        // Reading the staged copy updates the digest.
                    }
                }
                check(copied == Files.size(temporary) && expected.contentEquals(digest.digest())) { name }
            }
            val destination = resolveUniqueDestination(directory, name)
            return Files.move(temporary, destination, ATOMIC_MOVE).toFile()
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun resolveUniqueDestination(directory: java.nio.file.Path, name: String): java.nio.file.Path {
        val extension = File(name).extension
        val stem = if (extension.isNotEmpty()) name.dropLast(extension.length + 1) else name
        return generateSequence(0) { it + 1 }
            .map {
                val candidateName = when {
                    it == 0 -> name
                    extension.isNotEmpty() -> "${stem}_$it.$extension"
                    else -> "${stem}_$it"
                }
                directory.resolve(candidateName)
            }
            .first { !Files.exists(it, NOFOLLOW_LINKS) }
    }
}

private fun ByteArray.toHexStringLower(): String {
    val chars = CharArray(size * 2)
    val digits = "0123456789abcdef"
    for (i in indices) {
        val v = this[i].toInt() and 0xFF
        chars[i * 2] = digits[v ushr 4]
        chars[i * 2 + 1] = digits[v and 0x0F]
    }
    return String(chars)
}
