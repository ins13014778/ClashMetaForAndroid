package com.github.kr328.clash

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

internal object GitHubUpdates {
    private const val repository = "ins13014778/ClashMetaForAndroid"
    private val tagPattern = Regex("v([0-9]+(?:\\.[0-9]+){2,3})")

    data class Update(val version: String, val download: Uri?)

    suspend fun check(
        installedVersion: String,
        supportedAbis: Array<String>,
        packageName: String,
    ): Update? = withContext(Dispatchers.IO) {
        val connection = URL("https://api.github.com/repos/$repository/releases/latest")
            .openConnection() as HttpURLConnection
        val release = try {
            connection.connectTimeout = 8000
            connection.readTimeout = 8000
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("GitHub HTTP ${connection.responseCode}")
            }
            connection.inputStream.bufferedReader().use { reader ->
                val buffer = CharArray(8192)
                val result = StringBuilder()
                while (true) {
                    val read = reader.read(buffer)
                    if (read < 0) break
                    if (result.length + read > 512 * 1024) throw IOException("GitHub response is too large")
                    result.append(buffer, 0, read)
                }
                JSONObject(result.toString())
            }
        } finally {
            connection.disconnect()
        }

        val tag = release.getString("tag_name")
        val version = tagPattern.matchEntire(tag)?.groupValues?.get(1)
            ?: throw IOException("Unexpected release tag")
        if (!isNewer(version, installedVersion.substringBefore('-'))) return@withContext null

        val variant = if (packageName == "com.github.metacubex.clash.root.recovery") "ClashMeta-Root-Recovery" else "ClashMeta-Root"
        val expected = "$variant-$tag-arm64-release.apk"
        val assetUrl = "https://github.com/$repository/releases/download/$tag/$expected"
        val assets = release.getJSONArray("assets")
        val matches = (0 until assets.length()).any { index ->
            val asset = assets.getJSONObject(index)
            asset.optString("name") == expected && asset.optString("state") == "uploaded" &&
                asset.optString("browser_download_url") == assetUrl
        }
        Update(version, Uri.parse(assetUrl).takeIf { matches && "arm64-v8a" in supportedAbis })
    }

    private fun isNewer(candidate: String, installed: String): Boolean {
        val latest = candidate.split('.').map { it.toInt() }
        val current = installed.split('.').map { it.toInt() }
        for (index in 0 until maxOf(latest.size, current.size)) {
            val diff = latest.getOrElse(index) { 0 }.compareTo(current.getOrElse(index) { 0 })
            if (diff != 0) return diff > 0
        }
        return false
    }
}
