package com.naihe.repkggui.core

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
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
    private val seenHashes = HashSet<String>()

    fun isDuplicate(size: Long, sha256Hex: String): Boolean {
        if (sha256Hex in seenHashes) return true
        val candidates = filesBySize[size] ?: return false
        for (candidate in candidates) {
            val hash = fileHashes.getOrPut(candidate) {
                ManagedWallpaperFiles.sha256Hex(root, candidate) ?: ""
            }
            if (hash.isNotEmpty()) {
                seenHashes.add(hash)
                if (hash == sha256Hex) return true
            }
        }
        return false
    }

    fun recordImported(file: File, size: Long, sha256Hex: String) {
        seenHashes.add(sha256Hex)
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
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(Files.newInputStream(safe.toPath(), NOFOLLOW_LINKS), digest).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (input.read(buffer) != -1) {
                // Streaming updates the SHA-256 digest.
            }
        }
        digest.digest().toHexStringLower()
    }.getOrNull()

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
        StorageAccess.isSupportedLibraryFile(safe.name) && Files.deleteIfExists(safe.toPath())
    }.getOrDefault(false)

    fun importPackage(
        root: File,
        displayName: String?,
        duplicateIndex: ImportDuplicateIndex? = null,
        open: () -> InputStream
    ): PackageImportOutcome {
        val rawName = displayName?.trim() ?: return PackageImportOutcome.UNSUPPORTED
        if (!StorageAccess.isSupportedLibraryFile(rawName)) return PackageImportOutcome.UNSUPPORTED
        val name = StorageAccess.sanitizeLocalFileName(rawName)
        val index = duplicateIndex ?: createDuplicateIndex(root)
        val directory = directory(root.path, writable = true).toPath()
        Files.createDirectories(directory)
        val temporary = Files.createTempFile(directory, ".repkg-", ".tmp")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val copied = open().use { input ->
                DigestInputStream(input, digest).use { hashedInput ->
                    Files.newOutputStream(temporary).use { output ->
                        hashedInput.copyTo(output, bufferSize = 64 * 1024)
                    }
                }
            }
            val sha256Hex = digest.digest().toHexStringLower()
            if (index.isDuplicate(copied, sha256Hex)) {
                return PackageImportOutcome.DUPLICATE
            }
            val destination = resolveUniqueDestination(directory, name)
            val published = Files.move(temporary, destination, ATOMIC_MOVE).toFile()
            index.recordImported(published, copied, sha256Hex)
            return PackageImportOutcome.IMPORTED
        } finally {
            Files.deleteIfExists(temporary)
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
                copies += publish(target, safe.name, verify = true) {
                    Files.newInputStream(safe.toPath(), NOFOLLOW_LINKS)
                }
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
