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
    external fun mediaRange(fd: Int, version: String, index: Int): LongArray?

    @JvmStatic
    external fun resources(path: String, version: String, index: Int): ByteArray

    @JvmStatic
    external fun inspectPackage(path: String): String

    @JvmStatic
    external fun inspectTex(path: String): String

    @JvmStatic
    external fun extractPreviewToFile(pkgPath: String, entryName: String, outPath: String): Boolean

    @JvmStatic
    external fun renderPreviewToFile(
        inputPath: String,
        entryName: String?,
        maxEdge: Int,
        outBasePath: String
    ): String?

    @JvmStatic
    external fun extractFile(
        requestJson: String,
        tokenId: Long,
        callback: ProgressCallback?
    ): String

    @JvmStatic
    external fun cancelExtraction(tokenId: Long)

    @JvmStatic
    external fun inspectPackDirectory(path: String): String

    @JvmStatic
    external fun verifyPackage(path: String): String

    @JvmStatic
    external fun analyzePackage(path: String): String

    @JvmStatic
    external fun packMediaBatch(
        requestJson: String,
        tokenId: Long,
        callback: ProgressCallback?
    ): String

    @JvmStatic
    external fun packDirectory(
        requestJson: String,
        tokenId: Long,
        callback: ProgressCallback?
    ): String

    @JvmStatic
    external fun repackPackage(
        requestJson: String,
        tokenId: Long,
        callback: ProgressCallback?
    ): String

    @JvmStatic
    external fun unlinkRegularIfUnchanged(
        path: String,
        expectedDev: Long,
        expectedIno: Long,
        expectedSize: Long,
        expectedMtimeSec: Long,
        expectedMtimeNsec: Long
    ): Boolean

    fun inspectPackageParsed(path: String): MobileInspectResponse {
        val raw = inspectPackage(path)
        return runCatching {
            json.decodeFromString<MobileInspectResponse>(raw)
        }.getOrElse { err ->
            MobileInspectResponse(ok = false, inspection = null, error = err.message ?: "Parse error")
        }
    }

    fun inspectTexParsed(path: String): MobileTexInspectResponse {
        val raw = inspectTex(path)
        return runCatching {
            json.decodeFromString<MobileTexInspectResponse>(raw)
        }.getOrElse { err ->
            MobileTexInspectResponse(ok = false, inspection = null, error = err.message ?: "Parse error")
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

    fun inspectPackDirectoryParsed(path: String): MobileApiResponse<PackDirectoryInfoDto> =
        decodeApiResponse(inspectPackDirectory(path))

    fun verifyPackageParsed(path: String): MobileApiResponse<PackageVerificationDto> =
        decodeApiResponse(verifyPackage(path))

    fun analyzePackageParsed(path: String): MobileApiResponse<PackageAnalysisDto> =
        decodeApiResponse(analyzePackage(path))

    fun packMediaBatchParsed(
        request: MobilePackMediaRequest,
        tokenId: Long,
        callback: ProgressCallback?
    ): MobileApiResponse<PackMediaReportDto> {
        val reqJson = json.encodeToString(MobilePackMediaRequest.serializer(), request)
        return decodeApiResponse(packMediaBatch(reqJson, tokenId, callback))
    }

    fun packDirectoryParsed(
        request: MobilePackDirectoryRequest,
        tokenId: Long,
        callback: ProgressCallback?
    ): MobileApiResponse<PackPackageReportDto> {
        val reqJson = json.encodeToString(MobilePackDirectoryRequest.serializer(), request)
        return decodeApiResponse(packDirectory(reqJson, tokenId, callback))
    }

    fun repackPackageParsed(
        request: MobileRepackRequest,
        tokenId: Long,
        callback: ProgressCallback?
    ): MobileApiResponse<PackPackageReportDto> {
        val reqJson = json.encodeToString(MobileRepackRequest.serializer(), request)
        return decodeApiResponse(repackPackage(reqJson, tokenId, callback))
    }

    private inline fun <reified T> decodeApiResponse(raw: String): MobileApiResponse<T> =
        runCatching {
            json.decodeFromString<MobileApiResponse<T>>(raw)
        }.getOrElse { err ->
            MobileApiResponse(ok = false, data = null, error = err.message ?: "Parse error")
        }
}

@Serializable
data class ResourceSelection(val version: String, val indices: List<Int>, val mediaOnly: Boolean = false)

@Serializable
data class MobileExtractRequest(
    val selection: ResourceSelection? = null,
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
    @SerialName("embedded_preview_entry") val embeddedPreviewEntry: String? = null,
    @SerialName("preview_candidates") val previewCandidates: List<String> = emptyList()
)

@Serializable
data class WallpaperPreviewCandidate(
    val entry: String,
    val embedded: Boolean,
    val version: String? = null
)

internal fun PackageInspectionDto?.orderedPreviews(
    isMpkg: Boolean,
    sibling: WallpaperPreviewCandidate?
): List<WallpaperPreviewCandidate> {
    val embedded = this?.previewCandidates.orEmpty().map { WallpaperPreviewCandidate(it, embedded = true) }
    val preferEmbedded = isMpkg && embedded.firstOrNull()?.entry == this?.embeddedPreviewEntry
    return buildList {
        if (preferEmbedded && embedded.isNotEmpty()) add(embedded.first())
        if (sibling != null) add(sibling)
        addAll(if (preferEmbedded) embedded.drop(1) else embedded)
    }
}

@Serializable
data class MobileInspectResponse(
    val ok: Boolean,
    val inspection: PackageInspectionDto? = null,
    val error: String? = null
)

@Serializable
data class TexInspectionDto(
    val width: Int = 0,
    val height: Int = 0,
    @SerialName("texture_width") val textureWidth: Int = 0,
    @SerialName("texture_height") val textureHeight: Int = 0,
    val format: String = "",
    @SerialName("container_version") val containerVersion: String = "",
    @SerialName("is_gif") val isGif: Boolean = false,
    @SerialName("is_video") val isVideo: Boolean = false,
    @SerialName("mipmap_count") val mipmapCount: Int = 0,
    @SerialName("image_count") val imageCount: Int = 0,
    @SerialName("frame_count") val frameCount: Int = 0
)

@Serializable
data class MobileTexInspectResponse(
    val ok: Boolean,
    val inspection: TexInspectionDto? = null,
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

@Serializable
data class MobileApiResponse<T>(
    val ok: Boolean,
    val data: T? = null,
    val error: String? = null,
    val cancelled: Boolean = false
)

@Serializable
data class MobileTexOptionsDto(
    val format: Int = 0,
    val lz4: Boolean = true,
    val noGif: Boolean = false
)

@Serializable
data class MobilePackMediaRequest(
    val inputs: List<String>,
    val outputDir: String,
    val options: MobileTexOptionsDto,
    val conflict: String = "skip"
)

@Serializable
data class MobilePackDirectoryRequest(
    val inputDir: String,
    val outputPath: String,
    val format: String = "pkg"
)

@Serializable
data class MobileReplacementDto(
    val index: Int,
    val source: String,
    val encode: Boolean,
    val options: MobileTexOptionsDto = MobileTexOptionsDto()
)

@Serializable
data class MobileRepackRequest(
    val sourcePath: String,
    val version: String,
    val outputPath: String,
    val stagingDir: String? = null,
    val replacements: List<MobileReplacementDto>
)

@Serializable
data class PackDirectoryInfoDto(
    val fileCount: Int = 0,
    val totalBytes: Long = 0L,
    val hasSceneJson: Boolean = false,
    val hasProjectJson: Boolean = false
)

@Serializable
data class PackageVerificationDto(
    val magic: String = "",
    val entries: Int = 0,
    val bytes: Long = 0L,
    val sha256: String = ""
)

@Serializable
data class PackMediaReportDto(
    val completed: Int = 0,
    val skipped: Int = 0,
    val errors: List<String> = emptyList(),
    val cancelled: Boolean = false,
    val inputBytes: Long = 0L,
    val outputBytes: Long = 0L
)

@Serializable
data class PackPackageReportDto(
    val magic: String = "",
    val entries: Int = 0,
    @SerialName("payload_bytes") val payloadBytes: Long = 0L,
    @SerialName("output_bytes") val outputBytes: Long = 0L,
    val verified: Boolean = false
)

@Serializable
data class KindSizeBucketDto(
    val kind: String = "",
    val count: Int = 0,
    val bytes: Long = 0L
)

@Serializable
data class FolderSizeBucketDto(
    val folder: String = "",
    val count: Int = 0,
    val bytes: Long = 0L
)

@Serializable
data class AnalysisEntryRefDto(
    val index: Int = 0,
    val path: String = "",
    val kind: String = "",
    val size: Long = 0L
)

@Serializable
data class TextureResolutionInfoDto(
    val index: Int = 0,
    val path: String = "",
    val size: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val textureWidth: Int = 0,
    val textureHeight: Int = 0,
    val format: String = "",
    val isGif: Boolean = false,
    val isVideo: Boolean = false,
    val lz4: Boolean = false,
    val mipmapCount: Int = 0,
    val imageCount: Int = 0,
    val frameCount: Int = 0,
    val estimatedVramBytes: Long = 0L
)

@Serializable
data class AssetDependencyDto(
    val source: String = "",
    val sourceIndex: Int? = null,
    val target: String = "",
    val resolved: Boolean = false,
    val status: String = "",
    val targetIndex: Int? = null
) {
    fun effectiveStatus(): String = when (status) {
        "resolved", "builtin", "missing" -> status
        else -> if (resolved) "resolved" else "missing"
    }
}

@Serializable
data class PackageAnalysisDto(
    val magic: String = "",
    val totalEntries: Int = 0,
    val totalBytes: Long = 0L,
    val totalVramBytes: Long = 0L,
    val hasSceneJson: Boolean = false,
    val graphComplete: Boolean = hasSceneJson,
    val sizeByKind: List<KindSizeBucketDto> = emptyList(),
    val sizeByFolder: List<FolderSizeBucketDto> = emptyList(),
    val largestEntries: List<AnalysisEntryRefDto> = emptyList(),
    val textures: List<TextureResolutionInfoDto> = emptyList(),
    val dependencies: List<AssetDependencyDto> = emptyList(),
    val resolvedDeps: Int = 0,
    val builtinDeps: Int = 0,
    val missingDeps: Int = 0,
    val unusedEntries: List<AnalysisEntryRefDto> = emptyList(),
    val unusedBytes: Long = 0L
)
