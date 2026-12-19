package com.naihe.repkggui.root

import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.OsConstants
import android.system.Os
import com.naihe.repkggui.core.MobileExtractRequest
import com.naihe.repkggui.core.MobileExtractResponse
import com.naihe.repkggui.core.NativeRepkg
import com.naihe.repkggui.core.StorageAccess
import com.naihe.repkggui.core.WallpaperPreviewCandidate
import com.naihe.repkggui.core.WallpaperProjectJson
import com.naihe.repkggui.core.orderedPreviews
import com.topjohnwu.superuser.ipc.RootService
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.Locale

@Serializable
data class RootScannedFileDto(
    val path: String,
    val name: String,
    val size: Long,
    val lastModified: Long
)

@Serializable
data class RootWallpaperInspectDto(
    val ok: Boolean,
    val filePath: String = "",
    val fileName: String = "",
    val title: String = "",
    val description: String? = null,
    val type: String? = null,
    val contentRating: String = "Everyone",
    val tags: List<String> = emptyList(),
    val previewCandidates: List<WallpaperPreviewCandidate> = emptyList(),
    val fileSize: Long = 0L,
    val lastModified: Long = 0L,
    val entryCount: Int = 0,
    val texCount: Int = 0,
    val isMpkg: Boolean = false,
    val isTex: Boolean = false,
    val texWidth: Int? = null,
    val texHeight: Int? = null,
    val texFormat: String? = null,
    val texIsGif: Boolean = false,
    val texIsVideo: Boolean = false,
    val contentFingerprint: String? = null,
    val error: String? = null
)

/**
 * Runs inside an isolated root process managed by libsu (`Shell.FLAG_MOUNT_MASTER`).
 * Directly loads `librepkg_android.so` via JNI so `/data/user/0/io.wallpaperengine.weclient/...`
 * packages can be scanned, inspected, and extracted zero-copy without copying large `.mpkg` files.
 */
class RootRepkgService : RootService() {

    private val hostAppUid by lazy {
        @Suppress("DEPRECATION")
        packageManager.getApplicationInfo(packageName, 0).uid
    }

    private fun verifyCaller() {
        if (Binder.getCallingUid() != hostAppUid) throw SecurityException("Unexpected Root Binder caller")
    }

    private val binder = object : IRootRepkgService.Stub() {
        override fun scanDirectory(rootPath: String, extensionsCsv: String, maxDepth: Int): ParcelFileDescriptor {
            verifyCaller()
            val root = requireAbsolutePath(rootPath)
            require(root.canonicalFile == root) { "Symbolic link in scan path: $root" }
            check(root.isDirectory && root.canRead() && root.list() != null) { "Cannot scan $root" }
            val exts = extensionsCsv.split(',').map { it.trim().lowercase(Locale.ROOT) }
                .filter { it in StorageAccess.SUPPORTED_EXTRACT_EXTENSIONS }.toSet()
            val files = StorageAccess.scanFilesRecursive(root, exts, maxDepth.coerceIn(1, 12))
            return jsonPipe(NativeRepkg.json.encodeToString(files.map {
                RootScannedFileDto(it.absolutePath, it.name, it.length(), it.lastModified())
            }))
        }

        override fun inspectWallpaper(filePath: String): ParcelFileDescriptor {
            verifyCaller()
            val file = requireAbsolutePath(filePath)
            val dto = inspectWallpaperInternal(file)
            return jsonPipe(NativeRepkg.json.encodeToString(dto))
        }

        override fun openPreview(filePath: String, entry: String, embedded: Boolean): ParcelFileDescriptor? {
            verifyCaller()
            val file = requireAbsolutePath(filePath)
            if (!embedded) {
                require(validSiblingName(entry))
                return openRegular(File(file.parentFile, entry), MAX_ROOT_PREVIEW_BYTES)
            }
            require(entry.isNotBlank() && entry.length <= 4096)
            val staging = Files.createTempDirectory(File(ROOT_TEMP_DIR).toPath(), "repkg-preview-").toFile()
            val targetBase = File(staging, "preview")
            var renderedFile: File? = null
            try {
                val existed = openRegular(file, Long.MAX_VALUE) ?: return null
                return existed.use { pkg ->
                    val isStandaloneTex = entry == STANDALONE_TEX_PREVIEW_ENTRY &&
                        file.extension.equals("tex", ignoreCase = true)
                    val renderedPath = NativeRepkg.renderPreviewToFile(
                        inputPath = fdPath(pkg),
                        entryName = if (isStandaloneTex) null else entry,
                        maxEdge = 720,
                        outBasePath = targetBase.absolutePath
                    ) ?: return null
                    val rendered = File(renderedPath)
                    renderedFile = rendered
                    openRegular(rendered, MAX_ROOT_PREVIEW_BYTES)
                }
            } finally {
                renderedFile?.delete()
                targetBase.delete()
                staging.delete()
            }
        }

        override fun resources(filePath: String, version: String, index: Int): ParcelFileDescriptor {
            verifyCaller()
            val file = requireAbsolutePath(filePath)
            require(file.canonicalFile == file && file.extension.lowercase() in setOf("pkg", "mpkg"))
            return bytePipe(NativeRepkg.resources(file.path, version, index))
        }

        override fun openPackage(filePath: String): ParcelFileDescriptor? {
            verifyCaller()
            val file = requireAbsolutePath(filePath)
            require(file.canonicalFile == file) { "Symbolic link in package path: $file" }
            require(StorageAccess.isSupportedLibraryFile(file.name)) { "Unsupported package file: ${file.name}" }
            return openRegular(file, Long.MAX_VALUE)
        }

        override fun deletePackage(
            filePath: String,
            managedDirPath: String,
            expectedDev: Long,
            expectedIno: Long,
            expectedSize: Long,
            expectedMtimeSec: Long,
            expectedMtimeNsec: Long
        ): Boolean {
            verifyCaller()
            require(managedDirPath.isNotBlank()) { "Managed directory path is required" }
            val file = requireAbsolutePath(filePath)
            val managed = requireAbsolutePath(managedDirPath)
            require(StorageAccess.isSupportedLibraryFile(file.name)) { "Unsupported package file: ${file.name}" }
            val normFile = file.toPath().normalize()
            val normManaged = managed.toPath().normalize()
            require(!normFile.startsWith(normManaged)) { "Refusing to delete file inside managed directory" }
            val canonicalFile = file.canonicalFile.toPath()
            val canonicalManaged = managed.canonicalFile.toPath()
            require(!canonicalFile.startsWith(canonicalManaged)) { "Refusing to delete file inside managed directory" }
            return NativeRepkg.unlinkRegularIfUnchanged(
                path = file.path,
                expectedDev = expectedDev,
                expectedIno = expectedIno,
                expectedSize = expectedSize,
                expectedMtimeSec = expectedMtimeSec,
                expectedMtimeNsec = expectedMtimeNsec
            )
        }

        override fun extractFile(
            requestJson: String,
            batchId: Long,
            tokenId: Long,
            callback: IRootProgressCallback?
        ): ParcelFileDescriptor {
            verifyCaller()
            require(batchId > 0 && tokenId > 0)
            val request = NativeRepkg.json.decodeFromString<MobileExtractRequest>(requestJson)
            val input = requireAbsolutePath(request.inputPath)
            val output = requireAbsolutePath(request.outputDir)
            require(!StorageAccess.isRootProtectedPath(output.path)) { "Protected output directory: $output" }
            require(input.canonicalFile == input) { "Symbolic link in package path: $input" }
            val nativeCallback = callback?.let { cb ->
                object : NativeRepkg.ProgressCallback {
                    private var sentAt = -250L

                    override fun onProgress(current: Int, total: Int, entryPath: String) {
                        val now = SystemClock.elapsedRealtime()
                        if (current == total || now - sentAt >= 250L) {
                            sentAt = now
                            cb.onProgress(batchId, tokenId, current, total, entryPath)
                        }
                    }
                }
            }
            val response = runCatching {
                NativeRepkg.extractFileParsed(request.copy(stagingDir = ROOT_TEMP_DIR), tokenId, nativeCallback)
            }.getOrElse { error ->
                MobileExtractResponse(ok = false, error = error.message ?: "Root extraction error")
            }
            return jsonPipe(NativeRepkg.json.encodeToString(response))
        }

        override fun cancelExtraction(tokenId: Long) {
            verifyCaller()
            require(tokenId > 0)
            NativeRepkg.cancelExtraction(tokenId)
        }
    }

    override fun onBind(intent: Intent): IBinder = binder

    private fun inspectWallpaperInternal(file: File): RootWallpaperInspectDto {
        val handle = openRegular(file, Long.MAX_VALUE)
            ?: return RootWallpaperInspectDto(ok = false, filePath = file.absolutePath, error = "Unreadable")
        val isTex = file.extension.equals("tex", ignoreCase = true)
        if (isTex) {
            val (texResp, fingerprint, stat) = handle.use { descriptor ->
                val st = Os.fstat(descriptor.fileDescriptor)
                val resp = NativeRepkg.inspectTexParsed(fdPath(descriptor))
                val fp = runCatching {
                    StorageAccess.computeQuickContentFingerprint(FileInputStream(descriptor.fileDescriptor).channel)
                }.getOrNull()
                Triple(resp, fp, st)
            }
            check(texResp.ok) { texResp.error ?: "Could not inspect $file" }
            val tex = texResp.inspection
            return RootWallpaperInspectDto(
                ok = true,
                filePath = file.absolutePath,
                fileName = file.name,
                title = file.nameWithoutExtension,
                type = when {
                    tex?.isVideo == true -> "TEX (MP4)"
                    tex?.isGif == true -> "TEX (GIF)"
                    else -> "TEX"
                },
                contentRating = "Everyone",
                previewCandidates = listOf(WallpaperPreviewCandidate(STANDALONE_TEX_PREVIEW_ENTRY, embedded = true)),
                fileSize = stat.st_size,
                lastModified = stat.st_mtime * 1000L + stat.st_mtim.tv_nsec / 1_000_000L,
                entryCount = 1,
                texCount = 1,
                isMpkg = false,
                isTex = true,
                texWidth = tex?.width?.takeIf { it > 0 },
                texHeight = tex?.height?.takeIf { it > 0 },
                texFormat = tex?.format?.takeIf { it.isNotBlank() },
                texIsGif = tex?.isGif == true,
                texIsVideo = tex?.isVideo == true,
                contentFingerprint = fingerprint
            )
        }
        val (inspectResp, fingerprint, stat) = handle.use { descriptor ->
            val st = Os.fstat(descriptor.fileDescriptor)
            val resp = NativeRepkg.inspectPackageParsed(fdPath(descriptor))
            val fp = runCatching {
                StorageAccess.computeQuickContentFingerprint(FileInputStream(descriptor.fileDescriptor).channel)
            }.getOrNull()
            Triple(resp, fp, st)
        }
        check(inspectResp.ok) { inspectResp.error ?: "Could not inspect $file" }
        val inspection = inspectResp.inspection
        val isMpkg = file.extension.equals("mpkg", ignoreCase = true)

        val diskProjectText = openRegular(File(file.parentFile, "project.json"), MAX_PROJECT_BYTES)
            ?.let { descriptor ->
                ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { stream ->
                    val bytes = ByteArrayOutputStream()
                    StorageAccess.copyBounded(stream, bytes, MAX_PROJECT_BYTES)
                    bytes.toString(Charsets.UTF_8.name()).removePrefix("\uFEFF")
                }
            }

        val projectJsonText = if (isMpkg) {
            inspection?.embeddedProjectJson ?: diskProjectText
        } else {
            diskProjectText ?: inspection?.embeddedProjectJson
        }

        val project = projectJsonText?.let { text ->
            runCatching {
                NativeRepkg.json.decodeFromString<WallpaperProjectJson>(text)
            }.getOrNull()
        }

        val sibling = siblingPreview(file, project?.preview)?.let { (entry, version) ->
            WallpaperPreviewCandidate(entry, embedded = false, version = version)
        }

        return RootWallpaperInspectDto(
            ok = true,
            filePath = file.absolutePath,
            fileName = file.name,
            title = project?.title?.takeIf { it.isNotBlank() } ?: file.nameWithoutExtension,
            description = project?.description?.takeIf { it.isNotBlank() },
            type = project?.type?.takeIf { it.isNotBlank() },
            contentRating = project?.contentrating?.takeIf { it.isNotBlank() } ?: "Everyone",
            tags = project?.tags?.filter { it.isNotBlank() } ?: emptyList(),
            previewCandidates = inspection.orderedPreviews(isMpkg, sibling),
            fileSize = stat.st_size,
            lastModified = stat.st_mtime * 1000L + stat.st_mtim.tv_nsec / 1_000_000L,
            entryCount = inspection?.entryCount ?: 0,
            texCount = inspection?.texCount ?: 0,
            isMpkg = isMpkg,
            contentFingerprint = fingerprint
        )
    }

    private fun siblingPreview(file: File, declared: String?): Pair<String, String>? {
        val candidates = listOfNotNull(
            declared?.takeIf { validSiblingName(it) && !it.equals("project.json", ignoreCase = true) },
            "preview.jpg", "preview.png", "preview.gif", "preview.webp", "preview.jpeg"
        )
        for (entry in candidates) {
            openRegular(File(file.parentFile, entry), MAX_ROOT_PREVIEW_BYTES)?.use { descriptor ->
                val stat = Os.fstat(descriptor.fileDescriptor)
                if (stat.st_size > 0) return entry to (stat.st_mtime.toString() + "-" + stat.st_size)
            }
        }
        return null
    }

    private fun validSiblingName(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." && '/' !in name && '\\' !in name && '\u0000' !in name

    private fun fdPath(fd: ParcelFileDescriptor) = "/proc/self/fd/" + fd.fd

    private fun openRegular(file: File, limit: Long): ParcelFileDescriptor? {
        val absolute = requireAbsolutePath(file.path)
        val segments = absolute.path.split('/').filter(String::isNotEmpty)
        var directory = openDescriptor("/", directory = true)
        try {
            for (part in segments.dropLast(1)) {
                val next = openDescriptor(fdPath(directory) + "/" + part, directory = true)
                directory.close()
                directory = next
            }
            val descriptor = openDescriptor(fdPath(directory) + "/" + segments.last(), directory = false)
            try {
                val stat = Os.fstat(descriptor.fileDescriptor)
                if (OsConstants.S_ISREG(stat.st_mode) && stat.st_size in 0..limit) return descriptor
            } catch (error: Exception) {
                descriptor.close()
                throw error
            }
            descriptor.close()
            return null
        } catch (error: android.system.ErrnoException) {
            if (error.errno == OsConstants.ENOENT || error.errno == OsConstants.ELOOP ||
                error.errno == OsConstants.ENOTDIR) return null
            throw error
        } finally {
            directory.close()
        }
    }

    private fun openDescriptor(path: String, directory: Boolean): ParcelFileDescriptor {
        val access = if (directory) LINUX_O_PATH else OsConstants.O_RDONLY or OsConstants.O_NONBLOCK
        val flags = access or OsConstants.O_CLOEXEC or OsConstants.O_NOFOLLOW
        val fd = Os.open(path, flags, 0)
        return try {
            if (directory && !OsConstants.S_ISDIR(Os.fstat(fd).st_mode)) {
                throw android.system.ErrnoException("open", OsConstants.ENOTDIR)
            }
            ParcelFileDescriptor.dup(fd)
        } finally {
            Os.close(fd)
        }
    }

    private fun jsonPipe(json: String): ParcelFileDescriptor = bytePipe(json.toByteArray())

    private fun bytePipe(bytes: ByteArray): ParcelFileDescriptor {
        val (reader, writer) = ParcelFileDescriptor.createReliablePipe()
        try {
            pipeWriters.execute {
                try {
                    val output = FileOutputStream(writer.fileDescriptor)
                    output.write(bytes)
                    output.flush()
                    writer.close()
                } catch (error: IOException) {
                    runCatching { writer.closeWithError(error.message ?: "Root response write failed") }
                }
            }
        } catch (error: RuntimeException) {
            reader.close()
            writer.close()
            throw error
        }
        return reader
    }

    private companion object {
        // Android does not expose O_PATH through OsConstants. Directory search only needs execute permission.
        const val LINUX_O_PATH = 0x200000
        const val ROOT_TEMP_DIR = "/data/local/tmp"
        const val MAX_PROJECT_BYTES = 4L * 1024 * 1024
        const val STANDALONE_TEX_PREVIEW_ENTRY = "__tex__"
        val pipeWriters = Executors.newCachedThreadPool()
    }
}

internal const val MAX_ROOT_PREVIEW_BYTES = 64L * 1024 * 1024

internal fun requireAbsolutePath(value: String): File {
    require(value.length in 2..4096 && value.startsWith('/') &&
        value.split('/').none { it == "." || it == ".." } && '\u0000' !in value) {
        "Invalid absolute path"
    }
    val file = File(value).absoluteFile
    require(file.parentFile != null) { "Root path is not allowed" }
    return file
}
