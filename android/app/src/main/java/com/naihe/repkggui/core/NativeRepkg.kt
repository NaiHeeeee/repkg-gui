package com.naihe.repkggui.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.concurrent.atomic.AtomicLong

object NativeRepkg {
    init {
        System.loadLibrary("repkg_android")
    }

    private val tokenCounter = AtomicLong(1L)
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    fun nextTokenId(): Long = tokenCounter.getAndIncrement()

    interface ProgressCallback {
        fun onProgress(current: Int, total: Int, entryPath: String)
    }

    @JvmStatic
    external fun inspectPackage(path: String): String

    @JvmStatic
    external fun extractPreviewToFile(pkgPath: String, entryName: String, outPath: String): Boolean

    @JvmStatic
    external fun extractFile(
        requestJson: String,
        tokenId: Long,
        callback: ProgressCallback?
    ): String

    @JvmStatic
    external fun cancelExtraction(tokenId: Long)

    fun inspectPackageParsed(path: String): MobileInspectResponse {
        val raw = inspectPackage(path)
        return runCatching {
            json.decodeFromString<MobileInspectResponse>(raw)
        }.getOrElse { err ->
            MobileInspectResponse(ok = false, inspection = null, error = err.message ?: "Parse error")
        }
    }

    fun extractFileParsed(
        request: MobileExtractRequest,
        tokenId: Long,
        callback: ProgressCallback?
    ): MobileExtractResponse {
        val reqJson = json.encodeToString(MobileExtractRequest.serializer(), request)
        val raw = extractFile(reqJson, tokenId, callback)
        return runCatching {
            json.decodeFromString<MobileExtractResponse>(raw)
        }.getOrElse { err ->
            MobileExtractResponse(
                ok = false,
                cancelled = false,
                outputDir = request.outputDir,
                extractedFiles = emptyList(),
                skippedCount = 0,
                error = err.message ?: "Parse error"
            )
        }
    }
}

@Serializable
data class MobileExtractRequest(
    val inputPath: String,
    val outputDir: String,
    val stagingDir: String? = null,
    val filterMode: String = "all",
    val filterExts: List<String> = emptyList(),
    val noTexConvert: Boolean = false,
    val keepRawTex: Boolean = false,
    val writeTexJson: Boolean = false,
    val copyProjectFiles: Boolean = true,
    val createFolderPerWallpaper: Boolean = true,
    val useProjectName: Boolean = true,
    val ignoreDirStructure: Boolean = false,
    val overwriteFiles: Boolean = false,
    val fallbackFolderName: String? = null
)

@Serializable
data class MobileExtractResponse(
    val ok: Boolean,
    val cancelled: Boolean = false,
    val outputDir: String = "",
    val extractedFiles: List<String> = emptyList(),
    val skippedCount: Int = 0,
    val error: String? = null
)

@Serializable
data class PackageInspectionDto(
    val magic: String = "",
    @SerialName("entry_count") val entryCount: Int = 0,
    @SerialName("tex_count") val texCount: Int = 0,
    @SerialName("total_payload_bytes") val totalPayloadBytes: Long = 0L,
    @SerialName("has_embedded_project_json") val hasEmbeddedProjectJson: Boolean = false,
    @SerialName("embedded_project_json") val embeddedProjectJson: String? = null,
    @SerialName("embedded_preview_entry") val embeddedPreviewEntry: String? = null
)

@Serializable
data class MobileInspectResponse(
    val ok: Boolean,
    val inspection: PackageInspectionDto? = null,
    val error: String? = null
)

@Serializable
data class WallpaperProjectJson(
    val title: String? = null,
    val description: String? = null,
    val type: String? = null,
    val contentrating: String? = null,
    val preview: String? = null,
    val tags: List<String> = emptyList(),
    val file: String? = null
)
