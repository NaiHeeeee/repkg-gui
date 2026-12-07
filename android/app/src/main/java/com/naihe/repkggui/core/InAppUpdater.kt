package com.naihe.repkggui.core

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed interface UpdateDownloadState {
    data object Idle : UpdateDownloadState
    data class Downloading(
        val downloadedBytes: Long,
        val totalBytes: Long?,
        val verifying: Boolean = false
    ) : UpdateDownloadState
    data class Ready(val apkFile: File, val version: String, val sha256: String) : UpdateDownloadState
    data class Installing(val ready: Ready) : UpdateDownloadState
    data class PermissionRequired(val ready: Ready) : UpdateDownloadState
    data class Error(val reason: UpdateError, val retryInstall: Ready? = null) : UpdateDownloadState
}

enum class UpdateError { MISSING_CHECKSUM, HASH_MISMATCH, INVALID_PACKAGE, INVALID_SIZE, DOWNLOAD_FAILED, INSTALL_FAILED }

internal class UpdateException(val reason: UpdateError) : IOException(reason.name)

internal object InAppUpdater {
    private const val MAX_PACKAGE_SIZE = 256L * 1024 * 1024
    private val cacheMutex = Mutex()
    private val inUse = mutableSetOf<File>()

    fun cacheDirectory(context: Context): File =
        File(context.cacheDir.canonicalFile, "apk_updates").also { directory ->
            if ((!directory.isDirectory && !directory.mkdir()) || directory.canonicalFile != directory) {
                throw UpdateException(UpdateError.INVALID_PACKAGE)
            }
        }

    suspend fun download(
        context: Context,
        release: UpdateChecker.CheckResult.UpdateAvailable,
        onProgress: (UpdateDownloadState.Downloading) -> Unit
    ): UpdateDownloadState.Ready = coroutineScope {
        suspendCancellableCoroutine { continuation ->
            val connection = AtomicReference<HttpURLConnection?>(null)
            val worker = launch(Dispatchers.IO) {
                try {
                    val result = cacheMutex.withLock {
                        downloadToCache(
                            cacheDirectory(context), release, onProgress,
                            checkCancelled = { coroutineContext.ensureActive() },
                            onConnection = {
                                connection.set(it)
                                coroutineContext.ensureActive()
                            }
                        )
                    }
                    continuation.resume(result)
                } catch (cancelled: CancellationException) {
                    continuation.cancel(cancelled)
                } catch (error: Exception) {
                    continuation.resumeWithException(error)
                }
            }
            continuation.invokeOnCancellation {
                worker.cancel()
                connection.get()?.let { active ->
                    Dispatchers.IO.dispatch(EmptyCoroutineContext, Runnable { active.disconnect() })
                }
            }
        }
    }

    private fun downloadToCache(
        directory: File,
        release: UpdateChecker.CheckResult.UpdateAvailable,
        onProgress: (UpdateDownloadState.Downloading) -> Unit,
        checkCancelled: () -> Unit,
        onConnection: (HttpURLConnection) -> Unit
    ): UpdateDownloadState.Ready {
        val expected = release.sha256?.let(UpdateProtocol::normalizeSha256)
            ?: throw UpdateException(UpdateError.MISSING_CHECKSUM)
        val name = release.assetName ?: throw UpdateException(UpdateError.INVALID_PACKAGE)
        val url = release.downloadUrl ?: throw UpdateException(UpdateError.INVALID_PACKAGE)
        if (!name.endsWith(".apk", ignoreCase = true) || !UpdateProtocol.isReleaseAssetUrl(url, release.tag, name)) {
            throw UpdateException(UpdateError.INVALID_PACKAGE)
        }

        val destination = cachedApk(directory, release.tag, name, expected)
        val ready = UpdateDownloadState.Ready(destination, release.version, expected)
        val size = release.assetSize.takeIf { it > 0 }
        checkSize(size ?: 0, null)
        if (destination.exists()) {
            onProgress(UpdateDownloadState.Downloading(0, size, verifying = true))
            val verified = try {
                isVerified(directory, destination, expected, size, checkCancelled)
            } catch (_: IOException) {
                false
            }
            if (verified) {
                cleanCache(directory, destination)
                return ready
            }
            if (destination in inUse) throw UpdateException(UpdateError.INVALID_PACKAGE)
            Files.delete(destination.toPath())
        }

        val part = File.createTempFile("update-", ".part", directory)
        try {
            checkCancelled()
            val connection = UpdateProtocol.open(url, onConnection = onConnection)
            try {
                if (connection.responseCode !in 200..299) throw IOException("GitHub download failed")
                checkCancelled()
                val contentLength = connection.contentLengthLong.takeIf { it >= 0 }
                if (contentLength != null) checkCompleteSize(contentLength, size)
                val total = size ?: contentLength
                var lastProgress = SystemClock.elapsedRealtime()
                onProgress(UpdateDownloadState.Downloading(0, total))
                connection.inputStream.use { input ->
                    part.outputStream().use { output ->
                        val (downloaded, actualHash) = copyPackage(input, output, total, checkCancelled) { bytes ->
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastProgress >= 100) {
                                onProgress(UpdateDownloadState.Downloading(bytes, total))
                                lastProgress = now
                            }
                        }
                        onProgress(UpdateDownloadState.Downloading(downloaded, total, verifying = true))
                        if (actualHash != expected) throw UpdateException(UpdateError.HASH_MISMATCH)
                        output.fd.sync()
                    }
                }
            } finally {
                connection.disconnect()
            }
            checkCancelled()
            Files.move(part.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            cleanCache(directory, destination)
            return ready
        } finally {
            part.delete()
        }
    }

    internal fun cachedApk(directory: File, tag: String, name: String, expected: String): File =
        File(directory, "${tag}_${expected.take(12)}_$name")

    internal fun copyPackage(
        input: InputStream,
        output: OutputStream,
        expectedSize: Long?,
        checkCancelled: () -> Unit = {},
        onChunk: (Long) -> Unit = {}
    ): Pair<Long, String> {
        val buffer = ByteArray(64 * 1024)
        val hash = MessageDigest.getInstance("SHA-256")
        var downloaded = 0L
        while (true) {
            checkCancelled()
            val read = input.read(buffer)
            if (read == -1) break
            checkCancelled()
            val next = downloaded + read
            checkSize(next, expectedSize)
            output.write(buffer, 0, read)
            hash.update(buffer, 0, read)
            downloaded = next
            onChunk(downloaded)
        }
        checkCompleteSize(downloaded, expectedSize)
        return downloaded to hash.digest().toHex()
    }

    private fun checkSize(bytes: Long, expected: Long?) {
        if (bytes > minOf(expected ?: MAX_PACKAGE_SIZE, MAX_PACKAGE_SIZE)) {
            throw UpdateException(UpdateError.INVALID_SIZE)
        }
    }

    private fun checkCompleteSize(bytes: Long, expected: Long?) {
        checkSize(bytes, expected)
        if (expected != null && bytes != expected) throw UpdateException(UpdateError.INVALID_SIZE)
    }

    suspend fun handOff(
        ready: UpdateDownloadState.Ready,
        prepare: suspend () -> (() -> Unit)
    ): UpdateDownloadState = cacheMutex.withLock {
        val launch = try {
            prepare()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: UpdateException) {
            return@withLock UpdateDownloadState.Error(error.reason)
        } catch (_: IOException) {
            return@withLock UpdateDownloadState.Error(UpdateError.INVALID_PACKAGE)
        } catch (_: IllegalArgumentException) {
            return@withLock UpdateDownloadState.Error(UpdateError.INVALID_PACKAGE)
        } catch (_: SecurityException) {
            return@withLock UpdateDownloadState.Error(UpdateError.INVALID_PACKAGE)
        }
        try {
            launch()
            // The package installer may open the content URI after startActivity returns.
            inUse.add(ready.apkFile)
            ready
        } catch (_: RuntimeException) {
            UpdateDownloadState.Error(UpdateError.INSTALL_FAILED, ready)
        }
    }

    private fun cleanCache(directory: File, keep: File) {
        directory.listFiles()?.forEach { file ->
            if (file != keep && file !in inUse && (file.extension.equals("apk", ignoreCase = true) || file.extension == "part")) {
                file.delete()
            }
        }
    }

    fun verifyForInstall(directory: File, ready: UpdateDownloadState.Ready, checkCancelled: () -> Unit = {}) {
        if (!ready.apkFile.isFile) throw UpdateException(UpdateError.INVALID_PACKAGE)
        if (!isVerified(directory, ready.apkFile, ready.sha256, checkCancelled = checkCancelled)) {
            throw UpdateException(UpdateError.HASH_MISMATCH)
        }
    }

    fun isVerified(
        directory: File,
        apk: File,
        expected: String,
        expectedSize: Long? = null,
        checkCancelled: () -> Unit = {}
    ): Boolean {
        if (apk.parentFile != directory || apk.canonicalFile != apk || !apk.isFile ||
            !apk.extension.equals("apk", ignoreCase = true) || UpdateProtocol.normalizeSha256(expected) != expected
        ) return false
        val digest = MessageDigest.getInstance("SHA-256")
        apk.inputStream().use { input ->
            checkCompleteSize(input.channel.size(), expectedSize)
            val limit = minOf(expectedSize ?: MAX_PACKAGE_SIZE, MAX_PACKAGE_SIZE)
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                checkCancelled()
                val length = minOf(limit - total + 1, buffer.size.toLong()).toInt()
                val read = input.read(buffer, 0, length)
                if (read == -1) break
                total += read
                checkSize(total, expectedSize)
                digest.update(buffer, 0, read)
            }
            checkCompleteSize(total, expectedSize)
        }
        return digest.digest().toHex() == expected
    }

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
}
