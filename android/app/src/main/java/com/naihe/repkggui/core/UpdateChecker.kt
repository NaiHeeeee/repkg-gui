package com.naihe.repkggui.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL

object UpdateChecker {
    const val REPO_URL = "https://github.com/naiheeeee/repkg-gui"
    const val RELEASES_LATEST_URL = "https://github.com/naiheeeee/repkg-gui/releases/latest"
    private const val API_LATEST_URL = "https://api.github.com/repos/naiheeeee/repkg-gui/releases/latest"

    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class GithubReleaseDto(
        @SerialName("tag_name") val tagName: String = "",
        @SerialName("html_url") val htmlUrl: String = RELEASES_LATEST_URL,
        val name: String = ""
    )

    sealed class CheckResult {
        data object Idle : CheckResult()
        data object Checking : CheckResult()
        data class UpToDate(val currentVersion: String) : CheckResult()
        data class UpdateAvailable(val latestTag: String, val releaseUrl: String) : CheckResult()
        data class Failed(val reason: String) : CheckResult()
    }

    suspend fun checkLatest(currentVersion: String): CheckResult = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(API_LATEST_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 8_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "RePKG-GUI-Android/$currentVersion")
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    return@withContext CheckResult.Failed("HTTP $code")
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val release = json.decodeFromString<GithubReleaseDto>(body)
                val latest = release.tagName.trim()
                if (latest.isEmpty()) {
                    CheckResult.UpToDate(currentVersion)
                } else if (isNewerVersion(currentVersion, latest)) {
                    CheckResult.UpdateAvailable(
                        latestTag = latest,
                        releaseUrl = release.htmlUrl.ifBlank { RELEASES_LATEST_URL }
                    )
                } else {
                    CheckResult.UpToDate(currentVersion)
                }
            } finally {
                conn.disconnect()
            }
        }.getOrElse { err ->
            CheckResult.Failed(err.message ?: "Network error")
        }
    }

    internal fun parseSemver(raw: String): List<Int> {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V").substringBefore('-')
        return cleaned.split('.').map { it.toIntOrNull() ?: 0 }
    }

    internal fun isNewerVersion(current: String, candidate: String): Boolean {
        val a = parseSemver(current)
        val b = parseSemver(candidate)
        val len = maxOf(a.size, b.size)
        for (i in 0 until len) {
            val av = a.getOrElse(i) { 0 }
            val bv = b.getOrElse(i) { 0 }
            if (bv != av) return bv > av
        }
        return false
    }
}
