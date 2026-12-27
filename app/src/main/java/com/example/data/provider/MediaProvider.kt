package com.example.data.provider

import com.example.core.model.MediaFormatOption
import com.example.core.model.MediaItem
import com.example.core.model.MediaKind
import com.example.core.model.ProviderInfo
import com.example.core.util.Formatters
import com.example.data.network.SafeHttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.util.Locale

interface MediaProvider {
    val info: ProviderInfo
    fun canHandleUrl(url: String): Boolean
    suspend fun resolveUrl(url: String): Result<MediaItem>
    suspend fun search(query: String, kind: MediaKind? = null, limit: Int = 20): Result<List<MediaItem>>
    suspend fun fetchTrending(kind: MediaKind, category: String? = null, limit: Int = 14): Result<List<MediaItem>>
}

/**
 * Direct HTTP/HTTPS media URL provider using real HTTP HEAD & Range inspection.
 */
class DirectUrlProvider : MediaProvider {
    override val info = ProviderInfo(
        id = "direct",
        name = "Direct Media URL",
        description = "Any authorized HTTPS direct link to MP4, WebM, MKV, MP3, M4A, OGG, or WAV.",
        licenseNote = "User-authorized content only",
        supportsSearch = false,
        supportsCatalog = false,
        isImplemented = true,
    )

    override fun canHandleUrl(url: String): Boolean = Formatters.isValidMediaUrl(url)

    override suspend fun resolveUrl(url: String): Result<MediaItem> = withContext(Dispatchers.IO) {
        val normalized = Formatters.normalizeUrl(url)
        if (!Formatters.isValidMediaUrl(normalized)) {
            return@withContext Result.failure(IllegalArgumentException("Invalid HTTPS/HTTP media URL."))
        }

        try {
            val headReq = Request.Builder()
                .url(normalized)
                .header("User-Agent", SafeHttpClient.USER_AGENT)
                .head()
                .build()

            val response = SafeHttpClient.client.newCall(headReq).execute()
            response.use { resp ->
                if (!resp.isSuccessful && resp.code != 405 && resp.code != 403) {
                    return@withContext Result.failure(
                        IllegalStateException("Server returned HTTP ${resp.code} (${resp.message}).")
                    )
                }

                val contentType = resp.header("Content-Type")?.substringBefore(";")?.trim()?.lowercase(Locale.US).orEmpty()
                val contentLength = resp.header("Content-Length")?.toLongOrNull()
                val acceptRanges = resp.header("Accept-Ranges")?.equals("bytes", ignoreCase = true) == true
                val disposition = resp.header("Content-Disposition").orEmpty()

                val fileNameFromDisposition = Regex("filename=\"?([^\";]+)\"?", RegexOption.IGNORE_CASE)
                    .find(disposition)?.groupValues?.getOrNull(1)
                val pathSegment = runCatching { URI(normalized).path.substringAfterLast('/') }.getOrNull()
                val rawName = fileNameFromDisposition?.ifBlank { null } ?: pathSegment?.ifBlank { null } ?: "media_file"

                val extFromName = rawName.substringAfterLast('.', "").lowercase(Locale.US)
                val ext = when {
                    extFromName in setOf("mp4", "webm", "mkv", "mov", "mp3", "m4a", "aac", "ogg", "wav", "flac") -> extFromName
                    contentType.contains("mp4") && contentType.startsWith("video") -> "mp4"
                    contentType.contains("webm") -> "webm"
                    contentType.contains("matroska") -> "mkv"
                    contentType.contains("mpeg") -> "mp3"
                    contentType.contains("mp4") && contentType.startsWith("audio") -> "m4a"
                    contentType.contains("ogg") -> "ogg"
                    contentType.contains("wav") -> "wav"
                    else -> if (Formatters.isAudioExtension(extFromName)) extFromName else "mp4"
                }

                val isAudio = contentType.startsWith("audio/") || Formatters.isAudioExtension(ext)
                val host = runCatching { URI(normalized).host.orEmpty() }.getOrDefault("Direct")
                val cleanTitle = rawName.substringBeforeLast('.').replace('_', ' ').replace('-', ' ').trim()
                    .ifBlank { host }

                val format = MediaFormatOption(
                    id = "direct_${ext}",
                    url = normalized,
                    format = ext.uppercase(Locale.US),
                    resolution = null,
                    fileSizeBytes = contentLength?.takeIf { it > 0L },
                    videoCodec = if (isAudio) null else contentType.ifBlank { null },
                    audioCodec = if (isAudio) contentType.ifBlank { ext.uppercase(Locale.US) } else null,
                    frameRate = null,
                    hasAudio = true,
                    isAudioOnly = isAudio,
                    supportsRange = acceptRanges,
                )

                Result.success(
                    MediaItem(
                        id = "direct_${normalized.hashCode()}",
                        title = cleanTitle,
                        sourceName = host.removePrefix("www."),
                        sourceId = info.id,
                        pageUrl = normalized,
                        thumbnailUrl = null,
                        durationSec = null,
                        qualityLabel = if (isAudio) ext.uppercase(Locale.US) else "Direct ${ext.uppercase(Locale.US)}",
                        kind = if (isAudio) MediaKind.AUDIO else MediaKind.VIDEO,
                        creator = host.removePrefix("www."),
                        description = if (contentType.isNotBlank()) "MIME: $contentType" else "Direct downloadable stream",
                        license = "Authorized Direct URL",
                        formats = listOf(format),
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun search(query: String, kind: MediaKind?, limit: Int): Result<List<MediaItem>> =
        Result.success(emptyList())

    override suspend fun fetchTrending(kind: MediaKind, category: String?, limit: Int): Result<List<MediaItem>> =
        Result.success(emptyList())
}

/**
 * REAL integration with the public documented Internet Archive API:
 * - Search: https://archive.org/advancedsearch.php
 * - Metadata & downloadable files: https://archive.org/metadata/<identifier>
 */
class InternetArchiveProvider : MediaProvider {
    override val info = ProviderInfo(
        id = "internet_archive",
        name = "Internet Archive",
        description = "Documented public-domain & Creative Commons video and audio catalog.",
        licenseNote = "Open License / Public Domain",
        supportsSearch = true,
        supportsCatalog = true,
        isImplemented = true,
    )

    override fun canHandleUrl(url: String): Boolean {
        return url.contains("archive.org/details/", ignoreCase = true) ||
            url.contains("archive.org/download/", ignoreCase = true)
    }

    override suspend fun fetchTrending(
        kind: MediaKind,
        category: String?,
        limit: Int,
    ): Result<List<MediaItem>> {
        val mediaTypeFilter = if (kind == MediaKind.VIDEO) "movies" else "audio"
        val collectionClause = when {
            kind == MediaKind.VIDEO && category == "Animation" -> "collection:(animationandcartoons OR prelinger)"
            kind == MediaKind.VIDEO && category == "Science" -> "subject:(science OR space OR nasa OR documentary)"
            kind == MediaKind.VIDEO && category == "Classic" -> "collection:(feature_films OR prelinger)"
            kind == MediaKind.VIDEO && category == "Tech" -> "subject:(computer OR technology OR software OR open)"
            kind == MediaKind.AUDIO && category == "Music" -> "subject:(music OR ambient OR electronic OR instrumental)"
            kind == MediaKind.AUDIO && category == "Podcasts" -> "subject:(podcast OR talk OR science)"
            kind == MediaKind.AUDIO && category == "Classical" -> "subject:(classical OR orchestra OR piano)"
            kind == MediaKind.VIDEO -> "collection:(prelinger OR animationandcartoons OR nasa OR opensource_movies)"
            else -> "collection:(netlabels OR audio_music OR jamendo OR opensource_audio)"
        }
        val q = "mediatype:$mediaTypeFilter AND $collectionClause"
        return executeSearch(q, sort = "downloads desc", rows = limit, expectedKind = kind)
    }

    override suspend fun search(query: String, kind: MediaKind?, limit: Int): Result<List<MediaItem>> {
        val clean = query.trim().replace(Regex("[^\\w\\s\\-\\u0600-\\u06FF]"), " ").trim()
        if (clean.isBlank()) return Result.success(emptyList())
        val typeClause = when (kind) {
            MediaKind.VIDEO -> " AND mediatype:movies"
            MediaKind.AUDIO -> " AND mediatype:audio"
            null -> " AND (mediatype:movies OR mediatype:audio)"
        }
        val q = "($clean)$typeClause"
        return executeSearch(q, sort = "downloads desc", rows = limit, expectedKind = kind)
    }

    override suspend fun resolveUrl(url: String): Result<MediaItem> = withContext(Dispatchers.IO) {
        val idMatch = Regex("archive\\.org/(?:details|download)/([^/?#]+)", RegexOption.IGNORE_CASE).find(url)
            ?: return@withContext Result.failure(IllegalArgumentException("Not an Internet Archive item URL."))
        val identifier = idMatch.groupValues[1]
        fetchItemDetails(identifier)
    }

    suspend fun fetchItemDetails(identifier: String): Result<MediaItem> = withContext(Dispatchers.IO) {
        try {
            val encodedId = URLEncoder.encode(identifier, "UTF-8")
            val req = Request.Builder()
                .url("https://archive.org/metadata/$encodedId")
                .header("User-Agent", SafeHttpClient.USER_AGENT)
                .get()
                .build()

            SafeHttpClient.client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("Archive metadata HTTP ${resp.code}"))
                }
                val body = resp.body?.string().orEmpty()
                val root = JSONObject(body)
                val meta = root.optJSONObject("metadata") ?: JSONObject()
                val filesArray = root.optJSONArray("files")

                val title = meta.optString("title").ifBlank { identifier }
                val creator = meta.optString("creator").ifBlank { meta.optString("artist") }
                val description = meta.optString("description")
                    .replace(Regex("<[^>]+>"), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                    .take(400)
                val license = meta.optString("licenseurl").ifBlank { "Public Domain / Open Archive" }
                val mediatype = meta.optString("mediatype").lowercase(Locale.US)
                val isAudioItem = mediatype == "audio"

                val formats = mutableListOf<MediaFormatOption>()
                var bestDurationSec: Long? = null

                if (filesArray != null) {
                    for (i in 0 until filesArray.length()) {
                        val f = filesArray.optJSONObject(i) ?: continue
                        val name = f.optString("name")
                        if (name.isBlank() || name.startsWith("_") || name.contains("thumb", true)) continue
                        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
                        val allowedExt = setOf("mp4", "webm", "mkv", "mp3", "m4a", "ogg", "wav")
                        if (ext !in allowedExt) continue

                        val size = f.optString("size").toLongOrNull() ?: continue
                        if (size < 10_000L) continue

                        val height = f.optString("height").toIntOrNull()
                        val lengthStr = f.optString("length")
                        val durSec = parseLengthToSeconds(lengthStr)
                        if (durSec != null && (bestDurationSec == null || durSec > bestDurationSec)) {
                            bestDurationSec = durSec
                        }
                        val isAudioFile = ext in setOf("mp3", "m4a", "ogg", "wav")
                        val safeEncodedPath = name.split("/").joinToString("/") {
                            URLEncoder.encode(it, "UTF-8").replace("+", "%20")
                        }
                        val dlUrl = "https://archive.org/download/$encodedId/$safeEncodedPath"
                        val resLabel = when {
                            isAudioFile -> null
                            height != null && height >= 2000 -> "2160p"
                            height != null && height >= 1400 -> "1440p"
                            height != null && height >= 1000 -> "1080p"
                            height != null && height >= 700 -> "720p"
                            height != null && height >= 460 -> "480p"
                            height != null && height >= 340 -> "360p"
                            height != null && height >= 220 -> "240p"
                            height != null && height >= 120 -> "144p"
                            else -> null
                        }

                        formats.add(
                            MediaFormatOption(
                                id = "${identifier}_${i}_${ext}",
                                url = dlUrl,
                                format = ext.uppercase(Locale.US),
                                resolution = resLabel,
                                fileSizeBytes = size,
                                videoCodec = f.optString("format").ifBlank { null }.takeIf { !isAudioFile },
                                audioCodec = if (isAudioFile) f.optString("format").ifBlank { ext.uppercase(Locale.US) } else "AAC/Included",
                                frameRate = null,
                                hasAudio = true,
                                isAudioOnly = isAudioFile,
                                supportsRange = true,
                            )
                        )
                    }
                }

                // Keep cleanest top formats (avoid duplicate identical resolution/ext)
                val distinctFormats = formats
                    .distinctBy { "${it.format}_${it.resolution}_${it.isAudioOnly}" }
                    .sortedWith(
                        compareBy<MediaFormatOption> { it.isAudioOnly }
                            .thenByDescending { it.resolution?.removeSuffix("p")?.toIntOrNull() ?: 0 }
                            .thenByDescending { it.fileSizeBytes ?: 0L }
                    )
                    .take(10)

                val thumbUrl = "https://archive.org/services/img/$encodedId"
                val kind = if (isAudioItem || (distinctFormats.isNotEmpty() && distinctFormats.all { it.isAudioOnly })) {
                    MediaKind.AUDIO
                } else {
                    MediaKind.VIDEO
                }
                val qualityBadge = distinctFormats.firstOrNull { !it.isAudioOnly }?.resolution
                    ?: distinctFormats.firstOrNull()?.format

                Result.success(
                    MediaItem(
                        id = "ia_$identifier",
                        title = title,
                        sourceName = "Internet Archive",
                        sourceId = info.id,
                        pageUrl = "https://archive.org/details/$encodedId",
                        thumbnailUrl = thumbUrl,
                        durationSec = bestDurationSec,
                        qualityLabel = qualityBadge,
                        kind = kind,
                        creator = creator.ifBlank { "Archive Contributor" },
                        description = description,
                        license = license,
                        formats = distinctFormats,
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun executeSearch(
        luceneQuery: String,
        sort: String,
        rows: Int,
        expectedKind: MediaKind?,
    ): Result<List<MediaItem>> = withContext(Dispatchers.IO) {
        try {
            val encodedQ = URLEncoder.encode(luceneQuery, "UTF-8")
            val encodedSort = URLEncoder.encode(sort, "UTF-8")
            val url = "https://archive.org/advancedsearch.php?q=$encodedQ" +
                "&fl[]=identifier&fl[]=title&fl[]=creator&fl[]=mediatype&fl[]=downloads&fl[]=description&fl[]=avg_rating" +
                "&sort[]=$encodedSort&rows=$rows&page=1&output=json"

            val req = Request.Builder()
                .url(url)
                .header("User-Agent", SafeHttpClient.USER_AGENT)
                .get()
                .build()

            SafeHttpClient.client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("Archive search HTTP ${resp.code}"))
                }
                val body = resp.body?.string().orEmpty()
                val docs = JSONObject(body).optJSONObject("response")?.optJSONArray("docs")
                    ?: return@withContext Result.success(emptyList())

                val items = mutableListOf<MediaItem>()
                for (i in 0 until docs.length()) {
                    val doc = docs.optJSONObject(i) ?: continue
                    val id = doc.optString("identifier")
                    if (id.isBlank()) continue
                    val rawTitle = doc.optString("title").ifBlank { id }
                    val mediaType = doc.optString("mediatype").lowercase(Locale.US)
                    val kind = expectedKind ?: if (mediaType == "audio") MediaKind.AUDIO else MediaKind.VIDEO
                    val creator = doc.opt("creator")?.let {
                        if (it is org.json.JSONArray) it.optString(0) else it.toString()
                    }.orEmpty().ifBlank { "Internet Archive" }
                    val desc = doc.opt("description")?.let {
                        if (it is org.json.JSONArray) it.optString(0) else it.toString()
                    }.orEmpty().replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim().take(240)
                    val encodedId = URLEncoder.encode(id, "UTF-8")

                    items.add(
                        MediaItem(
                            id = "ia_$id",
                            title = rawTitle,
                            sourceName = "Internet Archive",
                            sourceId = info.id,
                            pageUrl = "https://archive.org/details/$encodedId",
                            thumbnailUrl = "https://archive.org/services/img/$encodedId",
                            durationSec = null,
                            qualityLabel = if (kind == MediaKind.AUDIO) "AUDIO" else "OPEN",
                            kind = kind,
                            creator = creator,
                            description = desc,
                            license = "Open Archive",
                            downloadsCount = doc.optLong("downloads", 0L),
                            formats = emptyList(),
                        )
                    )
                }
                Result.success(items)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun parseLengthToSeconds(raw: String): Long? {
        if (raw.isBlank()) return null
        raw.toDoubleOrNull()?.let { return it.toLong() }
        val parts = raw.split(":").mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            2 -> parts[0] * 60 + parts[1]
            1 -> parts[0]
            else -> null
        }
    }
}

class ProviderRegistry {
    val internetArchive = InternetArchiveProvider()
    val directUrl = DirectUrlProvider()

    val allProviders: List<MediaProvider> = listOf(internetArchive, directUrl)
    val providerInfos: List<ProviderInfo> = allProviders.map { it.info }

    suspend fun resolveAnyUrl(rawUrl: String): Result<MediaItem> {
        val normalized = Formatters.normalizeUrl(rawUrl)
        if (!Formatters.isValidMediaUrl(normalized)) {
            return Result.failure(IllegalArgumentException("Enter a valid HTTPS or HTTP URL."))
        }
        return if (internetArchive.canHandleUrl(normalized)) {
            internetArchive.resolveUrl(normalized)
        } else {
            directUrl.resolveUrl(normalized)
        }
    }

    suspend fun hydrateItem(item: MediaItem): Result<MediaItem> {
        if (item.formats.isNotEmpty()) return Result.success(item)
        return if (item.sourceId == internetArchive.info.id) {
            val id = item.id.removePrefix("ia_")
            internetArchive.fetchItemDetails(id)
        } else {
            resolveAnyUrl(item.pageUrl)
        }
    }
}
