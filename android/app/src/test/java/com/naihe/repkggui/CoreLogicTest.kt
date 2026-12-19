package com.naihe.repkggui

import android.os.Environment
import com.naihe.repkggui.core.AgeRatingFilter
import com.naihe.repkggui.core.AppLanguage
import com.naihe.repkggui.core.AppSettings
import com.naihe.repkggui.core.ExtractFilterMode
import com.naihe.repkggui.core.ExtractedRecordAvailability
import com.naihe.repkggui.core.ExtractedWallpaperRecord
import com.naihe.repkggui.core.ExtractedTexOutput
import com.naihe.repkggui.core.ExtractedWallpaperStore
import com.naihe.repkggui.core.LibrarySortMode
import com.naihe.repkggui.core.ManagedLibraryStats
import com.naihe.repkggui.core.ManagedWallpaperFiles
import com.naihe.repkggui.core.PackageImportOutcome
import com.naihe.repkggui.core.SortDirection
import com.naihe.repkggui.core.StorageAccess
import com.naihe.repkggui.core.ThemeMode
import com.naihe.repkggui.core.UpdateChecker
import com.naihe.repkggui.core.WallpaperItem
import com.naihe.repkggui.core.WallpaperRepository
import com.naihe.repkggui.core.normalizeScanDirectories
import com.naihe.repkggui.root.requireAbsolutePath
import com.naihe.repkggui.service.ExtractionCoordinator
import com.naihe.repkggui.service.ExtractionJobItem
import com.naihe.repkggui.ui.MainViewModel
import com.naihe.repkggui.ui.components.SETTINGS_BACK_MAX_REVEAL_FRACTION
import com.naihe.repkggui.ui.components.computeBackgroundDepthScale
import com.naihe.repkggui.ui.components.computeDetailScrimAlpha
import com.naihe.repkggui.ui.components.computeDetachedCornerRadiusPx
import com.naihe.repkggui.ui.components.computeDialogBackTransform
import com.naihe.repkggui.ui.components.computePredictiveBackTransform
import com.naihe.repkggui.ui.components.computeSettingsSlideRevealProgress
import com.naihe.repkggui.ui.components.computeTabBackTransform
import com.naihe.repkggui.ui.components.easePredictiveBackProgress
import com.naihe.repkggui.ui.components.predictiveBackEdgeOutlineAlpha
import com.naihe.repkggui.ui.components.resolveDisplayCornerRadiusPx
import com.naihe.repkggui.ui.library.WallpaperDetailSession
import com.naihe.repkggui.ui.library.markDetailSessionClosing
import com.naihe.repkggui.ui.library.openOrReopenDetailSession
import com.naihe.repkggui.ui.library.removeDetailSession
import com.naihe.repkggui.ui.theme.Hct
import com.naihe.repkggui.ui.theme.ThemeColorPresets
import com.naihe.repkggui.ui.theme.adaptDynamicColorScheme
import com.naihe.repkggui.ui.theme.buildSeedColorScheme
import com.naihe.repkggui.ui.theme.contrastRatio
import com.naihe.repkggui.ui.theme.findThemeColorPreset
import com.naihe.repkggui.ui.theme.formatHexRgb
import com.naihe.repkggui.ui.theme.hsvToColor
import com.naihe.repkggui.ui.theme.parseHexColorOrNull
import com.naihe.repkggui.ui.theme.relativeLuminance
import com.naihe.repkggui.ui.theme.resolveThemeColorScheme
import com.naihe.repkggui.ui.theme.rgbToHsv
import androidx.activity.BackEventCompat
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.zip.ZipFile
import kotlin.io.path.createTempDirectory

class CoreLogicTest {

    @Test
    fun managedStatsAndClearIncludeOnlyRegularPackagesInsideDirectory() {
        val root = createTempDirectory().toFile()
        try {
            val managed = File(root, "managed").apply { mkdir() }
            val nested = File(managed, "nested").apply { mkdir() }
            val first = File(managed, "one.PKG").apply { writeText("123") }
            val second = File(nested, "two.mpkg").apply { writeText("45678") }
            val notes = File(managed, "notes.txt").apply { writeText("keep") }
            val outside = File(root, "outside.pkg").apply { writeText("outside") }
            File(managed, "folder.pkg").mkdir()

            assertEquals(ManagedLibraryStats(2, 3L + 5L), ManagedWallpaperFiles.stats(managed))
            assertFalse(ManagedWallpaperFiles.delete(managed, outside))
            assertEquals(2, ManagedWallpaperFiles.clear(managed).completed)
            assertEquals(ManagedLibraryStats(), ManagedWallpaperFiles.stats(managed))
            assertFalse(first.exists())
            assertFalse(second.exists())
            assertEquals("keep", notes.readText())
            assertEquals("outside", outside.readText())
            assertTrue(File(managed, "folder.pkg").isDirectory)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun managedOperationsSkipSourceSymlinksAndPreserveDestinationSymlink() = runBlocking {
        val root = createTempDirectory().toFile()
        val source = File(root, "source").apply { mkdir() }
        val target = File(root, "target").apply { mkdir() }
        val outside = File(root, "outside.pkg").apply { writeText("outside") }
        val sourceLink = File(source, "linked.pkg").toPath()
        val targetLink = File(target, "one.pkg").toPath()
        val linkedDirectory = File(source, "linked-folder").toPath()
        try {
            Files.createSymbolicLink(sourceLink, outside.toPath())
            Files.createSymbolicLink(targetLink, File(root, "missing.pkg").toPath())
            Files.createSymbolicLink(linkedDirectory, target.toPath())
            val regular = File(source, "one.pkg").apply { writeText("one") }

            assertEquals(ManagedLibraryStats(1, 3L), ManagedWallpaperFiles.stats(source))
            assertFalse(ManagedWallpaperFiles.delete(source, sourceLink.toFile()))
            assertThrows(IllegalArgumentException::class.java) {
                ManagedWallpaperFiles.directory(linkedDirectory.toString(), writable = true)
            }
            assertEquals(1, ManagedWallpaperFiles.migrate(source, target) {}.completed)
            assertFalse(regular.exists())
            assertEquals("one", File(target, "one_1.pkg").readText())
            assertEquals(0, ManagedWallpaperFiles.clear(source).completed)
            assertTrue(Files.isSymbolicLink(sourceLink))
            assertTrue(Files.isSymbolicLink(targetLink))
            assertTrue(Files.isSymbolicLink(linkedDirectory))
            assertEquals("outside", outside.readText())
        } finally {
            Files.deleteIfExists(linkedDirectory)
            Files.deleteIfExists(targetLink)
            Files.deleteIfExists(sourceLink)
            root.deleteRecursively()
        }
    }

    @Test
    fun managedMigrationVerifiesCopiesBeforeSwitchAndDoesNotOverwrite() = runBlocking {
        val root = createTempDirectory().toFile()
        try {
            val source = File(root, "source").apply { mkdir() }
            val target = File(root, "target").apply { mkdir() }
            val original = File(source, "scene.mpkg").apply { writeText("original") }
            val existing = File(target, "scene.mpkg").apply { writeText("existing") }
            val intended = File(target, "scene_1.mpkg")
            var switches = 0

            val moved = ManagedWallpaperFiles.migrate(source, target) {
                assertEquals("original", original.readText())
                assertEquals("original", intended.readText())
                switches++
            }

            assertEquals(1, switches)
            assertEquals(1, moved.completed)
            assertEquals(0, moved.failed)
            assertFalse(original.exists())
            assertEquals("existing", existing.readText())
            assertEquals("original", intended.readText())
            assertEquals(setOf(existing.name, intended.name), target.list()!!.asList().toSet())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun managedMigrationPreservesOriginalsWhenSwitchFails() {
        val root = createTempDirectory().toFile()
        try {
            val source = File(root, "source").apply { mkdir() }
            val target = File(root, "target").apply { mkdir() }
            val original = File(source, "scene.pkg").apply { writeText("original") }
            val copied = File(target, "scene.pkg")

            assertThrows(IOException::class.java) {
                runBlocking {
                    ManagedWallpaperFiles.migrate(source, target) {
                        assertEquals("original", copied.readText())
                        throw IOException("Settings could not be updated")
                    }
                }
            }

            assertEquals("original", original.readText())
            assertFalse(copied.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun managedMigrationToSameDirectoryDoesNotCopyDeleteOrSwitch() = runBlocking {
        val source = createTempDirectory().toFile()
        try {
            val original = File(source, "scene.pkg").apply { writeText("original") }
            var switched = false

            val result = ManagedWallpaperFiles.migrate(source, File(source, ".")) { switched = true }

            assertFalse(switched)
            assertEquals(0, result.completed)
            assertEquals(0, result.failed)
            assertEquals(listOf(original.name), source.list()!!.asList())
            assertEquals("original", original.readText())
        } finally {
            source.deleteRecursively()
        }
    }

    @Test
    fun managedImportFiltersExtensionsAndDiscardsInterruptedCopy() {
        val root = createTempDirectory().toFile()
        try {
            for (name in listOf(null, "", "wallpaper", "wallpaper.pkg.exe", "notes.txt")) {
                assertEquals(
                    PackageImportOutcome.UNSUPPORTED,
                    ManagedWallpaperFiles.importPackage(root, name) {
                        error("An unsupported file must not be opened")
                    }
                )
            }
            assertEquals(
                PackageImportOutcome.IMPORTED,
                ManagedWallpaperFiles.importPackage(root, "one.PKG") { "one".byteInputStream() }
            )
            assertEquals(
                PackageImportOutcome.IMPORTED,
                ManagedWallpaperFiles.importPackage(root, "two.mpkg") { "two".byteInputStream() }
            )
            assertEquals(
                PackageImportOutcome.IMPORTED,
                ManagedWallpaperFiles.importPackage(root, "three.tex") { "three".byteInputStream() }
            )
            assertThrows(IOException::class.java) {
                ManagedWallpaperFiles.importPackage(root, "interrupted.pkg") {
                    object : InputStream() {
                        private var reads = 0

                        override fun read(): Int = throw IOException("interrupted")

                        override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                            if (reads++ > 0) throw IOException("interrupted")
                            bytes[offset] = 1
                            return 1
                        }
                    }
                }
            }
            assertEquals(setOf("one.PKG", "two.mpkg", "three.tex"), root.list()!!.asList().toSet())
            assertEquals("one", File(root, "one.PKG").readText())
            assertEquals("two", File(root, "two.mpkg").readText())
            assertEquals("three", File(root, "three.tex").readText())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun managedImportSkipsDuplicatePackagesAcrossDirectoryAndBatch() {
        val root = createTempDirectory().toFile()
        try {
            File(root, "existing.pkg").writeText("payload-alpha")
            val index = ManagedWallpaperFiles.createDuplicateIndex(root)

            // Same content under a different name must be detected as duplicate
            assertEquals(
                PackageImportOutcome.DUPLICATE,
                ManagedWallpaperFiles.importPackage(root, "renamed_copy.pkg", index) {
                    "payload-alpha".byteInputStream()
                }
            )
            // First copy in batch imports; second identical copy in same batch is skipped
            assertEquals(
                PackageImportOutcome.IMPORTED,
                ManagedWallpaperFiles.importPackage(root, "batch_a.mpkg", index) {
                    "payload-beta".byteInputStream()
                }
            )
            assertEquals(
                PackageImportOutcome.DUPLICATE,
                ManagedWallpaperFiles.importPackage(root, "batch_b.mpkg", index) {
                    "payload-beta".byteInputStream()
                }
            )
            // Same byte size as "payload-beta" (12 bytes) but different bytes must import
            assertEquals(
                PackageImportOutcome.IMPORTED,
                ManagedWallpaperFiles.importPackage(root, "same_size.mpkg", index) {
                    "payload-gamm".byteInputStream()
                }
            )
            // Same filename as existing.pkg with different content must import with suffix
            assertEquals(
                PackageImportOutcome.IMPORTED,
                ManagedWallpaperFiles.importPackage(root, "existing.pkg", index) {
                    "updated-content".byteInputStream()
                }
            )

            assertEquals(
                setOf("existing.pkg", "existing_1.pkg", "batch_a.mpkg", "same_size.mpkg"),
                root.list()!!.asList().toSet()
            )
            assertEquals("payload-alpha", File(root, "existing.pkg").readText())
            assertEquals("updated-content", File(root, "existing_1.pkg").readText())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun preferredLibraryImportFileNameUsesSanitizedTitleAndPreservesExtension() {
        assertEquals(
            "亚托莉 4K.mpkg",
            ManagedWallpaperFiles.preferredLibraryImportFileName("亚托莉 4K", "3326873240.mpkg")
        )
        assertEquals(
            "Night_City_4K.pkg",
            ManagedWallpaperFiles.preferredLibraryImportFileName("Night:City/4K?", "scene.PKG")
        )
        assertEquals(
            "Demo.mpkg",
            ManagedWallpaperFiles.preferredLibraryImportFileName("Demo.mpkg", "12345.mpkg")
        )
        assertEquals(
            "fallback.mpkg",
            ManagedWallpaperFiles.preferredLibraryImportFileName("   ", "fallback.mpkg")
        )
        assertEquals(
            "fallback.pkg",
            ManagedWallpaperFiles.preferredLibraryImportFileName("...", "fallback.pkg")
        )
        assertEquals(
            "fallback.pkg",
            ManagedWallpaperFiles.preferredLibraryImportFileName("???///", "fallback.pkg")
        )

        val longAscii = "A".repeat(260)
        val longAsciiResult = ManagedWallpaperFiles.preferredLibraryImportFileName(longAscii, "99.mpkg")
        assertTrue(longAsciiResult.endsWith(".mpkg"))
        assertTrue(longAsciiResult.toByteArray(Charsets.UTF_8).size <= 205)

        val longCjk = "星".repeat(100) // 300 UTF-8 bytes
        val longCjkResult = ManagedWallpaperFiles.preferredLibraryImportFileName(longCjk, "99.mpkg")
        assertTrue(longCjkResult.endsWith(".mpkg"))
        assertTrue(longCjkResult.toByteArray(Charsets.UTF_8).size <= 205)

        val emojiTitle = "A".repeat(198) + "🌸🌸"
        val emojiResult = ManagedWallpaperFiles.preferredLibraryImportFileName(emojiTitle, "99.mpkg")
        assertTrue(emojiResult.endsWith(".mpkg"))
        assertFalse(emojiResult.any { Character.isHighSurrogate(it) || Character.isLowSurrogate(it) })
        assertTrue(emojiResult.toByteArray(Charsets.UTF_8).size <= 205)
    }

    @Test
    fun libraryImportWithTitleNameDeduplicatesAgainstNumericManagedFile() {
        val root = createTempDirectory("repkg-title-import").toFile()
        try {
            File(root, "3326873240.mpkg").writeText("shared-wallpaper-bytes")
            val index = ManagedWallpaperFiles.createDuplicateIndex(root)
            val preferred = ManagedWallpaperFiles.preferredLibraryImportFileName("星空的回忆", "3326873240.mpkg")
            assertEquals("星空的回忆.mpkg", preferred)

            assertEquals(
                PackageImportOutcome.DUPLICATE,
                ManagedWallpaperFiles.importPackage(root, preferred, index) {
                    "shared-wallpaper-bytes".byteInputStream()
                }
            )
            assertEquals(
                PackageImportOutcome.IMPORTED,
                ManagedWallpaperFiles.importPackage(root, preferred, index) {
                    "new-wallpaper-bytes".byteInputStream()
                }
            )
            assertEquals(setOf("3326873240.mpkg", "星空的回忆.mpkg"), root.list()!!.asList().toSet())
            assertEquals("new-wallpaper-bytes", File(root, "星空的回忆.mpkg").readText())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun managedImportReportsByteProgressAndCleansTempOnCancel() {
        val root = createTempDirectory("repkg-import-progress").toFile()
        try {
            val payload = ByteArray(150 * 1024) { (it % 127).toByte() }
            val progressTicks = mutableListOf<Long>()
            assertEquals(
                PackageImportOutcome.IMPORTED,
                ManagedWallpaperFiles.importPackage(
                    root = root,
                    displayName = "progress.mpkg",
                    onBytesCopied = { progressTicks.add(it) }
                ) { payload.inputStream() }
            )
            assertTrue(progressTicks.isNotEmpty())
            assertEquals(payload.size.toLong(), progressTicks.last())

            var cancelAfterFirstChunk = false
            assertThrows(kotlinx.coroutines.CancellationException::class.java) {
                ManagedWallpaperFiles.importPackage(
                    root = root,
                    displayName = "cancelled.mpkg",
                    isCancelled = { cancelAfterFirstChunk },
                    onBytesCopied = { cancelAfterFirstChunk = true }
                ) { payload.inputStream() }
            }
            assertEquals(setOf("progress.mpkg"), root.list()!!.asList().toSet())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun extractedOutputTexExclusionPreservesManagedAndExternalTex() {
        val outputDir = "/storage/emulated/0/Download/RePKG-GUI"
        val managedDir = "$outputDir/Library"
        val output = "$outputDir/MyWallpaper/materials/bg.tex"
        val managed = "$managedDir/hero.tex"
        val known = mapOf(output to ExtractedTexOutput(10, 1), managed to ExtractedTexOutput(10, 1))
        fun skips(path: String, mtime: Long = 1) =
            WallpaperRepository.shouldSkipExtractedTex(path, 10, mtime, known, managedDir)
        assertTrue(skips(output))
        assertFalse(skips(output, mtime = 2))
        assertFalse(skips(managed))
        assertFalse(skips("$outputDir/MyWallpaper/standalone.tex"))
    }

    @Test
    fun cancellationAfterAtomicPublishStillReturnsImportedOutcome() {
        val managed = createTempDirectory("repkg-publish").toFile()
        try {
            var cancelled = false
            val outcome = ManagedWallpaperFiles.importPackage(
                root = managed,
                displayName = "scene.pkg",
                isCancelled = { cancelled },
                onDestination = { file, duplicateHash ->
                    assertEquals("package bytes", file.readText())
                    assertNull(duplicateHash)
                    cancelled = true
                }
            ) { "package bytes".byteInputStream() }
            assertTrue(cancelled)
            assertEquals(PackageImportOutcome.IMPORTED, outcome)
            assertEquals(listOf("scene.pkg"), managed.list()?.toList())
        } finally {
            managed.deleteRecursively()
        }
    }

    @Test
    fun onlyExternalSupportedFilesAreEligibleForSourceDeletionAndDeletionDefaultsOff() {
        assertFalse(AppSettings().deleteSourceOnLibraryImport)

        val root = createTempDirectory("repkg-delete-source").toFile()
        try {
            val managed = File(root, "managed").apply { mkdir() }
            val scan = File(root, "scan").apply { mkdir() }
            val managedFile = File(managed, "inside.mpkg").apply { writeText("keep") }
            val externalPkg = File(scan, "scene.pkg").apply { writeText("pkg") }
            val externalTex = File(scan, "hero.tex").apply { writeText("tex") }
            val externalTxt = File(scan, "notes.txt").apply { writeText("txt") }

            assertFalse(ManagedWallpaperFiles.isExternalImportSource(managedFile, managed))
            assertFalse(ManagedWallpaperFiles.isExternalImportSource(externalTxt, managed))
            assertTrue(ManagedWallpaperFiles.isExternalImportSource(externalPkg, managed))
            assertTrue(ManagedWallpaperFiles.isExternalImportSource(externalTex, managed))
            assertFalse(ManagedWallpaperFiles.isExternalImportSource(File(scan, "../scan/scene.pkg"), managed))

            val heicFile = File(scan, "photo.heic").apply {
                writeBytes(byteArrayOf(0, 0, 0, 24, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'h'.code.toByte(), 'e'.code.toByte(), 'i'.code.toByte(), 'c'.code.toByte()))
            }
            assertEquals("jpg", StorageAccess.detectImageOrVideoExtension(heicFile, "jpg"))
            val mp4File = File(scan, "clip.bin").apply {
                writeBytes(byteArrayOf(0, 0, 0, 24, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte()))
            }
            assertEquals("mp4", StorageAccess.detectImageOrVideoExtension(mp4File, "jpg"))

            assertThrows(IllegalArgumentException::class.java) {
                requireAbsolutePath("//")
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun libraryDeduplicationCollapsesIdenticalPackagesPreferringManagedAndLocal() {
        val root = createTempDirectory("repkg-dedup").toFile()
        try {
            val copyA = File(root, "a.mpkg").apply { writeBytes(ByteArray(256 * 1024) { (it % 251).toByte() }) }
            val copyB = File(root, "b.mpkg").apply { writeBytes(ByteArray(256 * 1024) { (it % 251).toByte() }) }
            val distinct = File(root, "c.mpkg").apply {
                val bytes = ByteArray(256 * 1024) { (it % 251).toByte() }
                bytes[bytes.size / 2] = 0x7F
                writeBytes(bytes)
            }

            val fpA = StorageAccess.computeQuickContentFingerprint(copyA)
            val fpB = StorageAccess.computeQuickContentFingerprint(copyB)
            val fpC = StorageAccess.computeQuickContentFingerprint(distinct)
            assertNotNull(fpA)
            assertEquals(fpA, fpB)
            assertFalse(fpA == fpC)

            val rootCopy = WallpaperItem(
                id = "/data/user/0/we/downloads/a.mpkg",
                filePath = "/data/user/0/we/downloads/a.mpkg",
                fileName = "a.mpkg",
                title = "Demo",
                description = null,
                type = "Scene",
                contentRating = "Everyone",
                tags = emptyList(),
                previewPath = "/cache/p1.jpg",
                fileSize = copyA.length(),
                lastModified = 100L,
                entryCount = 10,
                texCount = 5,
                isMpkg = true,
                isManaged = false,
                requiresRoot = true,
                contentFingerprint = fpA
            )
            val localCopy = rootCopy.copy(
                id = "/storage/emulated/0/Download/a.mpkg",
                filePath = "/storage/emulated/0/Download/a.mpkg",
                requiresRoot = false
            )
            val managedCopy = rootCopy.copy(
                id = "/storage/emulated/0/Download/RePKG-GUI/Library/a.mpkg",
                filePath = "/storage/emulated/0/Download/RePKG-GUI/Library/a.mpkg",
                requiresRoot = false,
                isManaged = true
            )
            val otherItem = rootCopy.copy(
                id = "/storage/emulated/0/Download/c.mpkg",
                filePath = "/storage/emulated/0/Download/c.mpkg",
                fileName = "c.mpkg",
                requiresRoot = false,
                contentFingerprint = fpC
            )

            // Root + local identical copies collapse to local copy
            val collapsedLocal = WallpaperRepository.deduplicateWallpapers(listOf(rootCopy, localCopy, otherItem))
            assertEquals(listOf(localCopy.id, otherItem.id), collapsedLocal.map { it.id })

            // Managed + local + Root identical copies collapse to managed copy
            val collapsedManaged = WallpaperRepository.deduplicateWallpapers(listOf(rootCopy, localCopy, managedCopy))
            assertEquals(listOf(managedCopy.id), collapsedManaged.map { it.id })
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun hctEngineRoundTripBoundaryStabilityAndHsvConversion() {
        assertEquals(0xFF2B6CB0.toInt(), parseHexColorOrNull("#2b6cb0"))
        assertEquals(0xFF2B6CB0.toInt(), parseHexColorOrNull("2B6CB0"))
        assertNull(parseHexColorOrNull("#12345"))
        assertNull(parseHexColorOrNull("#GGGGGG"))
        assertEquals("#2B6CB0", formatHexRgb(0xFF2B6CB0.toInt()))

        val samples = listOf(
            0xFF000000.toInt(),
            0xFFFFFFFF.toInt(),
            0xFF808080.toInt(),
            0xFFFF0000.toInt(),
            0xFFFFFF00.toInt(),
            0xFF00FF00.toInt(),
            0xFF0000FF.toInt(),
            0xFFC96442.toInt(),
            0xFF6750A4.toInt(),
            0xFF147490.toInt()
        )
        for (argb in samples) {
            val hct = Hct.fromInt(argb)
            assertTrue(hct.hue.isFinite())
            assertTrue(hct.chroma.isFinite())
            assertTrue(hct.tone.isFinite())
            assertEquals(0xFF, (hct.argb ushr 24) and 0xFF)

            val reconstructed = Hct.from(hct.hue, hct.chroma, hct.tone)
            assertTrue(reconstructed.hue.isFinite())
            assertTrue(reconstructed.chroma.isFinite())
            assertTrue(reconstructed.tone.isFinite())
            assertTrue(
                "Tone drift for ${formatHexRgb(argb)}: orig=${hct.tone}, reconstructed=${reconstructed.tone}",
                abs(reconstructed.tone - hct.tone) < 1.5f
            )

            val hsv = rgbToHsv(Color(argb))
            val back = hsvToColor(hsv[0], hsv[1], hsv[2]).toArgb()
            assertTrue(abs(((back shr 16) and 0xFF) - ((argb shr 16) and 0xFF)) <= 1)
            assertTrue(abs(((back shr 8) and 0xFF) - ((argb shr 8) and 0xFF)) <= 1)
            assertTrue(abs((back and 0xFF) - (argb and 0xFF)) <= 1)
        }
    }

    @Test
    fun unifiedSeedPaletteSurfaceHierarchyAndWcagContrast() {
        assertEquals(
            listOf(
                "claude",
                "sakura_pink",
                "cobalt_blue",
                "bay_blue",
                "violet_mist",
                "meadow_green",
                "autumn_yellow",
                "neutral_black"
            ),
            ThemeColorPresets.map { it.id }
        )
        assertEquals("claude", findThemeColorPreset(null)?.id)
        assertEquals("cobalt_blue", findThemeColorPreset(0xFF2563EC.toInt())?.id)
        assertEquals("violet_mist", findThemeColorPreset(0xFF6750A4.toInt())?.id)
        assertNull(findThemeColorPreset(0xFF446A8E.toInt()))
        assertNull(findThemeColorPreset(0xFF2B6CB0.toInt()))

        for (preset in ThemeColorPresets) {
            assertEquals(preset.id, findThemeColorPreset(preset.persistedArgb)?.id)
        }

        // Cool custom seeds must tint their own light background rather than inheriting Claude warm beige
        val claudeLight = resolveThemeColorScheme(null, isDark = false)
        val claudeDark = resolveThemeColorScheme(null, isDark = true)
        assertEquals(Color(0xFFF4F1EA), claudeLight.background)
        assertEquals(Color(0xFF191816), claudeDark.background)
        assertFalse(
            "Claude light primaryContainer and secondaryContainer must remain distinct",
            claudeLight.primaryContainer == claudeLight.secondaryContainer
        )
        assertTrue(
            "Claude light primary on primaryContainer contrast must meet AA",
            contrastRatio(claudeLight.primary, claudeLight.primaryContainer) >= 4.5f
        )
        assertTrue(
            "Claude dark primary on primaryContainer contrast must meet AA",
            contrastRatio(claudeDark.primary, claudeDark.primaryContainer) >= 4.5f
        )

        val blueLight = resolveThemeColorScheme(0xFF2196F3.toInt(), isDark = false)
        val violetLight = resolveThemeColorScheme(0xFF6D4CC2.toInt(), isDark = false)
        assertFalse(blueLight.background == claudeLight.background)
        assertFalse(violetLight.background == claudeLight.background)

        // Neutral preset and muted custom seeds stay achromatic without artificial hue shift
        val neutralSeeds = listOf(0xFF606060.toInt(), 0xFF6E6A63.toInt(), 0xFF808080.toInt())
        for (seed in neutralSeeds) {
            for (isDark in listOf(false, true)) {
                val scheme = resolveThemeColorScheme(seed, isDark = isDark)
                assertTrue(
                    "Neutral seed ${formatHexRgb(seed)} isDark=$isDark chroma was ${Hct.fromInt(scheme.primary.toArgb()).chroma}",
                    Hct.fromInt(scheme.primary.toArgb()).chroma < 5f
                )
            }
        }

        val customSeeds = listOf(
            0xFF000000,
            0xFFFFFFFF,
            0xFF808080,
            0xFF6E6A63,
            0xFFFF0000,
            0xFFFFFF00,
            0xFF00FF00,
            0xFF00FFFF,
            0xFF0000FF,
            0xFF2196F3,
            0xFF6D4CC2,
            0xFFC2436B
        ).map(Long::toInt)

        val allAccents: List<Int?> = ThemeColorPresets.map { it.persistedArgb } + customSeeds
        val modes = listOf(
            Triple("light", false, false),
            Triple("dark", true, false),
            Triple("amoled", true, true)
        )

        for (argb in allAccents) {
            val name = argb?.let { findThemeColorPreset(it)?.id ?: formatHexRgb(it) } ?: "claude"
            for ((modeLabel, isDark, amoled) in modes) {
                val scheme = resolveThemeColorScheme(argb, isDark = isDark, amoledDark = amoled)
                val tag = "$name [$modeLabel]"

                if (!isDark) {
                    assertEquals(tag, Color.White, scheme.surfaceContainerLowest)
                    assertEquals(tag, Color.White, scheme.surfaceContainerLow)
                    assertTrue("$tag light background should be gently tinted below pure white", relativeLuminance(scheme.background) < 0.98f)
                } else {
                    val lBg = relativeLuminance(scheme.background)
                    val lLow = relativeLuminance(scheme.surfaceContainerLow)
                    val lHigh = relativeLuminance(scheme.surfaceContainerHigh)
                    val lHighest = relativeLuminance(scheme.surfaceContainerHighest)
                    assertTrue("$tag dark ladder broken: bg=$lBg low=$lLow high=$lHigh highest=$lHighest", lBg < lLow && lLow < lHigh && lHigh < lHighest)
                    if (amoled) {
                        assertEquals(tag, Color.Black, scheme.background)
                        assertEquals(tag, Color.Black, scheme.surface)
                        assertEquals(tag, Color.Black, scheme.surfaceTint)
                        assertEquals(tag, Color.Black, scheme.surfaceContainerLowest)
                    }
                }

                assertWcagAa(tag, scheme)
            }
        }
    }

    @Test
    fun appearanceSettingsDefaultsAndAmoledPreservation() {
        val defaults = AppSettings()
        assertFalse(defaults.useDynamicColor)
        assertFalse(defaults.amoledDark)
        assertNull(defaults.customAccentArgb)

        for (preset in ThemeColorPresets) {
            val standard = resolveThemeColorScheme(preset.persistedArgb, isDark = true)
            val amoled = resolveThemeColorScheme(preset.persistedArgb, isDark = true, amoledDark = true)
            assertEquals(preset.id, standard.primary, amoled.primary)
            assertEquals(preset.id, standard.onPrimary, amoled.onPrimary)
            assertEquals(preset.id, standard.primaryContainer, amoled.primaryContainer)
            assertEquals(preset.id, standard.onPrimaryContainer, amoled.onPrimaryContainer)
            assertEquals(preset.id, standard.secondaryContainer, amoled.secondaryContainer)
            assertEquals(preset.id, standard.tertiaryContainer, amoled.tertiaryContainer)
        }

        for (argb in ThemeColorPresets.map { it.persistedArgb } + listOf(0xFF2196F3.toInt(), 0xFF808080.toInt())) {
            val standard = resolveThemeColorScheme(argb, isDark = false)
            val amoled = resolveThemeColorScheme(argb, isDark = false, amoledDark = true)
            assertEquals(standard.toString(), amoled.toString())
        }
    }

    @Test
    fun dynamicColorAdaptationMaintainsCardHierarchyAmoledAndContrast() {
        val mockSystemLight = lightColorScheme(
            primary = Color(0xFF66AAEE), // intentionally low-contrast light blue to test WCAG AA enforcement
            onPrimary = Color.White,
            primaryContainer = Color(0xFFD6E6FF),
            onPrimaryContainer = Color(0xFF102A43),
            secondary = Color(0xFF535F70),
            onSecondary = Color.White,
            secondaryContainer = Color(0xFFD7E3F8),
            onSecondaryContainer = Color(0xFF101C2B),
            tertiary = Color(0xFF6B5778),
            onTertiary = Color.White,
            tertiaryContainer = Color(0xFFF3DAFF),
            onTertiaryContainer = Color(0xFF251431),
            background = Color(0xFFFAFAFF),
            surface = Color(0xFFFAFAFF),
            surfaceContainer = Color(0xFFEEF1F8),
            surfaceContainerLow = Color(0xFFF4F6FC),
            onSurface = Color(0xFF1A1C1E),
            onSurfaceVariant = Color(0xFF60656E)
        )
        val adaptedLight = adaptDynamicColorScheme(mockSystemLight, isDark = false, amoledDark = false)
        assertEquals(Color.White, adaptedLight.surfaceContainerLowest)
        assertEquals(Color.White, adaptedLight.surfaceContainerLow)
        assertEquals(mockSystemLight.surfaceContainer, adaptedLight.background)
        assertTrue(relativeLuminance(adaptedLight.background) < 0.98f)
        assertWcagAa("dynamic-light", adaptedLight)

        val mockSystemDark = darkColorScheme(
            primary = Color(0xFF9ECAFF),
            onPrimary = Color(0xFF003258),
            primaryContainer = Color(0xFF00497D),
            onPrimaryContainer = Color(0xFFD1E4FF),
            secondary = Color(0xFFBBC7DB),
            onSecondary = Color(0xFF253140),
            secondaryContainer = Color(0xFF3B4858),
            onSecondaryContainer = Color(0xFFD7E3F7),
            tertiary = Color(0xFFD6BEE4),
            onTertiary = Color(0xFF3B2948),
            tertiaryContainer = Color(0xFF523F5F),
            onTertiaryContainer = Color(0xFFF2DAFF),
            background = Color(0xFF111318),
            surface = Color(0xFF111318),
            surfaceContainerLow = Color(0xFF191C22),
            surfaceContainer = Color(0xFF1D2026),
            surfaceContainerHigh = Color(0xFF282A30),
            surfaceContainerHighest = Color(0xFF33353B),
            onSurface = Color(0xFFE2E2E9),
            onSurfaceVariant = Color(0xFFC4C6D0)
        )
        val adaptedDark = adaptDynamicColorScheme(mockSystemDark, isDark = true, amoledDark = false)
        assertEquals(mockSystemDark.background, adaptedDark.background)
        assertWcagAa("dynamic-dark", adaptedDark)

        val adaptedAmoled = adaptDynamicColorScheme(mockSystemDark, isDark = true, amoledDark = true)
        assertEquals(Color.Black, adaptedAmoled.background)
        assertEquals(Color.Black, adaptedAmoled.surfaceContainerLowest)
        assertTrue(relativeLuminance(adaptedAmoled.background) < relativeLuminance(adaptedAmoled.surfaceContainerLow))
        assertTrue(relativeLuminance(adaptedAmoled.surfaceContainerLow) < relativeLuminance(adaptedAmoled.surfaceContainerHigh))
        assertEquals(adaptedDark.primary, adaptedAmoled.primary)
        assertWcagAa("dynamic-amoled", adaptedAmoled)
    }

    private fun assertWcagAa(tag: String, scheme: androidx.compose.material3.ColorScheme) {
        val pairs = mapOf(
            "primary/onPrimary" to (scheme.primary to scheme.onPrimary),
            "primary/background" to (scheme.primary to scheme.background),
            "primary/surfaceContainerLow" to (scheme.primary to scheme.surfaceContainerLow),
            "primaryContainer/onPrimaryContainer" to (scheme.primaryContainer to scheme.onPrimaryContainer),
            "secondaryContainer/onSecondaryContainer" to (scheme.secondaryContainer to scheme.onSecondaryContainer),
            "secondary/background" to (scheme.secondary to scheme.background),
            "secondary/surfaceContainerLow" to (scheme.secondary to scheme.surfaceContainerLow),
            "tertiaryContainer/onTertiaryContainer" to (scheme.tertiaryContainer to scheme.onTertiaryContainer),
            "tertiary/background" to (scheme.tertiary to scheme.background),
            "tertiary/surfaceContainerLow" to (scheme.tertiary to scheme.surfaceContainerLow),
            "tertiary/tertiaryContainer" to (scheme.tertiary to scheme.tertiaryContainer),
            "error/onError" to (scheme.error to scheme.onError),
            "error/background" to (scheme.error to scheme.background),
            "error/surfaceContainerLow" to (scheme.error to scheme.surfaceContainerLow),
            "onSurface/background" to (scheme.onSurface to scheme.background),
            "onSurface/surfaceContainerLow" to (scheme.onSurface to scheme.surfaceContainerLow),
            "onSurfaceVariant/background" to (scheme.onSurfaceVariant to scheme.background),
            "onSurfaceVariant/surfaceContainerLow" to (scheme.onSurfaceVariant to scheme.surfaceContainerLow)
        )
        for ((role, colors) in pairs) {
            val ratio = contrastRatio(colors.first, colors.second)
            assertTrue("$tag $role contrast was $ratio (< 4.5)", ratio >= 4.5f)
        }
    }

    @Test
    fun directExternalFileValidationAllowsDownloadsAndBlocksRestrictedSubtrees() {
        val fakeExternal = createTempDirectory("repkg-ext").toFile()
        try {
            val downloadFile = File(fakeExternal, "Download/1/3326873240.mpkg").apply {
                parentFile?.mkdirs()
                writeBytes(byteArrayOf(1, 2, 3))
            }
            val androidDataFile = File(fakeExternal, "Android/data/other/secret.mpkg").apply {
                parentFile?.mkdirs()
                writeBytes(byteArrayOf(4, 5, 6))
            }
            val outsideFile = createTempDirectory("repkg-outside").toFile().let { dir ->
                File(dir, "leak.mpkg").apply { writeBytes(byteArrayOf(7, 8, 9)) }
            }
            try {
                assertEquals(
                    downloadFile.canonicalFile,
                    StorageAccess.validateDirectExternalFile(downloadFile, listOf(fakeExternal))
                )
                assertNull(StorageAccess.validateDirectExternalFile(androidDataFile, listOf(fakeExternal)))
                assertNull(StorageAccess.validateDirectExternalFile(outsideFile, listOf(fakeExternal)))
            } finally {
                outsideFile.parentFile?.deleteRecursively()
            }
        } finally {
            fakeExternal.deleteRecursively()
        }
    }

    @Test
    fun updateChecker_semverComparisonHandlesTagPrefixesAndPatchNumbers() {
        assertTrue(UpdateChecker.isNewerVersion("1.1.0", "v1.2.0"))
        assertTrue(UpdateChecker.isNewerVersion("1.1.0", "android-v1.2.0"))
        assertTrue(UpdateChecker.isNewerVersion("1.1.0", "1.1.1"))
        assertTrue(UpdateChecker.isNewerVersion("1.1.0", "v2.0.0"))
        assertFalse(UpdateChecker.isNewerVersion("1.1.0", "v1.1.0"))
        assertFalse(UpdateChecker.isNewerVersion("1.2.0", "v1.1.9"))
        assertFalse(UpdateChecker.isNewerVersion("1.1.0", "1.1.0-beta.1"))
        assertFalse(UpdateChecker.isNewerVersion("1.1.0", "android-v1.2.0-rc.1"))
        assertFalse(UpdateChecker.isNewerVersion("1.1.0", "nightly"))
    }

    @Test
    fun updateChecker_filtersPlatformTagsArchitecturesDraftsAndPrereleases() {
        val releases = listOf(
            UpdateChecker.GithubReleaseDto(
                tagName = "v1.5.0",
                assets = listOf(UpdateChecker.GithubAssetDto("repkg-gui_1.5.0_x64-installer.exe"))
            ),
            UpdateChecker.GithubReleaseDto(
                tagName = "windows-v1.6.0",
                assets = listOf(UpdateChecker.GithubAssetDto("repkg-gui_1.6.0_x64.zip"))
            ),
            UpdateChecker.GithubReleaseDto(
                tagName = "android-v1.4.0",
                prerelease = true,
                assets = listOf(UpdateChecker.GithubAssetDto("repkg-gui_1.4.0_android-arm64-v8a.apk"))
            ),
            UpdateChecker.GithubReleaseDto(
                tagName = "android-v1.3.9",
                draft = true,
                assets = listOf(UpdateChecker.GithubAssetDto("repkg-gui_1.3.9_android-arm64-v8a.apk"))
            ),
            UpdateChecker.GithubReleaseDto(
                tagName = "android-v1.3.8",
                assets = listOf(UpdateChecker.GithubAssetDto("repkg-gui_1.3.8_android-x86_64.apk"))
            ),
            UpdateChecker.GithubReleaseDto(
                tagName = "android-v1.3.5",
                assets = listOf(
                    UpdateChecker.GithubAssetDto("repkg-gui_1.3.5_android-arm64-v8a.apk.sha256"),
                    UpdateChecker.GithubAssetDto("repkg-gui_1.3.5_android-universal.apk"),
                    UpdateChecker.GithubAssetDto("repkg-gui_1.3.5_android-arm64-v8a.apk")
                )
            ),
            UpdateChecker.GithubReleaseDto(
                tagName = "v1.3.0",
                assets = listOf(
                    UpdateChecker.GithubAssetDto("repkg-gui_1.3.0_x64-installer.exe"),
                    UpdateChecker.GithubAssetDto("repkg-gui_1.3.0_macos-arm64.dmg"),
                    UpdateChecker.GithubAssetDto("repkg-gui_1.3.0_linux-x64.AppImage")
                )
            )
        )

        val androidArm64 = UpdateChecker.selectLatestRelease(
            releases,
            currentVersion = "1.2.0",
            target = UpdateChecker.UpdateTarget("android", listOf("arm64-v8a", "armeabi-v7a"))
        )
        assertNotNull(androidArm64)
        assertEquals("android-v1.3.5", androidArm64!!.latestTag)
        assertEquals("v1.3.5", androidArm64.displayVersion)
        assertEquals("repkg-gui_1.3.5_android-arm64-v8a.apk", androidArm64.assetName)
        assertEquals(
            "https://github.com/naiheeeee/repkg-gui/releases/tag/android-v1.3.5",
            androidArm64.releaseUrl
        )

        // armeabi-v7a falls back to universal APK and skips x86_64-only release
        val androidArm32 = UpdateChecker.selectLatestRelease(
            releases,
            currentVersion = "1.2.0",
            target = UpdateChecker.UpdateTarget("android", listOf("armeabi-v7a"))
        )
        assertEquals("repkg-gui_1.3.5_android-universal.apk", androidArm32?.assetName)

        // Future macOS and Linux targets match their own platform assets without cross-platform noise
        val macArm = UpdateChecker.selectLatestRelease(
            releases,
            currentVersion = "1.2.0",
            target = UpdateChecker.UpdateTarget("macos", listOf("arm64"))
        )
        assertEquals("repkg-gui_1.3.0_macos-arm64.dmg", macArm?.assetName)
        assertNull(
            UpdateChecker.selectLatestRelease(
                releases,
                currentVersion = "1.2.0",
                target = UpdateChecker.UpdateTarget("macos", listOf("x64"))
            )
        )
        val linux = UpdateChecker.selectLatestRelease(
            releases,
            currentVersion = "1.2.0",
            target = UpdateChecker.UpdateTarget("linux", listOf("x64"))
        )
        assertEquals("repkg-gui_1.3.0_linux-x64.AppImage", linux?.assetName)
    }

    @Test
    fun updateChecker_headFallbackAndTagUrlValidationAreStrict() {
        val android = UpdateChecker.UpdateTarget("android", listOf("arm64-v8a"))

        val samePlatform = UpdateChecker.evaluateHeadFallbackTag("android-v1.4.0", "1.2.0", android)
        assertTrue(samePlatform is UpdateChecker.CheckResult.UpdateAvailable)
        samePlatform as UpdateChecker.CheckResult.UpdateAvailable
        assertEquals("android-v1.4.0", samePlatform.latestTag)
        assertEquals("v1.4.0", samePlatform.displayVersion)

        val sameVersionUnified = UpdateChecker.evaluateHeadFallbackTag("v1.2.0", "1.2.0", android)
        assertTrue(sameVersionUnified is UpdateChecker.CheckResult.UpToDate)

        // Foreign platform tag or unverified newer unified tag must not produce a false update prompt
        assertTrue(UpdateChecker.evaluateHeadFallbackTag("windows-v1.5.0", "1.2.0", android) is UpdateChecker.CheckResult.Failed)
        assertTrue(UpdateChecker.evaluateHeadFallbackTag("v1.5.0", "1.2.0", android) is UpdateChecker.CheckResult.Failed)

        assertNull(UpdateChecker.buildReleaseTagUrl(".."))
        assertNull(UpdateChecker.buildReleaseTagUrl("v1.2.0/evil"))
        assertEquals(
            "https://github.com/naiheeeee/repkg-gui/releases/tag/android-v1.3.0",
            UpdateChecker.buildReleaseTagUrl("android-v1.3.0")
        )
    }

    @Test
    fun settings_parseExtensionsAndRoundTripWireEnums() {
        val settings = AppSettings(filterExts = ".PNG, jpg; mp4  .gif, png")
        assertEquals(listOf("png", "jpg", "mp4", "gif"), settings.parsedFilterExts())

        ThemeMode.entries.forEach { assertEquals(it, ThemeMode.fromWire(it.wireValue)) }
        AppLanguage.entries.forEach { assertEquals(it, AppLanguage.fromWire(it.wireValue)) }
        ExtractFilterMode.entries.forEach { assertEquals(it, ExtractFilterMode.fromWire(it.wireValue)) }
        LibrarySortMode.entries.forEach { assertEquals(it, LibrarySortMode.fromWire(it.wireValue)) }
        SortDirection.entries.forEach { assertEquals(it, SortDirection.fromWire(it.wireValue)) }

        assertEquals(SortDirection.ASCENDING, LibrarySortMode.MODIFIED.defaultDirection())
        assertEquals(SortDirection.ASCENDING, LibrarySortMode.NAME.defaultDirection())
        assertEquals(SortDirection.ASCENDING, LibrarySortMode.SIZE.defaultDirection())
        assertEquals(SortDirection.ASCENDING, SortDirection.fromWire(null))
        assertEquals(SortDirection.ASCENDING, AppSettings().librarySortDirection)
        assertEquals(SortDirection.ASCENDING, SortDirection.DESCENDING.flipped())
        assertEquals(SortDirection.DESCENDING, SortDirection.ASCENDING.flipped())
    }

    @Test
    fun librarySort_appliesNaturalNumericCollationStableTieBreakersAndSinksInvalidDates() {
        fun item(id: String, title: String, modified: Long, size: Long) = WallpaperItem(
            id = id,
            filePath = "/wallpapers/$id.pkg",
            fileName = "$id.pkg",
            title = title,
            description = null,
            type = "scene",
            contentRating = "Everyone",
            tags = emptyList(),
            previewPath = null,
            fileSize = size,
            lastModified = modified,
            entryCount = 1,
            texCount = 0,
            isMpkg = false,
            isManaged = false
        )

        val items = listOf(
            item("id-10", "Wallpaper 10", modified = 200L, size = 500L),
            item("id-2", "Wallpaper 2", modified = 200L, size = 500L),
            item("id-2b", "Wallpaper 2", modified = 200L, size = 500L),
            item("id-invalid", "Wallpaper 1", modified = 0L, size = 100L),
            item("id-old", "Alpha", modified = 100L, size = 900L)
        )

        val byNameAsc = MainViewModel.filterAndSortWallpapers(
            items = items,
            query = "",
            sortMode = LibrarySortMode.NAME,
            sortDirection = SortDirection.ASCENDING,
            ratingFilter = AgeRatingFilter.ALL,
            locale = java.util.Locale.US
        )
        assertEquals(listOf("id-old", "id-invalid", "id-2", "id-2b", "id-10"), byNameAsc.map { it.id })

        val byModifiedDesc = MainViewModel.filterAndSortWallpapers(
            items = items,
            query = "",
            sortMode = LibrarySortMode.MODIFIED,
            sortDirection = SortDirection.DESCENDING,
            ratingFilter = AgeRatingFilter.ALL,
            locale = java.util.Locale.US
        )
        assertEquals(listOf("id-2", "id-2b", "id-10", "id-old", "id-invalid"), byModifiedDesc.map { it.id })

        val byModifiedAsc = MainViewModel.filterAndSortWallpapers(
            items = items,
            query = "",
            sortMode = LibrarySortMode.MODIFIED,
            sortDirection = SortDirection.ASCENDING,
            ratingFilter = AgeRatingFilter.ALL,
            locale = java.util.Locale.US
        )
        assertEquals(listOf("id-old", "id-2", "id-2b", "id-10", "id-invalid"), byModifiedAsc.map { it.id })

        val bySizeDesc = MainViewModel.filterAndSortWallpapers(
            items = items,
            query = "",
            sortMode = LibrarySortMode.SIZE,
            sortDirection = SortDirection.DESCENDING,
            ratingFilter = AgeRatingFilter.ALL,
            locale = java.util.Locale.US
        )
        assertEquals(listOf("id-old", "id-2", "id-2b", "id-10", "id-invalid"), bySizeDesc.map { it.id })

        val zhItems = listOf(
            item("z", "张灯结彩", 1L, 1L),
            item("a", "阿狸", 1L, 1L),
            item("b", "白昼", 1L, 1L),
            item("c", "晨曦", 1L, 1L)
        )
        val byZhName = MainViewModel.filterAndSortWallpapers(
            items = zhItems,
            query = "",
            sortMode = LibrarySortMode.NAME,
            sortDirection = SortDirection.ASCENDING,
            ratingFilter = AgeRatingFilter.ALL,
            locale = java.util.Locale.SIMPLIFIED_CHINESE
        )
        assertEquals(listOf("a", "b", "c", "z"), byZhName.map { it.id })
    }

    @Test
    fun storageAccess_filtersExtensionsSanitizesAndScansRecursively() {
        assertTrue(StorageAccess.isSupportedExtractFile("scene.MPKG"))
        assertTrue(StorageAccess.isSupportedExtractFile("scene.pkg"))
        assertTrue(StorageAccess.isSupportedExtractFile("tex/bg.tex"))
        assertFalse(StorageAccess.isSupportedExtractFile("readme.txt"))

        assertTrue(StorageAccess.isSupportedLibraryFile("wall.mpkg"))
        assertTrue(StorageAccess.isSupportedLibraryFile("bg.tex"))
        assertFalse(StorageAccess.isSupportedLibraryFile("readme.txt"))

        assertEquals("a_b_c.mpkg", StorageAccess.sanitizeLocalFileName("a:b/c.mpkg"))
        assertEquals("1.0 KB", StorageAccess.formatFileSize(1024L))
        assertEquals("2.0 MB", StorageAccess.formatFileSize(2L * 1024L * 1024L))

        assertTrue(
            StorageAccess.isRootProtectedPath(
                AppSettings.WALLPAPER_ENGINE_DOWNLOADS_DIR,
                "/data/user/0/com.naihe.repkggui"
            )
        )
        assertTrue(
            StorageAccess.isRootProtectedPath(
                "/storage/emulated/0/Android/data/io.wallpaperengine.weclient/files",
                "/data/user/0/com.naihe.repkggui"
            )
        )
        assertFalse(
            StorageAccess.isRootProtectedPath(
                "/data/user/0/com.naihe.repkggui/cache/incoming.mpkg",
                "/data/user/0/com.naihe.repkggui"
            )
        )
        assertFalse(
            StorageAccess.isRootProtectedPath(
                "/storage/emulated/0/Download/wallpaper.mpkg",
                "/data/user/0/com.naihe.repkggui"
            )
        )
        assertTrue(
            AppSettings(
                scanDirectories = listOf(AppSettings.WALLPAPER_ENGINE_DOWNLOADS_DIR + "/")
            ).hasWallpaperEngineScanDir()
        )

        val tempDir = createTempDirectory("repkg-scan-test").toFile()
        try {
            File(tempDir, "nested/sub").mkdirs()
            File(tempDir, ".repkg-tmp").mkdirs()
            File(tempDir, "top.mpkg").writeBytes(byteArrayOf(1))
            File(tempDir, "nested/sub/scene.pkg").writeBytes(byteArrayOf(2))
            File(tempDir, "nested/sub/ignore.png").writeBytes(byteArrayOf(3))
            File(tempDir, ".repkg-tmp/staging.pkg").writeBytes(byteArrayOf(4))

            val found = StorageAccess.scanFilesRecursive(
                tempDir,
                StorageAccess.SUPPORTED_LIBRARY_EXTENSIONS
            ).map { it.name }.sorted()
            assertEquals(listOf("scene.pkg", "top.mpkg"), found)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun libraryFilterAndSort_handlesQueryRatingAndSortModes() {
        val items = listOf(
            WallpaperItem(
                id = "1",
                filePath = "/a/sunset.mpkg",
                fileName = "sunset.mpkg",
                title = "Sunset Beach",
                description = null,
                type = "Scene",
                contentRating = "Everyone",
                tags = listOf("Nature", "Warm"),
                previewPath = null,
                fileSize = 500L,
                lastModified = 100L,
                entryCount = 5,
                texCount = 2,
                isMpkg = true,
                isManaged = false
            ),
            WallpaperItem(
                id = "2",
                filePath = "/a/cyber.pkg",
                fileName = "cyber.pkg",
                title = "Cyber City",
                description = null,
                type = "Scene",
                contentRating = "Mature",
                tags = listOf("Sci-Fi"),
                previewPath = null,
                fileSize = 2000L,
                lastModified = 300L,
                entryCount = 12,
                texCount = 4,
                isMpkg = false,
                isManaged = true
            ),
            WallpaperItem(
                id = "3",
                filePath = "/a/amber.mpkg",
                fileName = "amber.mpkg",
                title = "Amber Rain",
                description = null,
                type = "Video",
                contentRating = "Questionable",
                tags = listOf("Anime"),
                previewPath = null,
                fileSize = 1200L,
                lastModified = 200L,
                entryCount = 3,
                texCount = 1,
                isMpkg = true,
                isManaged = true
            )
        )

        val matureOnly = MainViewModel.filterAndSortWallpapers(
            items, "", LibrarySortMode.MODIFIED, SortDirection.DESCENDING, AgeRatingFilter.MATURE
        )
        assertEquals(listOf("2"), matureOnly.map { it.id })

        val byTag = MainViewModel.filterAndSortWallpapers(
            items, "warm", LibrarySortMode.NAME, SortDirection.ASCENDING, AgeRatingFilter.ALL
        )
        assertEquals(listOf("1"), byTag.map { it.id })

        val byNameAsc = MainViewModel.filterAndSortWallpapers(
            items, "", LibrarySortMode.NAME, SortDirection.ASCENDING, AgeRatingFilter.ALL
        )
        assertEquals(listOf("3", "2", "1"), byNameAsc.map { it.id })

        val byNameDesc = MainViewModel.filterAndSortWallpapers(
            items, "", LibrarySortMode.NAME, SortDirection.DESCENDING, AgeRatingFilter.ALL
        )
        assertEquals(listOf("1", "2", "3"), byNameDesc.map { it.id })

        val bySizeDesc = MainViewModel.filterAndSortWallpapers(
            items, "", LibrarySortMode.SIZE, SortDirection.DESCENDING, AgeRatingFilter.ALL
        )
        assertEquals(listOf("2", "3", "1"), bySizeDesc.map { it.id })

        val bySizeAsc = MainViewModel.filterAndSortWallpapers(
            items, "", LibrarySortMode.SIZE, SortDirection.ASCENDING, AgeRatingFilter.ALL
        )
        assertEquals(listOf("1", "3", "2"), bySizeAsc.map { it.id })

        val byModifiedAsc = MainViewModel.filterAndSortWallpapers(
            items, "", LibrarySortMode.MODIFIED, SortDirection.ASCENDING, AgeRatingFilter.ALL
        )
        assertEquals(listOf("1", "3", "2"), byModifiedAsc.map { it.id })
    }

    @Test
    fun storageAccess_createZipArchivePreservesRelativeStructure() {
        val tempRoot = createTempDirectory("repkg-zip-test").toFile()
        try {
            val cacheDir = File(tempRoot, "cache").apply { mkdirs() }
            val outDir = File(tempRoot, "MyWallpaper").apply { mkdirs() }
            val nested = File(outDir, "materials/bg.png").apply {
                parentFile?.mkdirs()
                writeText("png-bytes")
            }
            val project = File(outDir, "project.json").apply {
                writeText("{\"title\":\"Demo\"}")
            }

            val zip = StorageAccess.createZipArchive(
                cacheRootDir = cacheDir,
                baseOutputDir = outDir.absolutePath,
                filePaths = listOf(nested.absolutePath, project.absolutePath)
            )
            assertNotNull(zip)
            assertTrue(zip!!.name.startsWith("MyWallpaper-"))
            assertEquals("zip", zip.extension)

            ZipFile(zip).use { zf ->
                val names = zf.entries().toList().map { it.name }.sorted()
                assertEquals(listOf("materials/bg.png", "project.json"), names)
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun protectedPathsRespectComponentsAndSecondaryAndroidUsers() {
        assertTrue(StorageAccess.isRootProtectedPath("/storage/emulated/10/Android/data"))
        assertTrue(StorageAccess.isRootProtectedPath("/storage/emulated/10/Android/obb/app"))
        assertTrue(StorageAccess.isRootProtectedPath("/data/user"))
        assertFalse(StorageAccess.isRootProtectedPath("/storage/emulated/10/Android/database"))
        assertFalse(StorageAccess.isRootProtectedPath("/sdcard/Android/obbs"))
        assertFalse(StorageAccess.isRootProtectedPath("/data/user/0/host/cache", "/data/user/0/host"))
        assertTrue(StorageAccess.isRootProtectedPath("/data/user/0/host-other", "/data/user/0/host"))
    }

    @Test
    fun documentIdsAndScanSettingsPreserveOnlyIntentionalAbsoluteRoots() {
        assertEquals("/storage/0123-4567/wallpaper", StorageAccess.resolveDocumentIdToPath("raw:/storage/0123-4567/wallpaper"))
        assertNull(StorageAccess.resolveDocumentIdToPath("raw:storage/file"))
        assertNull(StorageAccess.resolveDocumentIdToPath("raw:/storage/../data/file"))
        assertEquals(listOf("/storage/gallery", "/"), normalizeScanDirectories(
            listOf("", "  ", " /storage/gallery/ ", "/storage/gallery", "/")
        ))
        assertEquals(emptyList<String>(), normalizeScanDirectories(listOf("", "  ")))
    }

    @Test
    fun rootBinderPathRejectsRelativeAndDotComponents() {
        assertThrows(IllegalArgumentException::class.java) { requireAbsolutePath("storage/file") }
        assertThrows(IllegalArgumentException::class.java) { requireAbsolutePath("/storage/../data/file") }
        assertThrows(IllegalArgumentException::class.java) { requireAbsolutePath("/storage/./file") }
        assertThrows(IllegalArgumentException::class.java) { requireAbsolutePath("/storage/\u0000file") }
    }

    @Test
    fun boundedCopyAcceptsExactLengthAndRejectsAnyFurtherByte() {
        val bytes = ByteArray(65_543) { (it % 127).toByte() }
        val exact = ByteArrayOutputStream()
        StorageAccess.copyBounded(bytes.inputStream(), exact, bytes.size.toLong())
        assertTrue(bytes.contentEquals(exact.toByteArray()))
        val truncated = ByteArrayOutputStream()
        assertThrows(IOException::class.java) {
            StorageAccess.copyBounded(bytes.inputStream(), truncated, bytes.size.toLong() - 1)
        }
        assertTrue(truncated.size() <= bytes.size - 1)
    }

    @Test
    fun concurrentZipSharesAreIndependentAndRejectOutOfTreeFiles() {
        val root = createTempDirectory("repkg-share").toFile()
        val workers = Executors.newFixedThreadPool(2)
        try {
            val shareCache = File(root, "cache")
            val output = File(root, "out").apply { mkdir() }
            val nested = File(output, "file.txt").apply { writeText("payload") }
            val outside = File(root, "other.txt").apply { writeText("outside") }
            val shares = (1..2).map {
                workers.submit<File?> {
                    StorageAccess.createZipArchive(shareCache, output.path, listOf(nested.path))
                }
            }.map { requireNotNull(it.get()) }
            assertEquals(2, shares.map { it.name }.toSet().size)
            shares.forEach { zip ->
                ZipFile(zip).use { file ->
                    assertEquals("payload", file.getInputStream(file.getEntry("file.txt")).reader().readText())
                }
            }
            assertNull(StorageAccess.createZipArchive(shareCache, output.path, listOf(nested.path, outside.path)))
            assertEquals(2, File(shareCache, "shared_archives").listFiles()!!.size)
        } finally {
            workers.shutdownNow()
            root.deleteRecursively()
        }
    }


    @Test
    fun rejectedForegroundStartRollsBackAndAcceptsNextBatch() {
        val items = listOf(ExtractionJobItem("/storage/item.pkg", "item.pkg"))
        val settings = AppSettings(outputDir = "/storage/out")
        try {
            ExtractionCoordinator.startExtraction(items, settings) { throw SecurityException("start denied") }
            assertFalse(ExtractionCoordinator.state.value.isRunning)
            assertEquals(1, ExtractionCoordinator.state.value.failedCount)
            assertEquals(listOf("start denied"), ExtractionCoordinator.state.value.errors)
            assertNull(ExtractionCoordinator.batch)
            ExtractionCoordinator.startExtraction(items, settings) { id -> assertTrue(id > 0) }
            assertTrue(ExtractionCoordinator.state.value.isRunning)
        } finally {
            ExtractionCoordinator.batch?.let { ExtractionCoordinator.fail(it, IllegalStateException("test cleanup")) }
            ExtractionCoordinator.dismissResult()
        }
    }

    @Test
    fun timedOutBatchPreservesPublishedFilesAndCannotUpdateNextBatch() {
        val items = listOf(ExtractionJobItem("/storage/item.pkg", "item.pkg"))
        val settings = AppSettings(outputDir = "/storage/out")
        val published = "/storage/out/first.txt"
        try {
            ExtractionCoordinator.startExtraction(items, settings) {}
            val expired = requireNotNull(ExtractionCoordinator.batch)
            ExtractionCoordinator.update(expired) { it.copy(extractedFiles = listOf(published), processedCount = 1) }
            ExtractionCoordinator.timeout(expired, "deadline reached")
            val timedOut = ExtractionCoordinator.state.value
            assertFalse(timedOut.isRunning)
            assertTrue(timedOut.cancelled)
            assertEquals(listOf("deadline reached"), timedOut.errors)
            assertEquals(listOf(published), timedOut.extractedFiles)
            assertEquals(1, timedOut.processedCount)
            ExtractionCoordinator.startExtraction(items, settings) { id -> assertTrue(id > expired.id) }
            ExtractionCoordinator.update(expired) { it.copy(currentEntryPath = "late", isRunning = false) }
            assertTrue(ExtractionCoordinator.state.value.isRunning)
            assertEquals("", ExtractionCoordinator.state.value.currentEntryPath)
        } finally {
            ExtractionCoordinator.batch?.let { ExtractionCoordinator.fail(it, IllegalStateException("test cleanup")) }
            ExtractionCoordinator.dismissResult()
        }
    }

    @Test
    fun extractedWallpaperStorePreservesPathWhitespace() {
        val root = createTempDirectory("repkg-extracted-whitespace").toFile()
        try {
            val snapshot = File(root, "records.json")
            val source = File(root, "scene.pkg\u2003").apply { writeText("pkg") }
            val base = File(root, "output\u2003").apply { mkdir() }
            val output = File(base, "Scene ")
            // Use the filesystem's canonical spelling for the fixture on Windows.
            val outputDirectory = output.canonicalFile.apply { mkdir() }
            val sample = File(outputDirectory, "preview.png").apply { writeText("img") }
            val store = ExtractedWallpaperStore(snapshot)
            val record = requireNotNull(store.recordExtraction(
                source.path, output.path, base.path, listOf(sample.path)
            ))

            assertEquals(output.path, record.outputDir)
            assertTrue(record.dedicatedFolder)
            assertEquals(sample.canonicalPath, record.sampleFilePath)
            val reloaded = ExtractedWallpaperStore(snapshot)
            assertEquals(record, reloaded.resolveValidRecord(source.path))
            assertNull(reloaded.resolveValidRecord(source.path.trimEnd()))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun extractedWallpaperStorePersistsValidatesAndPrunesPaths() {
        val root = createTempDirectory("repkg-extracted-store").toFile()
        try {
            val storageFile = File(root, "extracted_wallpapers.json")
            val baseOut = File(root, "out").apply { mkdirs() }
            val dedicatedOut = File(baseOut, "Sakura").apply { mkdirs() }
            val extractedImage = File(dedicatedOut, "preview.png").apply { writeText("img") }
            val sourcePkg = File(root, "sakura.mpkg").apply { writeText("pkg") }

            val store = ExtractedWallpaperStore(storageFile)
            val saved = store.recordExtraction(
                sourcePath = sourcePkg.absolutePath,
                outputDir = dedicatedOut.absolutePath,
                baseOutputDir = baseOut.absolutePath,
                extractedFiles = listOf(extractedImage.absolutePath)
            )
            assertNotNull(saved)
            assertEquals(dedicatedOut.absolutePath, saved!!.outputDir)
            assertTrue(saved.dedicatedFolder)

            // Reload from disk in a fresh store instance
            val reloaded = ExtractedWallpaperStore(storageFile)
            assertEquals(dedicatedOut.absolutePath, reloaded.resolveValidRecord(sourcePkg.absolutePath)?.outputDir)

            // Re-extraction with overwrite=false (skippedCount > 0, empty extractedFiles) preserves valid record
            val reExtracted = reloaded.recordExtraction(
                sourcePath = sourcePkg.absolutePath,
                outputDir = dedicatedOut.absolutePath,
                baseOutputDir = baseOut.absolutePath,
                extractedFiles = emptyList(),
                skippedCount = 3
            )
            assertEquals(extractedImage.absolutePath, reExtracted?.sampleFilePath)
            assertNotNull(reloaded.resolveValidRecord(sourcePkg.absolutePath))

            // Deleting all files in dedicated subfolder invalidates and prunes the record
            assertTrue(extractedImage.delete())
            assertNull(reloaded.resolveValidRecord(sourcePkg.absolutePath))
            assertTrue(reloaded.pruneMissing().isEmpty())

            // Shared base output dir (createFolderPerWallpaper=false) relies on sampleFilePath
            val sharedSource = File(root, "shared.pkg").apply { writeText("pkg2") }
            val sharedSample = File(baseOut, "scene.png").apply { writeText("png") }
            val unrelatedFile = File(baseOut, "other.png").apply { writeText("other") }
            val sharedRecord = reloaded.recordExtraction(
                sourcePath = sharedSource.absolutePath,
                outputDir = baseOut.absolutePath,
                baseOutputDir = baseOut.absolutePath,
                extractedFiles = listOf(sharedSample.absolutePath)
            )
            assertNotNull(sharedRecord)
            assertFalse(sharedRecord!!.dedicatedFolder)
            assertNotNull(reloaded.resolveValidRecord(sharedSource.absolutePath))

            assertTrue(sharedSample.delete())
            assertTrue(unrelatedFile.isFile)
            assertNull(reloaded.resolveValidRecord(sharedSource.absolutePath))
            reloaded.remove(sharedSource.absolutePath)
            assertTrue(reloaded.records.value.isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun skippedExtractionRetainsOnlyTheSameSourceInTheSameOutput() {
        val root = createTempDirectory("repkg-skipped-extraction").toFile()
        try {
            val snapshot = File(root, "records.json")
            val output = File(root, "out").apply { mkdir() }
            val sample = File(output, "scene.png").apply { writeText("first wallpaper") }
            val first = File(root, "first/scene.pkg").absolutePath
            val second = File(root, "second/scene.pkg").absolutePath
            val initial = ExtractedWallpaperStore(snapshot)
                .recordExtraction(first, output.path, output.path, listOf(sample.path))
            assertNotNull(initial)

            val store = ExtractedWallpaperStore(snapshot)
            assertNull(store.recordExtraction(second, output.path, output.path, emptyList(), skippedCount = 1))
            assertEquals(
                initial,
                store.recordExtraction(first, File(output, ".").path, output.path, emptyList(), skippedCount = 1)
            )
            val dedicated = File(output, "scene").apply { mkdir() }
            File(dedicated, "leftover.png").writeText("unrelated wallpaper")
            assertNull(store.recordExtraction(first, dedicated.path, output.path, emptyList(), skippedCount = 1))
            assertEquals(initial, store.resolveValidRecord(first))
            assertNull(store.resolveValidRecord(second))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun indexRequiresAContainedSampleEvenWhenDedicatedOutputHasOtherFiles() {
        val root = createTempDirectory("repkg-extraction-sample").toFile()
        try {
            val output = File(root, "out").apply { mkdir() }
            val nested = File(output, "nested").apply { mkdir() }
            val sample = File(nested, "scene.png").apply { writeText("wallpaper") }
            val sibling = File(root, "out2").apply { mkdir() }
            val unrelated = File(sibling, "scene.png").apply { writeText("other wallpaper") }
            val store = ExtractedWallpaperStore(File(root, "records.json"))
            val source = File(root, "scene.pkg").path

            assertNull(store.recordExtraction(source, output.path, root.path, listOf(unrelated.path)))
            assertNull(store.recordExtraction(source, output.path, root.path, listOf(File(nested, "missing.png").path)))
            assertNotNull(store.recordExtraction(source, output.path, root.path, listOf(sample.path)))
            assertTrue(sample.delete())
            File(output, "leftover.png").writeText("unrelated")
            assertNull(store.recordExtraction(source, output.path, root.path, emptyList(), skippedCount = 1))
            assertTrue(store.pruneMissing().isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun unavailableStorageRetainsHistoryUntilDeletionCanBeConfirmed() {
        val root = createTempDirectory("repkg-unavailable-storage").toFile()
        try {
            val output = File(root, "volume/out").apply { mkdirs() }
            val sample = File(output, "scene.png").apply { writeText("wallpaper") }
            val source = File(root, "scene.pkg").path
            val snapshot = File(root, "records.json")
            var mounted = true
            var permissionGranted = true
            val store = ExtractedWallpaperStore(
                snapshot,
                storageAvailable = {
                    if (!permissionGranted) throw AccessDeniedException(it.path)
                    mounted
                }
            )
            val record = store.recordExtraction(source, output.path, output.path, listOf(sample.path))
            assertNotNull(record)
            val original = snapshot.readText()

            assertEquals(ExtractedRecordAvailability.VALID, store.checkDirectoryAvailability(output.path))
            mounted = false
            assertTrue(sample.delete())
            assertTrue(output.delete())
            assertEquals(ExtractedRecordAvailability.UNAVAILABLE, store.checkDirectoryAvailability(output.path))
            assertNull(store.resolveValidRecord(source))
            assertEquals(record, store.pruneMissing().values.single())
            assertEquals(original, snapshot.readText())

            mounted = true
            permissionGranted = false
            assertEquals(ExtractedRecordAvailability.UNAVAILABLE, store.checkDirectoryAvailability(output.path))
            assertEquals(record, store.pruneMissing().values.single())
            assertEquals(original, snapshot.readText())

            permissionGranted = true
            assertEquals(ExtractedRecordAvailability.MISSING, store.checkDirectoryAvailability(output.path))
            assertTrue(store.pruneMissing().isEmpty())
            val reloaded = ExtractedWallpaperStore(snapshot)
            reloaded.loadIfNeeded()
            assertTrue(reloaded.records.value.isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun appOwnedExternalDirectoriesNeedNoAllFilesAccessWhenMounted() {
        val appDataDir = File("/data/user/0/com.naihe.repkggui").canonicalPath
        val appFiles = File("/storage/emulated/0/Android/data/com.naihe.repkggui/files").canonicalFile
        val appCache = File(appFiles.parentFile, "cache").canonicalFile
        val roots = listOf(appFiles.toPath(), appCache.toPath())

        for (state in listOf(Environment.MEDIA_MOUNTED, Environment.MEDIA_MOUNTED_READ_ONLY)) {
            assertTrue(ExtractedWallpaperStore.isAndroidStorageAvailable(
                File(appFiles, "output"), appDataDir, roots, state, hasAllFilesAccess = { false }
            ))
            assertTrue(ExtractedWallpaperStore.isAndroidStorageAvailable(
                appCache, appDataDir, roots, state, hasAllFilesAccess = { false }
            ))
            assertFalse(ExtractedWallpaperStore.isAndroidStorageAvailable(
                File("/storage/emulated/0/Download"), appDataDir, roots, state, hasAllFilesAccess = { false }
            ))
            assertFalse(ExtractedWallpaperStore.isAndroidStorageAvailable(
                File(appFiles.parentFile, "files-other"), appDataDir, roots, state, hasAllFilesAccess = { false }
            ))
        }
        assertFalse(ExtractedWallpaperStore.isAndroidStorageAvailable(
            appFiles, appDataDir, roots, Environment.MEDIA_UNMOUNTED, hasAllFilesAccess = { false }
        ))
    }

    @Test
    fun invalidUtf8ExtractionSnapshotIsBackedUpAndCanBeRewritten() {
        val root = createTempDirectory("repkg-invalid-utf8-snapshot").toFile()
        try {
            val invalidUtf8 = byteArrayOf(0xFF.toByte())
            val snapshot = File(root, "records.json").apply { writeBytes(invalidUtf8) }
            val sample = File(root, "preview.png").apply { writeText("image") }
            val source = File(root, "scene.pkg").path
            val store = ExtractedWallpaperStore(snapshot)
            store.loadIfNeeded()

            assertTrue(store.records.value.isEmpty())
            assertArrayEquals(invalidUtf8, File(root, "records.json.corrupt").readBytes())
            val record = requireNotNull(store.recordExtraction(source, root.path, root.path, listOf(sample.path)))
            assertEquals(record, ExtractedWallpaperStore(snapshot).resolveValidRecord(source))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun corruptExtractionSnapshotIsBackedUpAndCanBeRewritten() {
        val root = createTempDirectory("repkg-corrupt-snapshot").toFile()
        try {
            val corrupt = "{invalid json"
            val snapshot = File(root, "records.json").apply { writeText(corrupt) }
            val sample = File(root, "preview.png").apply { writeText("image") }
            val source = File(root, "scene.pkg").path
            val store = ExtractedWallpaperStore(snapshot)
            store.loadIfNeeded()

            assertTrue(store.records.value.isEmpty())
            assertEquals(corrupt, File(root, "records.json.corrupt").readText())
            val record = requireNotNull(store.recordExtraction(source, root.path, root.path, listOf(sample.path)))
            assertEquals(record, ExtractedWallpaperStore(snapshot).resolveValidRecord(source))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun corruptExtractionSnapshotCanBeRewrittenWhenBackupFails() {
        val root = createTempDirectory("repkg-corrupt-backup-blocked").toFile()
        try {
            val snapshot = File(root, "records.json").apply { writeText("{invalid json") }
            val backupDir = File(root, "records.json.corrupt").apply { mkdir() }
            val blocker = File(backupDir, "existing.txt").apply { writeText("previous backup") }
            val sample = File(root, "preview.png").apply { writeText("image") }
            val source = File(root, "scene.pkg").path
            val store = ExtractedWallpaperStore(snapshot)
            val record = requireNotNull(store.recordExtraction(source, root.path, root.path, listOf(sample.path)))
            assertEquals("previous backup", blocker.readText())
            assertEquals(record, ExtractedWallpaperStore(snapshot).resolveValidRecord(source))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun extractionSnapshotReadFailureRetriesWithoutDiscardingExistingHistory() {
        val root = createTempDirectory("repkg-snapshot-retry").toFile()
        try {
            val snapshot = File(root, "records.json").apply { mkdir() }
            val sample = File(root, "preview.png").apply { writeText("image") }
            val source = File(root, "scene.pkg").path
            val store = ExtractedWallpaperStore(snapshot)
            assertNull(store.recordExtraction(source, root.path, root.path, listOf(sample.path)))
            assertTrue(snapshot.isDirectory)
            assertFalse(File(root, "records.json.corrupt").exists())

            assertTrue(snapshot.delete())
            val saved = requireNotNull(ExtractedWallpaperStore(snapshot)
                .recordExtraction(source, root.path, root.path, listOf(sample.path)))
            assertEquals(saved, store.resolveValidRecord(source))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun samePathReplacementWithDifferentFingerprintDoesNotReuseExtractionRecord() {
        val root = createTempDirectory("repkg-source-replacement").toFile()
        try {
            val source = File(root, "scene.pkg").apply { writeText("original package") }
            val sample = File(root, "preview.png").apply { writeText("image") }
            val snapshot = File(root, "records.json")
            val store = ExtractedWallpaperStore(snapshot)
            val oldFingerprint = requireNotNull(StorageAccess.computeQuickContentFingerprint(source))
            val saved = requireNotNull(store.recordExtraction(
                source.path, root.path, root.path, listOf(sample.path), sourceFingerprint = oldFingerprint
            ))
            val reloaded = ExtractedWallpaperStore(snapshot).apply { loadIfNeeded() }
            val key = reloaded.records.value.keys.single()
            val original = WallpaperItem(
                id = key, filePath = source.path, fileName = source.name, title = "Scene",
                description = null, type = null, contentRating = "", tags = emptyList(),
                previewPath = null, fileSize = source.length(), lastModified = source.lastModified(),
                entryCount = 1, texCount = 0, isMpkg = false, isManaged = false,
                contentFingerprint = oldFingerprint
            )
            assertEquals(saved, MainViewModel.extractedRecordFor(original, reloaded.records.value))

            val job = ExtractionJobItem(source.path, "Scene", sourceFingerprint = oldFingerprint)
            source.writeText("replaced package")
            val newFingerprint = requireNotNull(StorageAccess.computeQuickContentFingerprint(source))
            assertFalse(oldFingerprint == newFingerprint)
            assertEquals(newFingerprint, job.computeSourceFingerprint(needsRoot = false))
            val replacement = original.copy(contentFingerprint = newFingerprint)
            assertNull(MainViewModel.extractedRecordFor(replacement, reloaded.records.value))
            assertNull(reloaded.recordExtraction(
                source.path, root.path, root.path, emptyList(), skippedCount = 1, sourceFingerprint = newFingerprint
            ))
            assertNull(MainViewModel.extractedRecordFor(
                replacement.copy(contentFingerprint = null), reloaded.records.value
            ))
            assertNull(reloaded.recordExtraction(
                source.path, root.path, root.path, emptyList(), skippedCount = 1
            ))
            val legacy = saved.copy(sourceFingerprint = null, sampleFilePaths = emptyList())
            assertEquals(legacy, MainViewModel.extractedRecordFor(replacement, mapOf(key to legacy)))
            assertEquals(legacy, MainViewModel.extractedRecordFor(
                replacement.copy(contentFingerprint = null), mapOf(key to legacy)
            ))

            assertTrue(source.delete())
            assertEquals(oldFingerprint, job.computeSourceFingerprint(needsRoot = true))
            assertNull(job.computeSourceFingerprint(needsRoot = false))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun extractionRecordRetainsUpToEightSamplesAndSurvivesFirstSampleDeletion() {
        val root = createTempDirectory("repkg-multiple-samples").toFile()
        try {
            val output = File(root, "out").apply { mkdir() }
            val outside = File(root, "outside.png").apply { writeText("outside") }
            val samples = (1..10).map { File(output, "$it.png").apply { writeText("image") } }
            val source = File(root, "scene.pkg").path
            val snapshot = File(root, "records.json")
            val saved = requireNotNull(ExtractedWallpaperStore(snapshot).recordExtraction(
                source, output.path, root.path, listOf(outside.path) + samples.map { it.path }
            ))
            assertEquals(samples.take(8).map { it.canonicalPath }, saved.sampleFilePaths)
            assertTrue(samples.first().delete())
            val reloaded = ExtractedWallpaperStore(snapshot)
            assertEquals(saved, reloaded.resolveValidRecord(source))
            assertEquals(saved, reloaded.pruneMissing().values.single())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun overlappingExtractionInvalidatesOnlyOverwrittenSamplesFromOtherSources() {
        val root = createTempDirectory("repkg-overwritten-samples").toFile()
        try {
            val snapshot = File(root, "records.json")
            val output = File(root, "out").apply { mkdir() }
            val first = File(output, "first.png").apply { writeText("original") }
            val second = File(output, "second.png").apply { writeText("original") }
            val source = File(root, "old.pkg").path
            val other = File(root, "new.pkg").path
            val store = ExtractedWallpaperStore(snapshot)
            assertNotNull(store.recordExtraction(source, output.path, output.path, listOf(first.path, second.path)))

            first.writeText("overwritten")
            val alias = File(File(output, "."), first.name).path
            assertNotNull(store.recordExtraction(other, output.path, output.path, listOf(alias)))
            val reloaded = ExtractedWallpaperStore(snapshot)
            val remaining = requireNotNull(reloaded.resolveValidRecord(source))
            assertEquals(listOf(second.canonicalPath), remaining.sampleFilePaths)
            assertEquals(second.canonicalPath, remaining.sampleFilePath)

            second.writeText("overwritten")
            assertNotNull(reloaded.recordExtraction(other, output.path, output.path, listOf(first.path, second.path)))
            val finalStore = ExtractedWallpaperStore(snapshot).apply { loadIfNeeded() }
            assertNull(finalStore.resolveValidRecord(source))
            assertNotNull(finalStore.resolveValidRecord(other))
            assertEquals(1, finalStore.records.value.size)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun partialExtractionInvalidatesOverwrittenLegacyRecordWithoutAddingHistory() {
        val root = createTempDirectory("repkg-legacy-overwrite").toFile()
        try {
            val sample = File(root, "preview.png").apply { writeText("original") }
            val source = File(root, "old.pkg").canonicalPath
            val replacement = File(root, "new.pkg").path
            val legacy = ExtractedWallpaperRecord(outputDir = root.path, sampleFilePath = sample.path)
            val legacyJson = Json.encodeToString(mapOf(source to legacy))
            assertFalse(legacyJson.contains("sourceFingerprint"))
            assertFalse(legacyJson.contains("sampleFilePaths"))
            val snapshot = File(root, "records.json").apply { writeText(legacyJson) }
            val store = ExtractedWallpaperStore(snapshot)
            assertEquals(legacy, store.resolveValidRecord(source))

            sample.writeText("overwritten before cancellation")
            store.invalidateOverwrittenSamples(replacement, listOf(sample.path))
            val reloaded = ExtractedWallpaperStore(snapshot).apply { loadIfNeeded() }
            assertTrue(reloaded.records.value.isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun failedSnapshotReplacementPreservesDiskAndWithdrawsOverwrittenSamples() {
        val root = createTempDirectory("repkg-extracted-write-failure").toFile()
        try {
            val snapshot = File(root, "records.json")
            val output = File(root, "out").apply { mkdir() }
            val sample = File(output, "preview.png").apply { writeText("image") }
            val remaining = File(output, "remaining.png").apply { writeText("remaining image") }
            val first = File(root, "first.pkg").path
            val second = File(root, "second.pkg").path
            val initial = requireNotNull(ExtractedWallpaperStore(snapshot)
                .recordExtraction(first, output.path, output.path, listOf(sample.path, remaining.path)))
            val original = snapshot.readText()
            var replaceAttempts = 0
            val store = ExtractedWallpaperStore(
                snapshot,
                replaceSnapshot = { pending, target ->
                    assertEquals(snapshot.toPath(), target)
                    assertEquals(target.parent, pending.parent)
                    assertTrue(Files.size(pending) > 0)
                    replaceAttempts++
                    throw IOException("index replacement failed")
                }
            )

            sample.writeText("overwritten")
            assertNull(store.recordExtraction(second, output.path, output.path, listOf(sample.path)))
            assertEquals(1, replaceAttempts)
            val surviving = initial.copy(
                sampleFilePath = remaining.canonicalPath,
                sampleFilePaths = listOf(remaining.canonicalPath)
            )
            assertEquals(surviving, store.resolveValidRecord(first))
            assertNull(store.resolveValidRecord(second))
            assertEquals(original, snapshot.readText())
            assertEquals(initial, ExtractedWallpaperStore(snapshot).resolveValidRecord(first))
            assertNull(ExtractedWallpaperStore(snapshot).resolveValidRecord(second))
            assertFalse(root.listFiles().orEmpty().any { it.name.endsWith(".tmp") })

            remaining.writeText("overwritten before cancellation")
            store.invalidateOverwrittenSamples(second, listOf(remaining.path))
            assertEquals(2, replaceAttempts)
            assertTrue(store.records.value.isEmpty())
            assertEquals(original, snapshot.readText())
            assertFalse(root.listFiles().orEmpty().any { it.name.endsWith(".tmp") })
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun externalStorageDocumentIdPreservesTrailingSpaceInDirectoryName() {
        val primary = "/storage/emulated/0"
        assertEquals(
            "primary:Download/Scene ",
            StorageAccess.toExternalStorageDocumentId("$primary/Download/Scene ", primary)
        )
        assertEquals(
            "1A2B-3C4D:Scene ",
            StorageAccess.toExternalStorageDocumentId("/storage/1A2B-3C4D/Scene ", primary)
        )
    }

    @Test
    fun externalStorageDocumentIdNormalizesNonexistentPathsWithinVolumeBoundaries() {
        val primary = "/storage/emulated/20/../0/"
        assertEquals(
            "primary:Download/new",
            StorageAccess.toExternalStorageDocumentId("/storage//emulated/0/./Download/missing/../new", primary)
        )
        assertEquals(
            "1A2B-3C4D:Wallpapers",
            StorageAccess.toExternalStorageDocumentId("/storage/1A2B-3C4D/missing/../Wallpapers", primary)
        )
        for (path in listOf(
            "/storage/emulated/0/missing/../../new",
            "/storage/emulated/00/new",
            "/storage/1A2B-3C4D0/new",
            "/storage/1A2B-3C4D/../new",
            "/sdcard/missing/../../data/new",
            "/../sdcard/new",
            "storage/emulated/0/new"
        )) {
            assertNull(path, StorageAccess.toExternalStorageDocumentId(path, primary))
        }
        assertNull(StorageAccess.toExternalStorageDocumentId("/storage/emulated/0/new", "storage/emulated/0"))
    }

    @Test
    fun externalStorageDocumentIdResolvesSymlinksBeforeParentSegments() {
        val root = createTempDirectory("repkg-document-id-links").toRealPath().toFile()
        val volume = File(root, "volume").apply { mkdir() }
        val a = File(volume, "A").apply { mkdir() }
        val child = File(volume, "B/child").apply { mkdirs() }
        val link = File(a, "link").toPath()
        val escape = File(a, "escape").toPath()
        try {
            try {
                Files.createSymbolicLink(link, child.toPath())
                Files.createSymbolicLink(escape, root.toPath())
            } catch (error: IOException) {
                assumeNoException("Local filesystem does not allow symbolic-link fixtures", error)
            } catch (error: UnsupportedOperationException) {
                assumeNoException("Local filesystem does not support symbolic links", error)
            }

            val primary = "/" + volume.invariantSeparatorsPath.trimStart('/')
            assertEquals("primary:B/Output", StorageAccess.toExternalStorageDocumentId("$primary/A/link/../Output", primary))
            assertEquals(
                "primary:B/Output/nonexistent",
                StorageAccess.toExternalStorageDocumentId("$primary/A/new/../link/missing/deep/../../../Output/nonexistent", primary)
            )
            assertNull(StorageAccess.toExternalStorageDocumentId("$primary/A/escape/Output", primary))
        } finally {
            Files.deleteIfExists(escape)
            Files.deleteIfExists(link)
            root.deleteRecursively()
        }
    }

    @Test
    fun lightSecondaryTextMeetsAaOnCardsAndPage() {
        val scheme = resolveThemeColorScheme(null, isDark = false)
        assertEquals(Color.White, scheme.surfaceContainerLowest)
        assertTrue(relativeLuminance(scheme.background) < 0.98f)
        for (background in listOf(scheme.surfaceContainerLowest, scheme.background)) {
            val ratio = contrastRatio(scheme.onSurfaceVariant, background)
            assertTrue("Secondary text contrast was $ratio", ratio >= 4.5f)
        }
    }

    @Test
    fun seedSchemeIsDeterministicAcrossRepeatedResolutions() {
        val accentArgb = requireNotNull(parseHexColorOrNull("#0F6681"))
        val preset = requireNotNull(findThemeColorPreset(accentArgb))
        for (isDark in listOf(false, true)) {
            val byArgb = resolveThemeColorScheme(accentArgb, isDark)
            val byPreset = resolveThemeColorScheme(preset, isDark)
            val byEngine = buildSeedColorScheme(preset.seedArgb, isDark, style = preset.style)
            assertEquals(byPreset.primary, byArgb.primary)
            assertEquals(byPreset.primaryContainer, byArgb.primaryContainer)
            assertEquals(byEngine.primary, byArgb.primary)
        }
    }

    @Test
    fun externalStorageDocumentIdResolvesSubfoldersAndRejectsPrivatePaths() {
        val primary = "/storage/emulated/0"
        assertEquals(
            "primary:Download/RePKG-GUI",
            StorageAccess.toExternalStorageDocumentId("/storage/emulated/0/Download/RePKG-GUI/", primary)
        )
        assertEquals(
            "primary:Download/RePKG-GUI/亚托莉 4K",
            StorageAccess.toExternalStorageDocumentId("/storage/emulated/0/Download/RePKG-GUI/亚托莉 4K", primary)
        )
        assertEquals(
            "primary:Download/RePKG-GUI/Test",
            StorageAccess.toExternalStorageDocumentId("/sdcard/Download/RePKG-GUI/Test/", primary)
        )
        assertEquals(
            "1A2B-3C4D:Wallpapers/Scene",
            StorageAccess.toExternalStorageDocumentId("/storage/1A2B-3C4D/Wallpapers/Scene/", primary)
        )
        assertNull(
            StorageAccess.toExternalStorageDocumentId("/data/user/0/io.wallpaperengine.weclient/files", primary)
        )
    }

    @Test
    fun predictiveBackTransformHandlesIdentityEdgesClampingAndMonotonicity() {
        val w = 1080f
        val h = 2400f
        val minScale = 0.85f
        val maxCorner = 84f
        val margin = 24f
        val maxShiftY = 72f

        val idle = computePredictiveBackTransform(
            widthPx = w,
            heightPx = h,
            rawProgress = 0f,
            swipeEdge = BackEventCompat.EDGE_LEFT,
            touchDeltaYPx = 200f,
            minScale = minScale,
            maxCornerPx = maxCorner,
            edgeMarginPx = margin,
            maxVerticalShiftPx = maxShiftY
        )
        assertEquals(0f, idle.easedProgress, 1e-4f)
        assertEquals(1f, idle.scale, 1e-4f)
        assertEquals(0f, idle.translationX, 1e-4f)
        assertEquals(0f, idle.translationY, 1e-4f)
        assertEquals(0f, idle.cornerRadiusPx, 1e-4f)
        assertEquals(0f, idle.rect.left, 1e-3f)
        assertEquals(w, idle.rect.right, 1e-3f)

        val leftFull = computePredictiveBackTransform(
            widthPx = w,
            heightPx = h,
            rawProgress = 1f,
            swipeEdge = BackEventCompat.EDGE_LEFT,
            touchDeltaYPx = 500f,
            minScale = minScale,
            maxCornerPx = maxCorner,
            edgeMarginPx = margin,
            maxVerticalShiftPx = maxShiftY
        )
        assertEquals(1f, leftFull.easedProgress, 1e-4f)
        assertEquals(minScale, leftFull.scale, 1e-4f)
        assertEquals(maxCorner, leftFull.cornerRadiusPx, 1e-4f)
        assertTrue(leftFull.translationX > 0f)
        assertTrue(leftFull.rect.right <= w - margin + 1e-2f)
        assertEquals(maxShiftY, leftFull.translationY, 1e-3f)

        val rightFull = computePredictiveBackTransform(
            widthPx = w,
            heightPx = h,
            rawProgress = 1f,
            swipeEdge = BackEventCompat.EDGE_RIGHT,
            touchDeltaYPx = -500f,
            minScale = minScale,
            maxCornerPx = maxCorner,
            edgeMarginPx = margin,
            maxVerticalShiftPx = maxShiftY
        )
        assertEquals(-leftFull.translationX, rightFull.translationX, 1e-3f)
        assertTrue(rightFull.rect.left >= margin - 1e-2f)
        assertEquals(-maxShiftY, rightFull.translationY, 1e-3f)

        // Clamping & monotonicity across [0, 1]
        assertEquals(0f, easePredictiveBackProgress(-0.5f), 1e-4f)
        assertEquals(1f, easePredictiveBackProgress(1.5f), 1e-4f)
        var prev = -1f
        for (step in 0..10) {
            val cur = easePredictiveBackProgress(step / 10f)
            assertTrue("Expected monotonic predictive back progress at step $step", cur >= prev)
            prev = cur
        }
    }

    @Test
    fun detailSessionStackSupportsConcurrentSwitchMidFlightCatchAndBoundedClosing() {
        var nextId = 1L
        var sessions = emptyList<WallpaperDetailSession<String>>()

        // Open A
        sessions = openOrReopenDetailSession(sessions, "A", "A-1", { nextId++ }, { it.substringBefore("-") })
        assertEquals(listOf(WallpaperDetailSession(1L, "A-1", true)), sessions)

        // Start closing A, then immediately open B concurrently
        sessions = markDetailSessionClosing(sessions, 1L)
        assertFalse(sessions.single().isOpen)
        sessions = openOrReopenDetailSession(sessions, "B", "B-1", { nextId++ }, { it.substringBefore("-") })
        assertEquals(
            listOf(
                WallpaperDetailSession(1L, "A-1", false),
                WallpaperDetailSession(2L, "B-1", true)
            ),
            sessions
        )

        // Catch A mid-flight while B is open: A keeps session id 1, moves to top as open, B flips to closing
        sessions = openOrReopenDetailSession(sessions, "A", "A-2", { nextId++ }, { it.substringBefore("-") })
        assertEquals(
            listOf(
                WallpaperDetailSession(2L, "B-1", false),
                WallpaperDetailSession(1L, "A-2", true)
            ),
            sessions
        )

        // Removing finished closing session B leaves caught session A intact
        sessions = removeDetailSession(sessions, 2L)
        assertEquals(listOf(WallpaperDetailSession(1L, "A-2", true)), sessions)

        // Rapidly opening many items caps concurrent closing sessions
        for (idx in 1..6) {
            val key = "W$idx"
            sessions = openOrReopenDetailSession(
                sessions = sessions,
                itemId = key,
                origin = "$key-0",
                nextId = { nextId++ },
                idOf = { it.substringBefore("-") },
                maxClosingSessions = 3
            )
        }
        assertEquals(4, sessions.size) // 3 closing + 1 open
        assertTrue(sessions.last().isOpen)
        assertTrue(sessions.dropLast(1).none { it.isOpen })
    }

    @Test
    fun predictiveBackDisplayCornersSlideRevealScrimAndSurfacesAreContinuous() {
        // Physical display corner resolution & clamping
        assertEquals(84f, resolveDisplayCornerRadiusPx(null, 84f), 1e-4f)
        assertEquals(84f, resolveDisplayCornerRadiusPx(0f, 84f), 1e-4f)
        assertEquals(110f, resolveDisplayCornerRadiusPx(110f, 84f), 1e-4f)
        assertEquals(42f, resolveDisplayCornerRadiusPx(12f, 84f), 1e-4f)
        assertEquals(84f * 1.85f, resolveDisplayCornerRadiusPx(400f, 84f), 1e-3f)

        // Detached corners stay 0 while idle and start at display corner once detached
        assertEquals(0f, computeDetachedCornerRadiusPx(0f, 108f, 120f), 1e-4f)
        assertTrue(computeDetachedCornerRadiusPx(0.05f, 108f, 120f) >= 108f)
        assertEquals(120f, computeDetachedCornerRadiusPx(1f, 108f, 120f), 1e-4f)

        val detachedWithDisplayCorner = computePredictiveBackTransform(
            widthPx = 1080f,
            heightPx = 2400f,
            rawProgress = 0.05f,
            swipeEdge = BackEventCompat.EDGE_LEFT,
            minScale = 0.85f,
            maxCornerPx = 120f,
            startCornerPx = 108f
        )
        assertTrue(detachedWithDisplayCorner.cornerRadiusPx >= 108f)

        // Settings slide-reveal progress & zero-jump commit handoff
        assertEquals(1f, computeSettingsSlideRevealProgress(1f, 0f), 1e-4f)
        assertEquals(0f, computeSettingsSlideRevealProgress(0f, 0f), 1e-4f)
        val midReveal = computeSettingsSlideRevealProgress(1f, 0.5f)
        val maxReveal = computeSettingsSlideRevealProgress(1f, 1f)
        assertEquals(1f - SETTINGS_BACK_MAX_REVEAL_FRACTION, maxReveal, 1e-4f)
        assertTrue(midReveal in maxReveal..1f)
        // Handoff: snapping subpageTransition to midReveal and backProgress to 0 reproduces exact same visual position
        assertEquals(midReveal, computeSettingsSlideRevealProgress(midReveal, 0f), 1e-4f)

        // Detail scrim continuity: zero flash on commit from predictive back or pull-to-dismiss
        val preCommitBackAlpha = computeDetailScrimAlpha(
            openProgress = 1f,
            dragFraction = 0f,
            backProgress = 0.8f,
            capturedCloseScrimScale = 1f,
            isOpen = true
        )
        val capturedBackScale = 1f - easePredictiveBackProgress(0.8f) * 0.68f
        val postCommitBackAlpha = computeDetailScrimAlpha(
            openProgress = 1f,
            dragFraction = 0f,
            backProgress = 0f,
            capturedCloseScrimScale = capturedBackScale,
            isOpen = false
        )
        assertEquals(preCommitBackAlpha, postCommitBackAlpha, 1e-4f)
        val closingLaterAlpha = computeDetailScrimAlpha(
            openProgress = 0.5f,
            dragFraction = 0f,
            backProgress = 0f,
            capturedCloseScrimScale = capturedBackScale,
            isOpen = false
        )
        assertTrue(closingLaterAlpha < postCommitBackAlpha)

        // Background depth & dark/AMOLED edge outline
        assertEquals(1f, computeBackgroundDepthScale(0f), 1e-4f)
        assertEquals(0.96f, computeBackgroundDepthScale(1f), 1e-4f)
        assertEquals(0f, predictiveBackEdgeOutlineAlpha(0f, isDarkTheme = true), 1e-4f)
        assertTrue(
            predictiveBackEdgeOutlineAlpha(0.5f, isDarkTheme = true) >
                predictiveBackEdgeOutlineAlpha(0.5f, isDarkTheme = false)
        )

        // Top-level Tab predictive back reveals live Library underneath & pulls Dock preview toward Tab 0
        val tabIdle = computeTabBackTransform(widthPx = 1080f, selectedTab = 2, rawProgress = 0f)
        assertEquals(0f, tabIdle.revealFraction, 1e-4f)
        assertEquals(0f, tabIdle.foregroundTranslationX, 1e-4f)
        assertTrue(tabIdle.backgroundTranslationX < 0f)
        assertEquals(2f, tabIdle.dockPreviewIndex, 1e-4f)

        val tabFull = computeTabBackTransform(widthPx = 1080f, selectedTab = 2, rawProgress = 1f)
        assertEquals(SETTINGS_BACK_MAX_REVEAL_FRACTION, tabFull.revealFraction, 1e-4f)
        assertEquals(1080f * SETTINGS_BACK_MAX_REVEAL_FRACTION, tabFull.foregroundTranslationX, 1e-2f)
        assertTrue(tabFull.backgroundTranslationX > tabIdle.backgroundTranslationX)
        assertTrue(tabFull.backgroundAlpha > tabIdle.backgroundAlpha)
        assertTrue(tabFull.scrimAlpha < tabIdle.scrimAlpha)
        assertTrue(tabFull.dockPreviewIndex in 0f..0.4f)

        // Confirmation dialog predictive back
        val dialogIdle = computeDialogBackTransform(rawProgress = 0f, maxTranslationYPx = 42f)
        assertEquals(1f, dialogIdle.scale, 1e-4f)
        assertEquals(0f, dialogIdle.translationY, 1e-4f)
        assertEquals(1f, dialogIdle.alpha, 1e-4f)

        val dialogFull = computeDialogBackTransform(rawProgress = 1f, maxTranslationYPx = 42f)
        assertEquals(0.90f, dialogFull.scale, 1e-4f)
        assertEquals(42f, dialogFull.translationY, 1e-4f)
        assertEquals(0.72f, dialogFull.alpha, 1e-4f)
    }

}
