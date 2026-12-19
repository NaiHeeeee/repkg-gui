package com.naihe.repkggui

import com.naihe.repkggui.core.InAppUpdater
import com.naihe.repkggui.core.UpdateChecker
import com.naihe.repkggui.core.UpdateDownloadState
import com.naihe.repkggui.core.UpdateError
import com.naihe.repkggui.core.UpdateException
import kotlinx.coroutines.runBlocking
import com.naihe.repkggui.core.UpdateProtocol
import com.naihe.repkggui.ui.settings.NoteBlock
import com.naihe.repkggui.ui.settings.NoteInline
import com.naihe.repkggui.ui.settings.NoteStyle
import com.naihe.repkggui.ui.settings.parseReleaseNotesMarkdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.URI

class UpdateProtocolTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun rateLimitedApkRequiresMatchingManifestAndTarget() {
        val hash = "ab".repeat(32)
        val name = "repkg-gui_1.5.0_android-arm64-v8a.apk"
        fun resolve(tag: String, arch: String = "arm64-v8a") = UpdateChecker.apkFromManifest(
            requireNotNull(UpdateChecker.parseReleaseTag(tag)), "$hash  $name", "1.4.1",
            UpdateChecker.UpdateTarget("android", listOf(arch))
        )
        for (tag in listOf("v1.5.0", "android-v1.5.0")) {
            val result = requireNotNull(resolve(tag))
            assertEquals(hash, result.sha256)
            assertEquals("${UpdateChecker.RELEASES_URL}/download/$tag/$name", result.downloadUrl)
        }
        assertNull(resolve("v1.5.1"))
        assertNull(resolve("windows-v1.5.0"))
        assertNull(resolve("v1.5.0", "x86_64"))
    }

    @Test
    fun packageCopyRejectsOversizedChunkBeforeWritingAndRejectsShortBody() {
        val bytes = ByteArray(65_537) { 42 }
        val output = ByteArrayOutputStream()
        val oversized = assertThrows(UpdateException::class.java) {
            InAppUpdater.copyPackage(ByteArrayInputStream(bytes), output, 65_536)
        }
        assertEquals(UpdateError.INVALID_SIZE, oversized.reason)
        assertEquals(65_536, output.size())

        val truncated = assertThrows(UpdateException::class.java) {
            InAppUpdater.copyPackage(ByteArrayInputStream(byteArrayOf(42)), ByteArrayOutputStream(), 2)
        }
        assertEquals(UpdateError.INVALID_SIZE, truncated.reason)
    }

    @Test
    fun packageCopyEnforcesHardLimitWithoutADeclaredSize() {
        var written = 0L
        val input = object : InputStream() {
            override fun read(): Int = error("Expected buffer reads")
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int = length
        }
        val output = object : java.io.OutputStream() {
            override fun write(value: Int) = error("Expected buffer writes")
            override fun write(buffer: ByteArray, offset: Int, length: Int) { written += length }
        }
        val error = assertThrows(UpdateException::class.java) {
            InAppUpdater.copyPackage(input, output, null)
        }
        assertEquals(UpdateError.INVALID_SIZE, error.reason)
        assertEquals(256L * 1024 * 1024, written)
    }

    @Test
    fun oversizedStagedApkIsRejectedBeforeHashing() {
        val cache = temporary.newFolder().canonicalFile
        val apk = File(cache, "oversized.apk")
        RandomAccessFile(apk, "rw").use { it.setLength(256L * 1024 * 1024 + 1) }
        val ready = UpdateDownloadState.Ready(apk, "v2.0.0", "0".repeat(64))

        val error = assertThrows(UpdateException::class.java) {
            InAppUpdater.verifyForInstall(cache, ready) { fail("Started hashing an oversized APK") }
        }
        assertEquals(UpdateError.INVALID_SIZE, error.reason)
    }

    @Test
    fun stagedApkGrowthBeyondExpectedSizeIsRejectedDuringHashing() {
        val cache = temporary.newFolder().canonicalFile
        val apk = File(cache, "growing.apk").apply { writeText("abc") }
        val error = assertThrows(UpdateException::class.java) {
            InAppUpdater.isVerified(cache, apk, "0".repeat(64), expectedSize = 3) {
                apk.appendText("d")
            }
        }
        assertEquals(UpdateError.INVALID_SIZE, error.reason)
    }

    @Test
    fun republishedApkUsesADistinctCachePathForTheSameTagAndName() {
        val cache = temporary.newFolder()
        val tag = "v2.0.0-android"
        val name = "repkg-gui.apk"
        val first = InAppUpdater.cachedApk(cache, tag, name, "a".repeat(64))
        val republished = InAppUpdater.cachedApk(cache, tag, name, "b".repeat(64))

        assertEquals(File(cache, "v2.0.0-android_aaaaaaaaaaaa_repkg-gui.apk"), first)
        assertEquals(File(cache, "v2.0.0-android_bbbbbbbbbbbb_repkg-gui.apk"), republished)
    }

    @Test
    fun missingApkAndVerificationIOExceptionClearInstallRetry() = runBlocking {
        val cache = temporary.newFolder()
        val apk = File(cache, "update.apk").apply { writeText("abc") }
        val expected = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        val ready = UpdateDownloadState.Ready(apk, "v2.0.0", expected)

        val ioFailure = InAppUpdater.handOff(ready) {
            InAppUpdater.verifyForInstall(cache, ready) { throw IOException("test read failure") }
            val launch: () -> Unit = { fail("Unreadable APK was handed to the installer") }
            launch
        }
        assertEquals(UpdateDownloadState.Error(UpdateError.INVALID_PACKAGE), ioFailure)
        assertTrue(apk.delete())
        val missing = InAppUpdater.handOff(ready) {
            InAppUpdater.verifyForInstall(cache, ready)
            val launch: () -> Unit = { fail("Missing APK was handed to the installer") }
            launch
        }
        assertEquals(UpdateDownloadState.Error(UpdateError.INVALID_PACKAGE), missing)
    }

    @Test
    fun githubUpdateUrlsRequireHttpsOfficialHostsAndExactRepositoryPath() {
        assertTrue(UpdateProtocol.isAllowed(URI("https://release-assets.githubusercontent.com/asset")))
        assertFalse(UpdateProtocol.isAllowed(URI("http://github.com/asset")))
        assertFalse(UpdateProtocol.isAllowed(URI("https://github.com.evil.test/asset")))
        assertFalse(UpdateProtocol.isAllowed(URI("https://user@github.com/asset")))
        assertFalse(UpdateProtocol.isAllowed(URI("https://github.com:8443/asset")))
        val prefix = "https://github.com/NaiHeeeee/repkg-gui/releases/download/v1.4.0"
        for (name in listOf("app.apk", "SHA256SUMS.txt")) {
            assertTrue(UpdateProtocol.isReleaseAssetUrl("$prefix/$name", "v1.4.0", name))
        }
        for (invalid in listOf(
            "https://github.com/other/repkg-gui/releases/download/v1.4.0/app.apk",
            "https://github.com/other/../NaiHeeeee/repkg-gui/releases/download/v1.4.0/app.apk",
            "https://github.com/other/%2e%2e/NaiHeeeee/repkg-gui/releases/download/v1.4.0/app.apk",
            "https://github.com/NaiHeeeee/repkg-gui/releases/download/V1.4.0/app.apk",
            "https://github.com/NaiHeeeee/repkg-gui/Releases/download/v1.4.0/app.apk",
            "$prefix/App.apk",
            "$prefix/app.apk?override=true",
            "$prefix/app.apk#fragment"
        )) {
            assertFalse(invalid, UpdateProtocol.isReleaseAssetUrl(invalid, "v1.4.0", "app.apk"))
        }
        assertFalse(UpdateProtocol.isReleaseAssetUrl("$prefix/app.apk", "v1.4.0", "../app.apk"))
    }

    @Test
    fun compatibleAssetProvidesNormalizedDigestSizeAndCleanNotes() {
        val hash = "AB".repeat(32)
        val tag = "android-v1.3.0"
        val name = "repkg-gui_android-arm64-v8a.apk"
        val url = "https://github.com/NaiHeeeee/repkg-gui/releases/download/$tag/$name"
        val release = UpdateChecker.GithubReleaseDto(
            tagName = tag,
            assets = listOf(
                UpdateChecker.GithubAssetDto("repkg-gui_android-universal.apk"),
                UpdateChecker.GithubAssetDto(name, url, 64L, "sha256:$hash")
            ),
            body = """
                <div align="center">Header</div>
                ## Changes
                <details><summary>More</summary>
                - Fix extraction
                </details>
                <table><tr>Downloads</tr></table>
                [![Downloads](https://img.shields.io/github/downloads/repo/total)](release)
                ---
                **Full Changelog**: link
            """.trimIndent()
        )
        val result = requireNotNull(UpdateChecker.selectLatestRelease(
            listOf(release), "1.2.0", UpdateChecker.UpdateTarget("android", listOf("arm64-v8a"))
        ))
        assertEquals(tag, result.tag)
        assertEquals("v1.3.0", result.version)
        assertEquals(name, result.assetName)
        assertEquals(64L, result.assetSize)
        assertEquals(url, result.downloadUrl)
        assertEquals(hash.lowercase(), result.sha256)
        assertEquals("## Changes\nMore\n- Fix extraction", result.releaseNotes)
    }

    @Test
    fun generatedBilingualReleaseNotesPreserveMarkdownAndDecodeEntities() {
        val fixture = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "tests/fixtures/release-notes.generated.md") }
            .first { it.isFile }
        assertEquals(
            "### 修复\n- **下载** & 校验\n  - `SHA256SUMS.txt`\n\nEnglish Changelog\n\n### Fixes\n- [Guide](https://example.org/guide)\n\nUse <pkg> \"now\" 'and' later\nNext line",
            UpdateProtocol.cleanReleaseNotes(fixture.readText())
        )
    }

    @Test
    fun releaseMarkdownParsesHeadingsNestedListsAndSafeLinks() {
        val blocks = parseReleaseNotesMarkdown(
            """
                ## Updates
                ### Details
                #### More
                - **Fix** `.tex`
                  * [Guide](https://example.org/guide_(notes))
                ---
                <script>alert(1)</script> [Unsafe](javascript:alert(1)) [HTTP](http://example.org)
            """.trimIndent()
        )
        assertEquals(listOf(2, 3, 4), blocks.take(3).map { (it as NoteBlock.Heading).level })
        assertEquals(listOf("Updates", "Details", "More"), blocks.take(3).map {
            (it as NoteBlock.Heading).content.single().text
        })
        assertEquals(NoteBlock.ListItem(0, listOf(
            NoteInline(NoteStyle.BOLD, "Fix"),
            NoteInline(NoteStyle.TEXT, " "),
            NoteInline(NoteStyle.CODE, ".tex")
        )), blocks[3])
        assertEquals(NoteBlock.ListItem(1, listOf(
            NoteInline(NoteStyle.LINK, "Guide", "https://example.org/guide_(notes)")
        )), blocks[4])
        assertEquals(NoteBlock.Divider, blocks[5])
        assertEquals(NoteBlock.Paragraph(listOf(
            NoteInline(NoteStyle.TEXT, "<script>alert(1)</script> "),
            NoteInline(NoteStyle.TEXT, "Unsafe"),
            NoteInline(NoteStyle.TEXT, " "),
            NoteInline(NoteStyle.TEXT, "HTTP")
        )), blocks[6])
    }

    @Test
    fun checksumManifestRequiresExactAssetAndRejectsConflictingDigests() {
        val first = "AB".repeat(32)
        val second = "cd".repeat(32)
        val manifest = "$second  app.apk.old\r\n$first *app.apk\r\n"
        assertEquals(first.lowercase(), UpdateProtocol.manifestSha256(manifest, "app.apk"))
        assertNull(UpdateProtocol.manifestSha256(manifest, "App.apk"))
        assertNull(UpdateProtocol.manifestSha256("$manifest$second  app.apk", "app.apk"))
        assertNull(UpdateProtocol.manifestSha256("${"z".repeat(64)}  app.apk", "app.apk"))
    }

    @Test
    fun stagedApkMustMatchSha256AndBeDirectlyInsideUpdateCache() {
        val cache = temporary.newFolder("apk_updates").canonicalFile
        val apk = File(cache, "android-v1.3.0_app.apk").apply { writeText("abc") }
        val expected = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        assertTrue(InAppUpdater.isVerified(cache, apk, expected))
        assertFalse(InAppUpdater.isVerified(cache, apk, ""))
        assertFalse(InAppUpdater.isVerified(cache, apk, "0".repeat(64)))
        val outside = temporary.newFile("outside.apk").apply { writeText("abc") }
        assertFalse(InAppUpdater.isVerified(cache, outside, expected))
        apk.writeText("changed")
        assertFalse(InAppUpdater.isVerified(cache, apk, expected))
    }
}
