package com.naihe.repkggui

import com.naihe.repkggui.core.AppSettings
import com.naihe.repkggui.core.ExtractedTexOutput
import com.naihe.repkggui.core.ExtractedWallpaperStore
import com.naihe.repkggui.core.ImportFileSyncException
import com.naihe.repkggui.core.ManagedWallpaperFiles
import com.naihe.repkggui.core.ManagedWallpaperMetadata
import com.naihe.repkggui.core.PackageImportOutcome
import com.naihe.repkggui.core.PackageInspectionDto
import com.naihe.repkggui.core.StorageAccess
import com.naihe.repkggui.core.WallpaperItem
import com.naihe.repkggui.core.WallpaperPreviewCandidate
import com.naihe.repkggui.core.WallpaperProjectJson
import com.naihe.repkggui.core.WallpaperRepository
import com.naihe.repkggui.core.orderedPreviews
import com.naihe.repkggui.root.RootScannedFileDto
import com.naihe.repkggui.service.LibraryImportCoordinator
import com.naihe.repkggui.service.LibraryImportJobItem
import com.naihe.repkggui.service.LibraryImportState
import com.naihe.repkggui.service.deleteAfterDurableImport
import com.naihe.repkggui.service.recordDeletion
import com.naihe.repkggui.service.recordOutcome
import com.naihe.repkggui.service.waitForImportInput
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryImportAndPreviewTest {
    @Test
    fun timeoutKeepsBatchRunningAndPublishesCommittedCountsAtFinish() = runBlocking {
        val jobs = listOf(LibraryImportJobItem.LibraryItem(
            WallpaperItem(
                id = "source",
                filePath = "/scan/scene.pkg",
                fileName = "scene.pkg",
                title = "Scene",
                description = null,
                type = null,
                contentRating = "Everyone",
                tags = emptyList(),
                previewPath = null,
                fileSize = 1,
                lastModified = 0,
                entryCount = 1,
                texCount = 0,
                isMpkg = false,
                isManaged = false
            )
        ))
        val settings = AppSettings(managedLibraryDir = "/managed")
        try {
            assertTrue(LibraryImportCoordinator.startImport(jobs, settings) {})
            val batch = checkNotNull(LibraryImportCoordinator.batch)
            val completion = async(start = CoroutineStart.UNDISPATCHED) {
                LibraryImportCoordinator.completedBatches.first()
            }
            LibraryImportCoordinator.update(batch) { it.recordOutcome(PackageImportOutcome.IMPORTED) }
            val deleted = deleteAfterDurableImport(
                isCancelled = { batch.cancelled },
                sync = {},
                delete = {
                    LibraryImportCoordinator.timeout(batch, "Timeout")
                    assertTrue(LibraryImportCoordinator.state.value.isRunning)
                    assertFalse(LibraryImportCoordinator.startImport(jobs, settings) {})
                    assertFalse(completion.isCompleted)
                    true
                }
            )
            assertEquals(true, deleted)
            LibraryImportCoordinator.update(batch) { it.recordDeletion(checkNotNull(deleted)) }
            LibraryImportCoordinator.finish(batch)
            val final = completion.await()
            assertTrue(final.cancelled)
            assertFalse(final.isRunning)
            assertEquals(1, final.importedCount)
            assertEquals(1, final.deletedSourceCount)
            assertEquals("Timeout", final.batchError)
        } finally {
            LibraryImportCoordinator.batch?.let { LibraryImportCoordinator.finish(it) }
            LibraryImportCoordinator.dismissResult()
        }
    }

    @Test
    fun batchFailureIsAnErrorEvenWithoutPerFileFailures() {
        val state = LibraryImportState(completed = true, batchError = "Settings unavailable")
        assertTrue(state.hasErrors())
        assertFalse(state.copy(batchError = null).hasErrors())
    }

    @Test
    fun stalledDocumentPollStopsWhenCancelled() {
        var polls = 0
        assertThrows(CancellationException::class.java) {
            waitForImportInput(isCancelled = { polls == 2 }) {
                polls++
                false
            }
        }
        assertEquals(2, polls)
    }

    @Test
    fun newImportDirectoriesSyncEachParentAndRemoveFailedEmptyChain() {
        val root = Files.createTempDirectory("import-directory").toFile()
        try {
            val target = root.resolve("new/library")
            val synced = mutableListOf<java.io.File>()
            assertThrows(ImportFileSyncException::class.java) {
                ManagedWallpaperFiles.createDurableImportDirectory(target) {
                    synced.add(it)
                    if (it == target.parentFile) throw IOException("sync failed")
                }
            }
            assertEquals(listOf(root, target.parentFile), synced)
            assertFalse(target.parentFile!!.exists())
            synced.clear()
            ManagedWallpaperFiles.createDurableImportDirectory(target) { synced.add(it) }
            assertEquals(listOf(root, target.parentFile), synced)
            assertTrue(target.isDirectory)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun projectMetadataRemainsPerFileAndRejectsReplacedPackage() {
        val root = Files.createTempDirectory("import-metadata").toFile()
        try {
            val mature = root.resolve("one.pkg").apply { writeText("one") }
            val everyone = root.resolve("two.pkg").apply { writeText("two") }
            val project = WallpaperProjectJson(description = "Original description", contentrating = "Mature", tags = listOf("Art"))
            ManagedWallpaperMetadata.write(mature, project)
            assertEquals(project, ManagedWallpaperMetadata.read(mature))
            assertNull(ManagedWallpaperMetadata.read(everyone))
            mature.writeText("replacement contents")
            assertNull(ManagedWallpaperMetadata.read(mature))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun extractedTexProvenancePersistsPastSampleLimit() {
        val root = Files.createTempDirectory("tex-provenance").toFile()
        try {
            val index = root.resolve("records.json")
            val paths = (1..10).map { root.resolve("$it.tex").apply { writeText("texture") }.canonicalPath }
            ExtractedWallpaperStore(index).recordExtraction(root.resolve("source.pkg").path, root.path, root.path, paths)
            val reopened = ExtractedWallpaperStore(index).apply { loadIfNeeded() }
            assertEquals(paths.toSet(), reopened.records.value.values.single().texOutputs.keys)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun cancellationDuringSyncSkipsDeletionAndPreservesImportCount() = runBlocking {
        var cancelled = false
        val imported = LibraryImportState().recordOutcome(PackageImportOutcome.IMPORTED)
        val deleted = deleteAfterDurableImport(
            isCancelled = { cancelled },
            sync = { cancelled = true },
            delete = { error("Deletion started after cancellation") }
        )
        assertNull(deleted)
        assertEquals(1, imported.importedCount)
        assertEquals(0, imported.deletedSourceCount)
        assertEquals(0, imported.deleteSourceFailedCount)
    }

    @Test
    fun syncFailurePreventsDeletionAndCountsAsDeleteFailure() = runBlocking {
        val imported = LibraryImportState().recordOutcome(PackageImportOutcome.DUPLICATE)
        val deleted = deleteAfterDurableImport(
            isCancelled = { false },
            sync = { throw IOException("sync failed") },
            delete = { error("Deletion started without a durable destination") }
        )
        assertEquals(false, deleted)
        val final = imported.recordDeletion(checkNotNull(deleted))
        assertEquals(1, final.duplicateCount)
        assertEquals(0, final.deletedSourceCount)
        assertEquals(1, final.deleteSourceFailedCount)
    }

    @Test
    fun rootScanSkipsExtractedTexAndKeepsManagedTexAndPackages() {
        val output = "/data/user/0/other/output"
        val managed = "$output/managed"
        val known = listOf("$output/extracted/Hero.TEX", "$managed/Hero.TEX", "$output/Hero.pkg")
            .associateWith { ExtractedTexOutput(1, 1) }
        fun skips(path: String) = WallpaperRepository.shouldSkipRootScannedFile(
            RootScannedFileDto(path, path.substringAfterLast('/'), 1, 1), known, managed
        )
        assertTrue(skips("$output/extracted/Hero.TEX"))
        assertFalse(skips("$managed/Hero.TEX"))
        assertFalse(skips("$output/Hero.pkg"))
        assertFalse(skips("$output/extracted/Standalone.TEX"))
        assertFalse(skips("${output}-archive/Hero.tex"))
    }

    @Test
    fun orderedPreviewCandidatesFallBackPastBrokenTexToPng() {
        val inspection = PackageInspectionDto(
            embeddedPreviewEntry = "background.tex",
            previewCandidates = listOf("background.tex", "cover.png", "extra.jpg")
        )
        val sibling = WallpaperPreviewCandidate("sibling.jpg", embedded = false)
        assertEquals(listOf("sibling.jpg", "background.tex", "cover.png", "extra.jpg"),
            inspection.orderedPreviews(isMpkg = false, sibling).map { it.entry })
        assertEquals(listOf("background.tex", "sibling.jpg", "cover.png", "extra.jpg"),
            inspection.orderedPreviews(isMpkg = true, sibling).map { it.entry })
        val attempted = mutableListOf<String>()
        val result = inspection.orderedPreviews(isMpkg = true, sibling = null).firstNotNullOfOrNull {
            attempted.add(it.entry)
            it.entry.takeIf { name -> name == "cover.png" }
        }
        assertEquals("cover.png", result)
        assertEquals(listOf("background.tex", "cover.png"), attempted)
    }

    @Test
    fun videoFallbackDimensionsFitWithinLongEdgeWithoutUpscaling() {
        assertEquals(720 to 405, StorageAccess.videoThumbnailSize(1920, 1080, 720))
        assertEquals(405 to 720, StorageAccess.videoThumbnailSize(1080, 1920, 720))
        assertEquals(1 to 720, StorageAccess.videoThumbnailSize(1, 4000, 720))
        assertEquals(128 to 72, StorageAccess.videoThumbnailSize(128, 72, 720))
    }
}
