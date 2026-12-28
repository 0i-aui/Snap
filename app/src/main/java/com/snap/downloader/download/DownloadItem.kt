package com.snap.downloader.download

import org.json.JSONArray
import org.json.JSONObject

enum class DownloadState { QUEUED, RUNNING, PAUSED, DONE, FAILED, CANCELED }

data class DownloadItem(
    val id: String,
    val url: String,
    val title: String,
    val thumbnail: String?,
    val formatLabel: String,
    val formatSelector: String,
    val audioOnly: Boolean,
    val state: DownloadState = DownloadState.QUEUED,
    val progress: Float = 0f,
    val etaSeconds: Long = 0L,
    val filePath: String? = null,
    val error: String? = null,
    val createdAt: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("url", url)
        put("title", title)
        put("thumbnail", thumbnail ?: JSONObject.NULL)
        put("formatLabel", formatLabel)
        put("formatSelector", formatSelector)
        put("audioOnly", audioOnly)
        put("state", state.name)
        put("progress", progress.toDouble())
        put("etaSeconds", etaSeconds)
        put("filePath", filePath ?: JSONObject.NULL)
        put("error", error ?: JSONObject.NULL)
        put("createdAt", createdAt)
    }

    companion object {
        fun fromJson(json: JSONObject): DownloadItem = DownloadItem(
            id = json.optString("id"),
            url = json.optString("url"),
            title = json.optString("title"),
            thumbnail = if (json.isNull("thumbnail")) null else json.optString("thumbnail"),
            formatLabel = json.optString("formatLabel"),
            formatSelector = json.optString("formatSelector", "bv*+ba/b"),
            audioOnly = json.optBoolean("audioOnly", false),
            state = runCatching { DownloadState.valueOf(json.optString("state", "QUEUED")) }
                .getOrDefault(DownloadState.PAUSED),
            progress = json.optDouble("progress", 0.0).toFloat(),
            etaSeconds = json.optLong("etaSeconds", 0L),
            filePath = if (json.isNull("filePath")) null else json.optString("filePath"),
            error = if (json.isNull("error")) null else json.optString("error"),
            createdAt = json.optLong("createdAt", System.currentTimeMillis())
        )

        fun listToJson(items: List<DownloadItem>): String {
            val array = JSONArray()
            items.forEach { array.put(it.toJson()) }
            return array.toString()
        }

        fun listFromJson(raw: String): List<DownloadItem> {
            if (raw.isBlank()) return emptyList()
            val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
            return (0 until array.length()).mapNotNull { index ->
                array.optJSONObject(index)?.let { runCatching { fromJson(it) }.getOrNull() }
            }
        }
    }
}
