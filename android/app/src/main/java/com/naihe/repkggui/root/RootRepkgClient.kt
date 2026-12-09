package com.naihe.repkggui.root

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.naihe.repkggui.core.NativeRepkg
import com.naihe.repkggui.core.StorageAccess
import com.naihe.repkggui.core.WallpaperPreviewCandidate
import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.ipc.RootService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.decodeFromStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class RootStatus {
    DISABLED,
    CHECKING,
    CONNECTED,
    DENIED_OR_UNAVAILABLE
}

object RootRepkgClient {
    private val mutex = Mutex()
    private var service: IRootRepkgService? = null
    private var activeConnection: ServiceConnection? = null

    private val _status = MutableStateFlow(RootStatus.DISABLED)
    val status: StateFlow<RootStatus> = _status.asStateFlow()

    suspend fun ensureConnected(context: Context): IRootRepkgService? = mutex.withLock {
        var attempted: ServiceConnection? = null
        try {
            withContext(Dispatchers.Main.immediate) {
                service?.takeIf { it.asBinder().isBinderAlive }?.let { return@withContext it }
                unbindCurrent()
                _status.value = RootStatus.CHECKING
                var connected = false
                try {
                    val hasRoot = withContext(Dispatchers.IO) {
                        runCatching {
                            Shell.getCachedShell()?.takeUnless { it.isRoot }?.close()
                            Shell.getShell().isRoot
                        }.getOrDefault(false)
                    }
                    if (!hasRoot) return@withContext null
                    val deferred = CompletableDeferred<IRootRepkgService?>()
                    val conn = object : ServiceConnection {
                        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                            if (activeConnection !== this) return
                            deferred.complete(binder?.let(IRootRepkgService.Stub::asInterface))
                        }

                        override fun onServiceDisconnected(name: ComponentName?) {
                            if (activeConnection !== this) return
                            deferred.complete(null)
                            unbindCurrent()
                            _status.value = RootStatus.DENIED_OR_UNAVAILABLE
                        }

                        override fun onBindingDied(name: ComponentName?) = onServiceDisconnected(name)
                        override fun onNullBinding(name: ComponentName?) = onServiceDisconnected(name)
                    }
                    attempted = conn
                    activeConnection = conn
                    RootService.bind(Intent(context.applicationContext, RootRepkgService::class.java), conn)
                    val candidate = withTimeoutOrNull(15_000L) { deferred.await() }
                    if (activeConnection !== conn || candidate == null || !candidate.asBinder().isBinderAlive) {
                        return@withContext null
                    }
                    service = candidate
                    _status.value = RootStatus.CONNECTED
                    connected = true
                    candidate
                } finally {
                    if (!connected) {
                        if (activeConnection === attempted) unbindCurrent()
                        _status.value = RootStatus.DENIED_OR_UNAVAILABLE
                    }
                }
            }
        } catch (error: CancellationException) {
            withContext(NonCancellable + Dispatchers.Main.immediate) {
                if (attempted != null && activeConnection === attempted) {
                    unbindCurrent()
                    _status.value = RootStatus.DENIED_OR_UNAVAILABLE
                }
            }
            throw error
        }
    }

    private fun unbindCurrent() {
        val connection = activeConnection
        activeConnection = null
        service = null
        connection?.let { runCatching { RootService.unbind(it) } }
    }

    suspend fun disconnect(context: Context) = mutex.withLock {
        withContext(NonCancellable + Dispatchers.Main.immediate) {
            unbindCurrent()
            runCatching { RootService.stop(Intent(context.applicationContext, RootRepkgService::class.java)) }
            _status.value = RootStatus.DISABLED
        }
    }

    internal fun cachePreview(context: Context, remote: IRootRepkgService, dto: RootWallpaperInspectDto): String? =
        dto.previewCandidates.firstNotNullOfOrNull { cachePreviewCandidate(context, remote, dto, it) }

    private fun cachePreviewCandidate(
        context: Context,
        remote: IRootRepkgService,
        dto: RootWallpaperInspectDto,
        candidate: WallpaperPreviewCandidate
    ): String? {
        val entry = candidate.entry
        val fallbackExt = entry.substringAfterLast('.', "jpg").lowercase(java.util.Locale.ROOT)
            .takeIf { it.matches(Regex("[a-z0-9]{2,5}")) && it != "tex" } ?: "jpg"
        val key = listOf("render-v3", dto.filePath, dto.lastModified, dto.fileSize, entry, candidate.embedded, candidate.version).joinToString("|")
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
            .joinToString("") { "%02x".format(it) }
        val directory = File(context.cacheDir, "wallpaper_thumbs").apply { mkdirs() }
        for (ext in listOf("jpg", "png", "gif", "webp")) {
            val existing = File(directory, "$digest.$ext")
            if (existing.isFile && existing.length() > 0) return existing.path
        }
        val descriptor = remote.openPreview(dto.filePath, entry, candidate.embedded) ?: return null
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
            val temp = File.createTempFile("thumb-", ".part", directory)
            try {
                temp.outputStream().use { StorageAccess.copyBounded(input, it, MAX_ROOT_PREVIEW_BYTES) }
                if (temp.length() == 0L) return@use null
                val detectedExt = StorageAccess.detectImageOrVideoExtension(temp, fallbackExt)
                if (detectedExt == "mp4") {
                    val jpgTarget = File(directory, "$digest.jpg")
                    if (StorageAccess.extractVideoFirstFrame(temp, jpgTarget)) jpgTarget.path else null
                } else {
                    val target = File(directory, "$digest.$detectedExt")
                    Files.move(
                        temp.toPath(),
                        target.toPath(),
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING
                    ).toFile().path
                }
            } finally {
                temp.delete()
            }
        }
    }
}

@OptIn(ExperimentalSerializationApi::class)
internal inline fun <reified T> ParcelFileDescriptor.decodeRootResponse(): T =
    ParcelFileDescriptor.AutoCloseInputStream(this).use { input ->
        NativeRepkg.json.decodeFromStream<T>(input).also { checkError() }
    }
