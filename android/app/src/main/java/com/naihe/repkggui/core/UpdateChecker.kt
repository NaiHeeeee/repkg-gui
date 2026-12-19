package com.naihe.repkggui.core

import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.Locale

object UpdateChecker {
    const val REPO_URL = "https://github.com/naiheeeee/repkg-gui"
    const val RELEASES_URL = "https://github.com/naiheeeee/repkg-gui/releases"
    const val RELEASES_LATEST_URL = "https://github.com/naiheeeee/repkg-gui/releases/latest"
    private const val API_RELEASES_URL =
        "https://api.github.com/repos/naiheeeee/repkg-gui/releases?per_page=20"

    private val KNOWN_PLATFORMS = setOf(
        "windows",
        "android",
        "macos",
        "linux",
        "ios",
        "harmonyos"
    )

    private val IGNORED_ASSET_SUFFIXES = listOf(
        ".sha256",
        ".sha512",
        ".md5",
        ".sig",
        ".asc",
        ".txt",
        ".json",
        ".yml",
        ".yaml",
        ".blockmap",
        ".pdb",
        ".symbols"
    )

    private val SEMVER_REGEX = Regex("^v?(\\d+)\\.(\\d+)\\.(\\d+)(?:-([^+]+))?(?:\\+.*)?$", RegexOption.IGNORE_CASE)
    private val SAFE_TAG_REGEX = Regex("^[A-Za-z0-9._~-]+$")
    private val PLATFORM_SLUG_REGEX = Regex("^[a-z][a-z0-9]*$")
    private val TOKEN_SPLIT_REGEX = Regex("[^a-z0-9]+")

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }
    private val cacheLock = Any()
    private var cachedEtag: String? = null
    private var cachedReleases: List<GithubReleaseDto> = emptyList()

    data class UpdateTarget(
        val platform: String,
        val arches: List<String>
    )

    data class SemVer(
        val major: Int,
        val minor: Int,
        val patch: Int
    ) : Comparable<SemVer> {
        override fun compareTo(other: SemVer): Int {
            if (major != other.major) return major.compareTo(other.major)
            if (minor != other.minor) return minor.compareTo(other.minor)
            return patch.compareTo(other.patch)
        }

        fun display(): String = "v$major.$minor.$patch"
    }

    data class ParsedReleaseTag(
        val rawTag: String,
        val platform: String?,
        val version: SemVer,
        val prerelease: Boolean
    )

    @Serializable
    data class GithubAssetDto(
        val name: String = "",
        @SerialName("browser_download_url") val browserDownloadUrl: String = "",
        val size: Long = 0L,
        val digest: String? = null
    )

    @Serializable
    data class GithubReleaseDto(
        @SerialName("tag_name") val tagName: String = "",
        val draft: Boolean = false,
        val prerelease: Boolean = false,
        val assets: List<GithubAssetDto> = emptyList(),
        val body: String = ""
    )

    sealed class CheckResult {
        data object Idle : CheckResult()
        data class Checking(val previous: UpdateAvailable?) : CheckResult()
        data class UpToDate(val currentVersion: String) : CheckResult()
        data class UpdateAvailable(
            val latestTag: String,
            val releaseUrl: String,
            val displayVersion: String = latestTag,
            val assetName: String? = null,
            val assetSize: Long = 0L,
            val downloadUrl: String? = null,
            val sha256: String? = null,
            val releaseNotes: String = "",
            val checksumFetchFailed: Boolean = false
        ) : CheckResult() {
            val tag: String get() = latestTag
            val version: String get() = displayVersion
        }
        data class Failed(val reason: String, val previous: UpdateAvailable? = null) : CheckResult()

        val available: UpdateAvailable?
            get() = when (this) {
                is UpdateAvailable -> this
                is Checking -> previous
                is Failed -> previous
                else -> null
            }
    }

    fun defaultAndroidTarget(): UpdateTarget {
        val detected = runCatching { Build.SUPPORTED_ABIS?.toList() }
            .getOrNull()
            .orEmpty()
            .mapNotNull { canonicalArch("android", it) }
            .distinct()
        return UpdateTarget(
            platform = "android",
            arches = detected.ifEmpty { listOf("arm64-v8a") }
        )
    }

    suspend fun checkLatest(
        currentVersion: String,
        target: UpdateTarget = defaultAndroidTarget()
    ): CheckResult = withContext(Dispatchers.IO) {
        runCatching {
            val etag = synchronized(cacheLock) { cachedEtag }
            val headers = buildMap {
                put("Accept", "application/vnd.github+json")
                put("User-Agent", "RePKG-GUI-Android/$currentVersion")
                if (!etag.isNullOrBlank()) {
                    put("If-None-Match", etag)
                }
            }
            val conn = UpdateProtocol.open(API_RELEASES_URL, headers = headers)
            try {
                val code = conn.responseCode
                if (code == HttpURLConnection.HTTP_NOT_MODIFIED) {
                    val snapshot = synchronized(cacheLock) { cachedReleases }
                    return@withContext enrichResult(snapshot, currentVersion, target)
                }
                if (code in 200..299) {
                    val newEtag = conn.getHeaderField("ETag")?.trim()?.takeIf { it.isNotEmpty() }
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val releases = json.decodeFromString<List<GithubReleaseDto>>(body)
                    synchronized(cacheLock) {
                        cachedEtag = newEtag
                        cachedReleases = releases
                    }
                    return@withContext enrichResult(releases, currentVersion, target)
                }
                if (code == HttpURLConnection.HTTP_FORBIDDEN || code == 429) {
                    val snapshot = synchronized(cacheLock) { cachedReleases }
                    if (snapshot.isNotEmpty()) {
                        return@withContext enrichResult(snapshot, currentVersion, target)
                    }
                    val headTag = fetchHeadLatestTag(currentVersion)
                    if (headTag != null) {
                        val fallback = evaluateHeadFallbackTag(headTag, currentVersion, target, "HTTP $code")
                        if (fallback is CheckResult.UpToDate) return@withContext fallback
                        val parsed = parseReleaseTag(headTag)
                        if (parsed != null && !parsed.prerelease &&
                            (parsed.platform == null || parsed.platform == target.platform)
                        ) {
                            val manifest = try {
                                UpdateProtocol.fetchManifest("$RELEASES_URL/download/$headTag/SHA256SUMS.txt")
                            } catch (_: IOException) {
                                return@withContext fallback
                            }
                            return@withContext apkFromManifest(parsed, manifest, currentVersion, target) ?: fallback
                        }
                        return@withContext fallback
                    }
                }
                CheckResult.Failed("HTTP $code")
            } finally {
                conn.disconnect()
            }
        }.getOrElse { err ->
            if (err is CancellationException) throw err
            CheckResult.Failed(err.message ?: "Network error")
        }
    }

    internal fun canonicalPlatform(raw: String): String? {
        val lower = raw.trim().lowercase(Locale.ROOT)
        if (lower.isEmpty()) return null
        return when (lower) {
            "windows", "win", "win32", "win64" -> "windows"
            "android" -> "android"
            "macos", "darwin", "osx", "mac" -> "macos"
            "linux" -> "linux"
            "ios" -> "ios"
            "harmonyos", "ohos" -> "harmonyos"
            else -> lower.takeIf { PLATFORM_SLUG_REGEX.matches(it) }
        }
    }

    internal fun canonicalArch(platform: String, raw: String): String? {
        val lower = raw.trim().lowercase(Locale.ROOT)
        if (platform == "android") {
            return when (lower) {
                "arm64-v8a", "arm64", "aarch64" -> "arm64-v8a"
                "armeabi-v7a", "armv7", "armeabi", "arm32" -> "armeabi-v7a"
                "x86_64", "x64", "amd64" -> "x86_64"
                "x86", "i386", "i686" -> "x86"
                "universal", "all" -> "universal"
                else -> null
            }
        }
        return when (lower) {
            "x86_64", "x64", "amd64", "win64" -> "x64"
            "aarch64", "arm64" -> "arm64"
            "x86", "i386", "i686", "win32" -> "x86"
            "universal", "fat" -> "universal"
            else -> null
        }
    }

    internal fun parseSemverStrict(raw: String): Pair<SemVer, Boolean>? {
        val match = SEMVER_REGEX.matchEntire(raw.trim()) ?: return null
        val major = match.groupValues[1].toIntOrNull() ?: return null
        val minor = match.groupValues[2].toIntOrNull() ?: return null
        val patch = match.groupValues[3].toIntOrNull() ?: return null
        val prerelease = match.groupValues[4].isNotEmpty()
        return SemVer(major, minor, patch) to prerelease
    }

    internal fun parseReleaseTag(rawTag: String): ParsedReleaseTag? {
        val tag = rawTag.trim()
        if (tag.isEmpty()) return null
        parseSemverStrict(tag)?.let { (version, prerelease) ->
            return ParsedReleaseTag(
                rawTag = tag,
                platform = null,
                version = version,
                prerelease = prerelease
            )
        }
        val dash = tag.indexOf('-')
        if (dash <= 0) return null
        val platform = canonicalPlatform(tag.substring(0, dash)) ?: return null
        val rest = tag.substring(dash + 1)
        if (!rest.startsWith('v') && !rest.startsWith('V')) return null
        val (version, prerelease) = parseSemverStrict(rest) ?: return null
        return ParsedReleaseTag(
            rawTag = tag,
            platform = platform,
            version = version,
            prerelease = prerelease
        )
    }

    internal fun isSafeReleaseTag(tag: String): Boolean =
        tag.isNotEmpty() && tag != "." && tag != ".." && SAFE_TAG_REGEX.matches(tag)

    internal fun buildReleaseTagUrl(tag: String): String? =
        if (isSafeReleaseTag(tag)) "$RELEASES_URL/tag/$tag" else null

    internal fun isNewerVersion(current: String, candidate: String): Boolean {
        val (curVer, _) = parseSemverStrict(current) ?: return false
        val parsed = parseReleaseTag(candidate) ?: return false
        if (parsed.prerelease) return false
        return parsed.version > curVer
    }

    private fun containsToken(haystack: String, needle: String): Boolean =
        haystack.split(TOKEN_SPLIT_REGEX).any { it == needle }

    private fun detectExplicitPlatforms(lowerName: String): List<String> {
        val checks = listOf(
            "windows" to listOf("windows", "win", "win32", "win64"),
            "android" to listOf("android"),
            "macos" to listOf("macos", "darwin", "osx", "mac"),
            "linux" to listOf("linux"),
            "ios" to listOf("ios"),
            "harmonyos" to listOf("harmonyos", "ohos")
        )
        return buildList {
            for ((platform, aliases) in checks) {
                if (aliases.any { containsToken(lowerName, it) }) add(platform)
            }
        }
    }

    private fun detectExplicitArches(platform: String, lowerName: String): List<String> {
        val found = LinkedHashSet<String>()
        if (platform == "android") {
            if ("arm64-v8a" in lowerName || "arm64_v8a" in lowerName) found.add("arm64-v8a")
            if ("armeabi-v7a" in lowerName || "armeabi_v7a" in lowerName) found.add("armeabi-v7a")
            if ("x86_64" in lowerName || "x86-64" in lowerName) found.add("x86_64")
        } else if ("x86_64" in lowerName || "x86-64" in lowerName) {
            found.add("x64")
        }
        for (token in lowerName.split(TOKEN_SPLIT_REGEX)) {
            if (token.isEmpty()) continue
            canonicalArch(platform, token)?.let { found.add(it) }
        }
        return found.toList()
    }

    private fun assetMatchesPlatform(lowerName: String, platform: String): Boolean {
        if (IGNORED_ASSET_SUFFIXES.any { lowerName.endsWith(it) }) return false
        val explicit = detectExplicitPlatforms(lowerName)
        if (explicit.isNotEmpty() && platform !in explicit) return false

        return when (platform) {
            "windows" -> lowerName.endsWith(".exe") || lowerName.endsWith(".msi") || lowerName.endsWith(".zip")
            "android" -> lowerName.endsWith(".apk")
            "macos" -> lowerName.endsWith(".dmg") ||
                lowerName.endsWith(".pkg") ||
                lowerName.endsWith(".app.tar.gz") ||
                (lowerName.endsWith(".zip") && "macos" in explicit)
            "linux" -> lowerName.endsWith(".appimage") ||
                lowerName.endsWith(".deb") ||
                lowerName.endsWith(".rpm") ||
                ((lowerName.endsWith(".tar.gz") || lowerName.endsWith(".tar.xz")) &&
                    !lowerName.endsWith(".app.tar.gz") &&
                    "linux" in explicit)
            "ios" -> lowerName.endsWith(".ipa")
            "harmonyos" -> lowerName.endsWith(".hap")
            else -> platform !in KNOWN_PLATFORMS && containsToken(lowerName, platform)
        }
    }

    private fun assetKindRank(lowerName: String, platform: String): Int = when (platform) {
        "windows" -> if (lowerName.endsWith(".exe") || lowerName.endsWith(".msi")) 2 else 1
        "macos" -> if (lowerName.endsWith(".dmg") || lowerName.endsWith(".pkg")) 2 else 1
        "linux" -> if (lowerName.endsWith(".appimage")) 2 else 1
        else -> 1
    }

    internal fun matchBestAsset(
        assets: List<GithubAssetDto>,
        target: UpdateTarget
    ): GithubAssetDto? {
        var bestArchRank = -1
        var bestKindRank = -1
        var bestAsset: GithubAssetDto? = null
        for (asset in assets) {
            val lower = asset.name.trim().lowercase(Locale.ROOT)
            if (lower.isEmpty() || !assetMatchesPlatform(lower, target.platform)) continue
            val detected = detectExplicitArches(target.platform, lower)
            val archRank = if (detected.isEmpty()) {
                10
            } else {
                val idx = target.arches.indexOfFirst { it in detected }
                when {
                    idx >= 0 -> 100 - idx
                    "universal" in detected -> 20
                    else -> continue
                }
            }
            val kindRank = assetKindRank(lower, target.platform)
            if (archRank > bestArchRank || (archRank == bestArchRank && kindRank > bestKindRank)) {
                bestArchRank = archRank
                bestKindRank = kindRank
                bestAsset = asset
            }
        }
        return bestAsset
    }

    internal fun selectLatestRelease(
        releases: List<GithubReleaseDto>,
        currentVersion: String,
        target: UpdateTarget = defaultAndroidTarget()
    ): CheckResult.UpdateAvailable? {
        val (current, _) = parseSemverStrict(currentVersion) ?: return null
        var bestVersion: SemVer? = null
        var bestScoped = false
        var bestResult: CheckResult.UpdateAvailable? = null

        for (release in releases) {
            if (release.draft || release.prerelease) continue
            val parsed = parseReleaseTag(release.tagName) ?: continue
            if (parsed.prerelease) continue
            if (parsed.platform != null && parsed.platform != target.platform) continue
            val asset = matchBestAsset(release.assets, target) ?: continue
            val url = buildReleaseTagUrl(parsed.rawTag) ?: continue
            if (parsed.version <= current) continue

            val scoped = parsed.platform != null
            val cmp = bestVersion?.let { parsed.version.compareTo(it) } ?: 1
            if (bestVersion == null || cmp > 0 || (cmp == 0 && scoped && !bestScoped)) {
                bestVersion = parsed.version
                bestScoped = scoped
                bestResult = CheckResult.UpdateAvailable(
                    latestTag = parsed.rawTag,
                    releaseUrl = url,
                    displayVersion = parsed.version.display(),
                    assetName = asset.name,
                    assetSize = asset.size.coerceAtLeast(0L),
                    downloadUrl = asset.browserDownloadUrl.takeIf {
                        UpdateProtocol.isReleaseAssetUrl(it, parsed.rawTag, asset.name)
                    },
                    sha256 = asset.digest?.takeIf { it.startsWith("sha256:") }?.substring(7)
                        ?.let(UpdateProtocol::normalizeSha256),
                    releaseNotes = UpdateProtocol.cleanReleaseNotes(release.body)
                )
            }
        }
        return bestResult
    }

    internal fun resolveResult(
        releases: List<GithubReleaseDto>,
        currentVersion: String,
        target: UpdateTarget = defaultAndroidTarget()
    ): CheckResult = selectLatestRelease(releases, currentVersion, target)
        ?: CheckResult.UpToDate(currentVersion)

    private fun enrichResult(
        releases: List<GithubReleaseDto>,
        currentVersion: String,
        target: UpdateTarget
    ): CheckResult {
        val result = resolveResult(releases, currentVersion, target)
        if (result !is CheckResult.UpdateAvailable || result.sha256 != null || result.downloadUrl == null) {
            return result
        }
        val manifest = releases.firstOrNull { it.tagName == result.tag }?.assets
            ?.firstOrNull { it.name == "SHA256SUMS.txt" } ?: return result
        val url = manifest.browserDownloadUrl
        if (!UpdateProtocol.isReleaseAssetUrl(url, result.tag, manifest.name)) return result
        return try {
            val manifestText = UpdateProtocol.fetchManifest(url)
            result.copy(sha256 = UpdateProtocol.manifestSha256(manifestText, result.assetName.orEmpty()))
        } catch (_: IOException) {
            result.copy(checksumFetchFailed = true)
        }
    }

    internal fun apkFromManifest(
        tag: ParsedReleaseTag,
        manifest: String,
        currentVersion: String,
        target: UpdateTarget
    ): CheckResult.UpdateAvailable? {
        val version = tag.version.display().removePrefix("v")
        val name = "repkg-gui_${version}_android-arm64-v8a.apk"
        val hash = UpdateProtocol.manifestSha256(manifest, name) ?: return null
        val url = "$RELEASES_URL/download/${tag.rawTag}/$name"
        if (!UpdateProtocol.isReleaseAssetUrl(url, tag.rawTag, name)) return null
        val asset = GithubAssetDto(name, url, digest = "sha256:$hash")
        val release = GithubReleaseDto(tagName = tag.rawTag, assets = listOf(asset))
        return selectLatestRelease(listOf(release), currentVersion, target)
    }

    internal fun evaluateHeadFallbackTag(
        redirectedTag: String,
        currentVersion: String,
        target: UpdateTarget,
        fallbackError: String = "Rate limited"
    ): CheckResult {
        val (current, _) = parseSemverStrict(currentVersion)
            ?: return CheckResult.Failed("Invalid installed version")
        val parsed = parseReleaseTag(redirectedTag)
            ?: return CheckResult.Failed(fallbackError)
        if (parsed.prerelease) return CheckResult.Failed(fallbackError)
        return when {
            parsed.platform == target.platform -> {
                if (parsed.version <= current) {
                    CheckResult.UpToDate(currentVersion)
                } else {
                    val url = buildReleaseTagUrl(parsed.rawTag)
                        ?: return CheckResult.Failed(fallbackError)
                    CheckResult.UpdateAvailable(
                        latestTag = parsed.rawTag,
                        releaseUrl = url,
                        displayVersion = parsed.version.display()
                    )
                }
            }
            parsed.platform == null && parsed.version <= current -> CheckResult.UpToDate(currentVersion)
            else -> CheckResult.Failed(fallbackError)
        }
    }

    private fun fetchHeadLatestTag(currentVersion: String): String? = runCatching {
        val conn = UpdateProtocol.open(
            RELEASES_LATEST_URL,
            method = "HEAD",
            headers = mapOf("User-Agent" to "RePKG-GUI-Android/$currentVersion")
        )
        try {
            if (conn.responseCode !in 200..399) return@runCatching null
            val finalUri = URI(conn.url.toString())
            if (finalUri.scheme != "https" || !finalUri.host.equals("github.com", ignoreCase = true)) {
                return@runCatching null
            }
            val path = finalUri.path ?: return@runCatching null
            val prefix = "/naiheeeee/repkg-gui/releases/tag/"
            if (!path.startsWith(prefix, ignoreCase = true)) return@runCatching null
            val tag = path.substring(prefix.length).trimEnd('/')
            tag.takeIf { isSafeReleaseTag(it) }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()
}
