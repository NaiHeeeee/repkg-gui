package com.naihe.repkggui

import com.naihe.repkggui.core.MobileApiResponse
import com.naihe.repkggui.core.PackFormatting
import com.naihe.repkggui.core.PackMediaReportDto
import com.naihe.repkggui.core.PackPackageReportDto
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
}
