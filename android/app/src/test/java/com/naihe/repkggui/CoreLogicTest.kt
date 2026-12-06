package com.naihe.repkggui

import com.naihe.repkggui.core.AgeRatingFilter
import com.naihe.repkggui.core.AppLanguage
import com.naihe.repkggui.core.AppSettings
import com.naihe.repkggui.core.ExtractFilterMode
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
import com.naihe.repkggui.ui.theme.colorSaturation
import com.naihe.repkggui.ui.theme.contrastRatio
import com.naihe.repkggui.ui.theme.deriveSeedColorScheme
import com.naihe.repkggui.ui.theme.formatHexRgb
import com.naihe.repkggui.ui.theme.parseHexColorOrNull
import com.naihe.repkggui.ui.theme.rgbToHsl
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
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
            for (name in listOf(null, "", "wallpaper", "wallpaper.pkg.exe", "wallpaper.tex")) {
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
            assertEquals(setOf("one.PKG", "two.mpkg"), root.list()!!.asList().toSet())
            assertEquals("one", File(root, "one.PKG").readText())
            assertEquals("two", File(root, "two.mpkg").readText())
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
    fun customThemePaletteDerivationAndHexParsingGuaranteeContrast() {
        assertEquals(0xFF2B6CB0.toInt(), parseHexColorOrNull("#2b6cb0"))
        assertEquals(0xFF2B6CB0.toInt(), parseHexColorOrNull("2B6CB0"))
        assertNull(parseHexColorOrNull("#12345"))
        assertNull(parseHexColorOrNull("#GGGGGG"))
        assertEquals("#2B6CB0", formatHexRgb(0xFF2B6CB0.toInt()))

        val testSeeds = listOf(
            Color(0xFF2196F3), // Blue
            Color(0xFF2F7D57), // Green
            Color(0xFF6D4CC2), // Violet
            Color(0xFFC2436B), // Rose
            Color(0xFFB7791F)  // Amber
        )
        for (seed in testSeeds) {
            val light = deriveSeedColorScheme(seed, isDark = false)
            assertTrue(colorSaturation(light.primary) >= 0.40f)
            assertTrue(contrastRatio(light.primary, light.onPrimary) >= 4.5f)

            val dark = deriveSeedColorScheme(seed, isDark = true)
            assertTrue(rgbToHsl(dark.primary)[1] >= 0.40f)
            assertTrue(contrastRatio(dark.primary, dark.onPrimary) >= 4.5f)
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
        assertTrue(UpdateChecker.isNewerVersion("1.1.0", "1.1.1"))
        assertTrue(UpdateChecker.isNewerVersion("1.1.0", "v2.0.0"))
        assertFalse(UpdateChecker.isNewerVersion("1.1.0", "v1.1.0"))
        assertFalse(UpdateChecker.isNewerVersion("1.2.0", "v1.1.9"))
        assertFalse(UpdateChecker.isNewerVersion("1.1.0", "1.1.0-beta.1"))
    }

    @Test
    fun settings_parseExtensionsAndRoundTripWireEnums() {
        val settings = AppSettings(filterExts = ".PNG, jpg; mp4  .gif, png")
        assertEquals(listOf("png", "jpg", "mp4", "gif"), settings.parsedFilterExts())

        ThemeMode.entries.forEach { assertEquals(it, ThemeMode.fromWire(it.wireValue)) }
        AppLanguage.entries.forEach { assertEquals(it, AppLanguage.fromWire(it.wireValue)) }
        ExtractFilterMode.entries.forEach { assertEquals(it, ExtractFilterMode.fromWire(it.wireValue)) }
    }

    @Test
    fun storageAccess_filtersExtensionsSanitizesAndScansRecursively() {
        assertTrue(StorageAccess.isSupportedExtractFile("scene.MPKG"))
        assertTrue(StorageAccess.isSupportedExtractFile("scene.pkg"))
        assertTrue(StorageAccess.isSupportedExtractFile("tex/bg.tex"))
        assertFalse(StorageAccess.isSupportedExtractFile("readme.txt"))

        assertTrue(StorageAccess.isSupportedLibraryFile("wall.mpkg"))
        assertFalse(StorageAccess.isSupportedLibraryFile("bg.tex"))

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

}
