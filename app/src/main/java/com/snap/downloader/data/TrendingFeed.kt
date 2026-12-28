package com.snap.downloader.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class TrendingVideo(
    val id: String,
    val title: String,
    val url: String,
    val thumbnail: String?,
    val durationSeconds: Int
)

/**
 * Trending feed for the Home screen.
 *
 * Source is Dailymotion's public API: no key, no account, and every row is a link the
 * extractor can actually download, so tapping one goes straight into the quality sheet.
 */
object TrendingFeed {

    private const val ENDPOINT =
        "https://api.dailymotion.com/videos?sort=trending&limit=12" +
            "&fields=id,title,url,thumbnail_360_url,duration"

    suspend fun load(): List<TrendingVideo> = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 15000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json")
            }
            if (connection.responseCode !in 200..299) return@withContext emptyList()
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            parse(body)
        } catch (t: Throwable) {
            emptyList()
        } finally {
            runCatching { connection?.disconnect() }
        }
    }

    private fun parse(body: String): List<TrendingVideo> {
        val list = runCatching { JSONObject(body).optJSONArray("list") }.getOrNull()
            ?: JSONArray()
        val result = mutableListOf<TrendingVideo>()
        for (index in 0 until list.length()) {
            val item = list.optJSONObject(index) ?: continue
            val url = item.optString("url")
            if (url.isBlank()) continue
            result += TrendingVideo(
                id = item.optString("id"),
                title = item.optString("title").ifBlank { url },
                url = url,
                thumbnail = item.optString("thumbnail_360_url").ifBlank { null },
                durationSeconds = item.optInt("duration", 0)
            )
        }
        return result
    }
}
