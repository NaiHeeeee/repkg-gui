package com.naihe.repkggui

import com.naihe.repkggui.core.MobileApiResponse
import com.naihe.repkggui.core.PackageAnalysisDto
import com.naihe.repkggui.core.PackFormatting
import com.naihe.repkggui.core.PackMediaItem
import com.naihe.repkggui.core.PackRetryInputs
import com.naihe.repkggui.core.StorageAccess
import com.naihe.repkggui.core.PackMediaReportDto
import com.naihe.repkggui.core.PackPackageReportDto
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PackCoordinatorTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun batchResultOmitsZeroByteLineWhenNothingCompleted() {
        val skipped = PackMediaReportDto(completed = 0, skipped = 2, inputBytes = 0L, outputBytes = 0L)
        assertEquals(
            "Completed 0 · Skipped 2 · Failed 0",
            PackFormatting.formatBatchResult("Completed 0 · Skipped 2 · Failed 0", skipped, "Cancelled")
        )

        val succeeded = PackMediaReportDto(
            completed = 1,
            skipped = 1,
            errors = listOf("bad.png: invalid"),
            cancelled = true,
            inputBytes = 2048L,
            outputBytes = 1024L
        )
        assertEquals(
            "Completed 1 · Skipped 1 · Failed 1 · Cancelled\n2.0 KiB → 1.0 KiB (50.0%)\nbad.png: invalid",
            PackFormatting.formatBatchResult("Completed 1 · Skipped 1 · Failed 1", succeeded, "Cancelled")
        )
    }

    @Test
    fun presetsAndUniqueOutputNamesBehaveDeterministically() {
        assertEquals("lossless", PackFormatting.presetFor(0, lz4 = true, noGif = false))
        assertEquals("raw", PackFormatting.presetFor(0, lz4 = false, noGif = false))
        assertEquals("rgb", PackFormatting.presetFor(1, lz4 = true, noGif = false))
        assertEquals("custom", PackFormatting.presetFor(8, lz4 = true, noGif = false))
        assertEquals(Triple(1, true, false), PackFormatting.applyPreset("rgb"))

        val dir = tempFolder.newFolder("out")
        val first = PackFormatting.resolveUniqueOutputFile(dir.absolutePath, "scene:1", "pkg")
        assertEquals("scene_1.pkg", first.name)
        first.writeText("exists")
        val second = PackFormatting.resolveUniqueOutputFile(dir.absolutePath, "scene:1", "pkg")
        assertEquals("scene_1_1.pkg", second.name)
    }

    @Test
    fun retrySnapshotRetainsCachedInputsUntilAllRetriesReleaseThem() {
        val stage = tempFolder.newFolder("pack-stage")
        val folder = java.io.File(stage, "unique").apply { mkdir() }
        val original = java.io.File(folder, "wallpaper.png").apply { writeText("payload") }
        val cached = PackMediaItem(original.absolutePath, original.name, original.length(), cached = true)
        val external = PackMediaItem("external.png", "external.png", 10)
        val queue = mutableListOf(cached, external)
        val retries = PackRetryInputs()
        val snapshot = retries.remember(1L, queue)
        queue.clear()
        retries.remember(2L, snapshot)
        assertEquals(listOf(cached, external), snapshot)
        assertEquals(emptyList<String>(), retries.deletable(snapshot))
        assertEquals(emptyList<String>(), retries.deletable(retries.remove(1L)))
        assertTrue(original.exists())
        val paths = retries.deletable(retries.remove(2L))
        assertEquals(listOf(original.absolutePath), paths)
        paths.forEach { StorageAccess.deletePackCache(java.io.File(it)) }
        assertFalse(original.exists())
        assertFalse(folder.exists())
        assertTrue(stage.exists())
    }

    @Test
    fun cancellationIsExplicitAndLegacyErrorsRemainErrors() {
        val cancelled = Json.decodeFromString<MobileApiResponse<PackPackageReportDto>>(
            """{"ok":false,"cancelled":true,"error":"stopped"}"""
        )
        val failed = Json.decodeFromString<MobileApiResponse<PackPackageReportDto>>(
            """{"ok":false,"error":"/cancel/file.png not found"}"""
        )
        assertTrue(cancelled.cancelled)
        assertFalse(failed.cancelled)
        assertEquals("/cancel/file.png not found", failed.error)
    }

    @Test
    fun packageReportDtoDeserializesRustSnakeCaseFields() {
        val json = """{"ok":true,"data":{"magic":"PKGM0019","entries":3,"payload_bytes":4096,"output_bytes":4200,"verified":true},"error":null}"""
        val codec = Json { ignoreUnknownKeys = true; encodeDefaults = true; isLenient = true }
        val parsed = codec.decodeFromString<MobileApiResponse<PackPackageReportDto>>(json)
        assertTrue(parsed.ok)
        assertEquals("PKGM0019", parsed.data?.magic)
        assertEquals(3, parsed.data?.entries)
        assertEquals(4096L, parsed.data?.payloadBytes)
        assertEquals(4200L, parsed.data?.outputBytes)
        assertEquals(true, parsed.data?.verified)
    }

    @Test
    fun packageAnalysisDtoDeserializesRustCamelCaseReport() {
        val json = """{"ok":true,"data":{"magic":"PKGV0005","totalEntries":2,"totalBytes":1024,"totalVramBytes":4194304,"hasSceneJson":true,"sizeByKind":[{"kind":"tex","count":1,"bytes":900}],"sizeByFolder":[{"folder":"materials","count":2,"bytes":1024}],"largestEntries":[{"index":0,"path":"materials/bg.tex","kind":"tex","size":900}],"textures":[{"index":0,"path":"materials/bg.tex","size":900,"width":1920,"height":1080,"textureWidth":2048,"textureHeight":2048,"format":"DXT5","isGif":false,"isVideo":false,"lz4":true,"mipmapCount":1,"imageCount":1,"frameCount":0,"estimatedVramBytes":4194304}],"dependencies":[{"source":"scene.json","sourceIndex":0,"target":"materials/bg.tex","resolved":true,"status":"resolved","targetIndex":0},{"source":"scene.json","sourceIndex":0,"target":"models/util/composelayer.json","resolved":false,"status":"builtin","targetIndex":null}],"resolvedDeps":1,"builtinDeps":1,"missingDeps":0,"unusedEntries":[{"index":1,"path":"materials/orphan.tex","kind":"tex","size":124}],"unusedBytes":124},"error":null}"""
        val codec = Json { ignoreUnknownKeys = true; encodeDefaults = true; isLenient = true }
        val parsed = codec.decodeFromString<MobileApiResponse<PackageAnalysisDto>>(json)
        assertTrue(parsed.ok)
        val report = requireNotNull(parsed.data)
        assertEquals(1920, report.textures.first().width)
        assertEquals("DXT5", report.textures.first().format)
        assertEquals(true, report.textures.first().lz4)
        assertEquals(4194304L, report.totalVramBytes)
        assertEquals("materials", report.sizeByFolder.first().folder)
        assertEquals("resolved", report.dependencies[0].effectiveStatus())
        assertEquals("builtin", report.dependencies[1].effectiveStatus())
        assertEquals(0, report.dependencies[0].sourceIndex)
        assertEquals(1, report.builtinDeps)
        assertEquals(1, report.unusedEntries.size)
        assertEquals(124L, report.unusedBytes)
    }
}
