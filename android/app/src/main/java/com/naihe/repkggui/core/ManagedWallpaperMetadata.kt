package com.naihe.repkggui.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.MessageDigest

internal object ManagedWallpaperMetadata {
    private val json = Json { ignoreUnknownKeys = true }
    @Serializable
    private data class Snapshot(val size: Long, val modified: Long, val project: WallpaperProjectJson)

    fun read(file: File): WallpaperProjectJson? = runCatching {
        val sidecar = sidecar(file)
        if (!Files.isRegularFile(sidecar.toPath(), NOFOLLOW_LINKS)) return null
        if (sidecar.length() > 4L * 1024 * 1024) return null
        val snapshot = json.decodeFromString<Snapshot>(sidecar.readText())
        snapshot.project.takeIf { snapshot.size == file.length() && snapshot.modified == file.lastModified() }
    }.getOrNull()

    fun write(file: File, project: WallpaperProjectJson) {
        val parent = file.parentFile!!
        val temporary = Files.createTempFile(parent.toPath(), ".repkg-metadata-", ".tmp")
        try {
            val snapshot = Snapshot(file.length(), file.lastModified(), project)
            FileOutputStream(temporary.toFile()).use { output ->
                output.write(json.encodeToString(Snapshot.serializer(), snapshot).toByteArray())
                output.fd.sync()
            }
            Files.move(temporary, sidecar(file).toPath(), ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    fun remove(file: File) {
        Files.deleteIfExists(sidecar(file).toPath())
    }

    internal fun sidecar(file: File): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(file.name.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(file.parentFile, ".repkg-metadata-$hash.json")
    }
}
