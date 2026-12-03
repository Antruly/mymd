package com.mymd.app.data

import com.mymd.app.BuildConfig
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** One newer release as returned by the GitHub Releases API. */
data class UpdateInfo(
    val version: String,
    val notes: String,
    val pageUrl: String,
)

sealed interface UpdateResult {
    data class Available(val info: UpdateInfo) : UpdateResult
    data object UpToDate : UpdateResult
    data class Failed(val reason: String) : UpdateResult
}

/**
 * Latest-release check against [BuildConfig.RELEASES_API]. The request retries
 * once through the ghfast mirror when GitHub is unreachable. No download or
 * install happens here; the caller only opens the release page.
 */
object UpdateChecker {

    private const val TIMEOUT_MS = 8_000
    private const val MIRROR_PREFIX = "https://ghfast.top/"

    suspend fun check(currentVersion: String): UpdateResult = withContext(Dispatchers.IO) {
        val body = fetch(BuildConfig.RELEASES_API, currentVersion)
            ?: fetch(MIRROR_PREFIX + BuildConfig.RELEASES_API, currentVersion)
            ?: return@withContext UpdateResult.Failed("暂时无法检查更新")
        runCatching {
            val json = JSONObject(body)
            val tag = json.optString("tag_name").trim().removePrefix("v").removePrefix("V")
            val notes = json.optString("body")
            val page = json.optString("html_url").ifBlank { BuildConfig.RELEASES_PAGE }
            if (tag.isBlank() || !isNewer(tag, currentVersion)) {
                UpdateResult.UpToDate
            } else {
                UpdateResult.Available(UpdateInfo(tag, notes, page))
            }
        }.getOrElse {
            UpdateResult.Failed("暂时无法检查更新")
        }
    }

    /** True when [remote] is a strictly higher numeric version than [local]. */
    fun isNewer(remote: String, local: String): Boolean {
        val remoteParts = numericSegments(remote) ?: return false
        val localParts = numericSegments(local) ?: return false
        val size = maxOf(remoteParts.size, localParts.size)
        for (index in 0 until size) {
            val a = remoteParts.getOrElse(index) { 0 }
            val b = localParts.getOrElse(index) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    /**
     * Splits "v1.2.3-beta" into [1, 2, 3]. Suffixes after '-' or '+' are
     * ignored; empty trailing segments count as 0. Null when the first segment
     * is not numeric, which makes garbage tags compare as "not newer".
     */
    private fun numericSegments(version: String): List<Int>? {
        val core = version.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
        if (core.isEmpty()) return null
        val parts = core.split('.')
        val first = parts.first().takeWhile { it.isDigit() }
        if (first.isEmpty()) return null
        val numbers = ArrayList<Int>(parts.size)
        numbers.add(first.toIntOrNull() ?: return null)
        for (index in 1 until parts.size) {
            val digits = parts[index].takeWhile { it.isDigit() }
            numbers.add(digits.toIntOrNull() ?: 0)
        }
        return numbers
    }

    private fun fetch(url: String, currentVersion: String): String? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "MyMD/$currentVersion")
            }
            if (connection.responseCode !in 200..299) return null
            connection.inputStream.bufferedReader().use { it.readText() }
        } catch (_: IOException) {
            null
        } finally {
            connection?.disconnect()
        }
    }
}
