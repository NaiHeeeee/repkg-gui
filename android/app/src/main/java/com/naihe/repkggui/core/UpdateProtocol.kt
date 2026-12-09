package com.naihe.repkggui.core

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.Locale

internal object UpdateProtocol {
    private val hosts = setOf(
        "github.com",
        "api.github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com"
    )
    private val assetName = Regex("[A-Za-z0-9._-]+")
    private val sha256 = Regex("[0-9a-fA-F]{64}")
    private val releaseHeader = Regex("""<div align="center"[^>]*>[\s\S]*?(?:</div>|$)""", RegexOption.IGNORE_CASE)
    private val table = Regex("""<table\b[^>]*>[\s\S]*?(?:</table>|$)""", RegexOption.IGNORE_CASE)
    private val lineBreak = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
    private val presentationTags = Regex(
        """</?(?:div|details|summary|p|span|a|img|hr|picture|source)\b[^>]*>""",
        RegexOption.IGNORE_CASE
    )
    private val blankLines = Regex("\n{3,}")

    fun isAllowed(url: URI): Boolean =
        url.scheme.equals("https", ignoreCase = true) &&
            url.host?.lowercase(Locale.ROOT) in hosts &&
            url.rawUserInfo == null && url.port in listOf(-1, 443)

    fun isReleaseAssetUrl(raw: String, tag: String, name: String): Boolean {
        if (!UpdateChecker.isSafeReleaseTag(tag) || !assetName.matches(name) || name in listOf(".", "..")) {
            return false
        }
        val url = runCatching { URI(raw) }.getOrNull() ?: return false
        val suffix = "/releases/download/$tag/$name"
        val path = url.rawPath ?: return false
        if (!path.endsWith(suffix)) return false
        val repo = path.removeSuffix(suffix)
        return isAllowed(url) && url.host.equals("github.com", ignoreCase = true) &&
            repo.all { it.code <= 0x7f } && repo.equals("/naiheeeee/repkg-gui", ignoreCase = true) &&
            url.rawQuery == null && url.rawFragment == null
    }

    fun open(
        raw: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        onConnection: (HttpURLConnection) -> Unit = {}
    ): HttpURLConnection {
        var url = URI(raw)
        repeat(6) { hop ->
            if (!isAllowed(url)) throw IOException("GitHub URL rejected")
            val connection = (url.toURL().openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = method
                connectTimeout = 8_000
                readTimeout = 8_000
                setRequestProperty("User-Agent", "RePKG-GUI-Android")
                headers.forEach { (name, value) -> setRequestProperty(name, value) }
            }
            var keep = false
            try {
                onConnection(connection)
                if (connection.responseCode !in setOf(301, 302, 303, 307, 308)) {
                    keep = true
                    return connection
                }
                if (hop == 5) throw IOException("GitHub redirect limit exceeded")
                val next = connection.getHeaderField("Location") ?: throw IOException("Missing redirect location")
                url = url.resolve(next)
            } finally {
                if (!keep) connection.disconnect()
            }
        }
        error("Unreachable redirect loop")
    }

    fun normalizeSha256(raw: String): String? =
        raw.takeIf(sha256::matches)?.lowercase(Locale.ROOT)

    fun manifestSha256(manifest: String, filename: String): String? {
        var found: String? = null
        for (line in manifest.lineSequence()) {
            if (line.length < 66 || line.substring(64, 66) !in listOf("  ", " *") ||
                line.substring(66) != filename
            ) continue
            val digest = normalizeSha256(line.take(64)) ?: return null
            if (found != null && found != digest) return null
            found = digest
        }
        return found
    }

    fun fetchManifest(url: String): String {
        val connection = open(url)
        try {
            val status = connection.responseCode
            if (status == HttpURLConnection.HTTP_NOT_FOUND) return ""
            if (status !in 200..299) throw IOException("Checksum manifest returned HTTP $status")
            val limit = 128 * 1024
            return connection.inputStream.reader(Charsets.UTF_8).use { reader ->
                val manifest = StringBuilder()
                val buffer = CharArray(4096)
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    if (manifest.length + count > limit) return ""
                    manifest.append(buffer, 0, count)
                }
                manifest.toString()
            }
        } finally {
            connection.disconnect()
        }
    }

    fun cleanReleaseNotes(body: String): String {
        val cleaned = body.replace(releaseHeader, "").replace(table, "")
            .lineSequence()
            .filterNot {
                it.contains("full changelog", ignoreCase = true) ||
                    (it.contains("shields.io", ignoreCase = true) && it.contains("download", ignoreCase = true)) ||
                    it.contains("按系统选择下载") ||
                    it.contains("download based on your os", ignoreCase = true)
            }
            .joinToString("\n")
            .replace(lineBreak, "\n")
            .replace(presentationTags, "")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .lineSequence()
            .map(String::trimEnd)
            .toList()
            .dropLastWhile { it.isEmpty() || it.trim() == "---" }
            .joinToString("\n")
            .replace(blankLines, "\n\n")
            .trim()
        val count = minOf(8_000, cleaned.codePointCount(0, cleaned.length))
        return cleaned.substring(0, cleaned.offsetByCodePoints(0, count))
    }
}
