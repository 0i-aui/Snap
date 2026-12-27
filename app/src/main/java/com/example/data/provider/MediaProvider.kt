package com.example.data.provider

import com.example.core.model.DetectedPlatform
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

object PlatformDetector {
    fun detect(rawUrl: String): DetectedPlatform {
        val host = runCatching {
            URI(Formatters.normalizeUrl(rawUrl)).host?.lowercase(Locale.US)?.removePrefix("www.").orEmpty()
        }.getOrDefault("")

        return when {
            host.contains("archive.org") -> DetectedPlatform("internet_archive", "Internet Archive", false, false)
            host.contains("tiktok.com") || host == "vm.tiktok.com" || host == "vt.tiktok.com" ->
                DetectedPlatform("tiktok", "TikTok", true, true)
            host.contains("youtube.com") || host == "youtu.be" ->
                DetectedPlatform("youtube", "YouTube", true, true)
            host.contains("instagram.com") || host == "instagr.am" ->
                DetectedPlatform("instagram", "Instagram", true, false)
            host == "x.com" || host.contains("twitter.com") || host == "t.co" ->
                DetectedPlatform("x", "X (Twitter)", true, false)
            host.contains("facebook.com") || host == "fb.watch" ->
                DetectedPlatform("facebook", "Facebook", true, false)
            host.contains("reddit.com") || host == "redd.it" ->
                DetectedPlatform("reddit", "Reddit", true, false)
            host.contains("vimeo.com") ->
                DetectedPlatform("vimeo", "Vimeo", true, true)
            host.contains("soundcloud.com") ->
                DetectedPlatform("soundcloud", "SoundCloud", true, true)
            host.contains("pinterest.") || host == "pin.it" ->
                DetectedPlatform("pinterest", "Pinterest", true, false)
            host.contains("dailymotion.com") || host == "dai.ly" ->
                DetectedPlatform("dailymotion", "Dailymotion", true, false)
            else -> DetectedPlatform("direct", host.ifBlank { "Direct URL" }, false, false)
        }
    }
}

/**
 * Direct HTTP/HTTPS media & image URL provider using real HTTP HEAD (with Range GET fallback).
 */
class DirectUrlProvider : MediaProvider {
    override val info = ProviderInfo(
        id = "direct",
        name = "Direct Media & Image URL",
        description = "Any authorized HTTPS direct link to MP4, WebM, MKV, MP3, M4A, OGG, WAV, JPG, PNG, WebP, or GIF.",
        licenseNote = "User-authorized content only",
        supportsSearch = false,
        supportsCatalog = false,
        isImplemented = true,
    )

    override fun canHandleUrl(url: String): Boolean = Formatters.isValidMediaUrl(url)

    override suspend fun resolveUrl(url: String): Result<MediaItem> = withContext(Dispatchers.IO) {
        val normalized = Formatters.normalizeUrl(url)
        if (!Formatters.isValidMediaUrl(normalized)) {
            return@withContext Result.failure(IllegalArgumentException("Invalid or blocked HTTPS/HTTP media URL."))
        }
        if (!Formatters.isHttpsUrl(normalized)) {
            return@withContext Result.failure(IllegalArgumentException("Only secure HTTPS links are allowed for privacy and safety."))
        }

        try {
            val headReq = Request.Builder()
                .url(normalized)
                .header("User-Agent", SafeHttpClient.USER_AGENT)
                .head()
                .build()

            var respInfo = probeRequest(headReq)
            if (respInfo.code == 405 || respInfo.code == 403 || respInfo.contentType.isBlank()) {
                val rangeReq = Request.Builder()
                    .url(normalized)
                    .header("User-Agent", SafeHttpClient.USER_AGENT)
                    .header("Range", "bytes=0-0")
                    .get()
                    .build()
                runCatching { probeRequest(rangeReq) }.getOrNull()?.let { fallback ->
                    if (fallback.isOk) respInfo = fallback
                }
            }

            if (!respInfo.isOk && respInfo.code != 405 && respInfo.code != 403) {
                return@withContext Result.failure(
                    IllegalStateException("Server returned HTTP ${respInfo.code} (${respInfo.message}).")
                )
            }

            val contentType = respInfo.contentType
            val contentLength = respInfo.contentLength
            val acceptRanges = respInfo.acceptRanges
            val disposition = respInfo.disposition

            val fileNameFromDisposition = Regex("filename=\"?([^\";]+)\"?", RegexOption.IGNORE_CASE)
                .find(disposition)?.groupValues?.getOrNull(1)
            val pathSegment = runCatching { URI(normalized).path.substringAfterLast('/') }.getOrNull()
            val rawName = fileNameFromDisposition?.ifBlank { null } ?: pathSegment?.ifBlank { null } ?: "media_file"

            val extFromName = rawName.substringAfterLast('.', "").lowercase(Locale.US)
            val ext = when {
                extFromName in setOf(
                    "mp4", "webm", "mkv", "mov",
                    "mp3", "m4a", "aac", "ogg", "wav", "flac",
                    "jpg", "jpeg", "png", "webp", "gif", "avif",
                ) -> extFromName
                contentType.startsWith("image/jpeg") -> "jpg"
                contentType.startsWith("image/png") -> "png"
                contentType.startsWith("image/webp") -> "webp"
                contentType.startsWith("image/gif") -> "gif"
                contentType.startsWith("image/avif") -> "avif"
                contentType.contains("mp4") && contentType.startsWith("video") -> "mp4"
                contentType.contains("webm") -> "webm"
                contentType.contains("matroska") -> "mkv"
                contentType.contains("mpeg") -> "mp3"
                contentType.contains("mp4") && contentType.startsWith("audio") -> "m4a"
                contentType.contains("ogg") -> "ogg"
                contentType.contains("wav") -> "wav"
                else -> when {
                    Formatters.isImageExtension(extFromName) -> extFromName
                    Formatters.isAudioExtension(extFromName) -> extFromName
                    else -> "mp4"
                }
            }

            val isHtmlPage = contentType.startsWith("text/html") || contentType.startsWith("application/xhtml")
            val isImage = contentType.startsWith("image/") || Formatters.isImageExtension(ext)
            val isAudio = !isImage && (contentType.startsWith("audio/") || Formatters.isAudioExtension(ext))
            val host = runCatching { URI(normalized).host.orEmpty() }.getOrDefault("Direct").removePrefix("www.")
            val cleanTitle = rawName.substringBeforeLast('.').replace('_', ' ').replace('-', ' ').trim()
                .ifBlank { host }

            val formats = if (isHtmlPage) {
                emptyList()
            } else {
                listOf(
                    MediaFormatOption(
                        id = "direct_${ext}",
                        url = normalized,
                        format = ext.uppercase(Locale.US),
                        resolution = if (isImage) "Original" else null,
                        fileSizeBytes = contentLength?.takeIf { it > 0L },
                        videoCodec = if (isAudio || isImage) null else contentType.ifBlank { null },
                        audioCodec = if (isAudio) contentType.ifBlank { ext.uppercase(Locale.US) } else null,
                        frameRate = null,
                        hasAudio = !isImage,
                        isAudioOnly = isAudio,
                        isImage = isImage,
                        supportsRange = acceptRanges,
                    )
                )
            }

            val kind = when {
                isImage -> MediaKind.IMAGE
                isAudio -> MediaKind.AUDIO
                else -> MediaKind.VIDEO
            }

            val notice = if (isHtmlPage) {
                "This link points to a web page rather than a direct downloadable media or image file."
            } else null

            Result.success(
                MediaItem(
                    id = "direct_${normalized.hashCode()}",
                    title = cleanTitle,
                    sourceName = host,
                    sourceId = info.id,
                    pageUrl = normalized,
                    thumbnailUrl = if (isImage) normalized else null,
                    durationSec = null,
                    qualityLabel = ext.uppercase(Locale.US),
                    kind = kind,
                    creator = host,
                    description = if (contentType.isNotBlank()) "MIME: $contentType" else "Direct downloadable file",
                    license = "Authorized Direct URL",
                    formats = formats,
                    platformBadge = host,
                    noticeMessage = notice,
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private data class ProbeInfo(
        val code: Int,
        val message: String,
        val isOk: Boolean,
        val contentType: String,
        val contentLength: Long?,
        val acceptRanges: Boolean,
        val disposition: String,
    )

    private fun probeRequest(request: Request): ProbeInfo {
        SafeHttpClient.client.newCall(request).execute().use { resp ->
            val rangeHeader = resp.header("Content-Range")
            val totalFromRange = rangeHeader?.substringAfterLast('/')?.toLongOrNull()
            val len = totalFromRange ?: resp.header("Content-Length")?.toLongOrNull()
            return ProbeInfo(
                code = resp.code,
                message = resp.message,
                isOk = resp.isSuccessful || resp.code == 206,
                contentType = resp.header("Content-Type")?.substringBefore(";")?.trim()?.lowercase(Locale.US).orEmpty(),
                contentLength = len,
                acceptRanges = resp.code == 206 || resp.header("Accept-Ranges")?.equals("bytes", ignoreCase = true) == true,
                disposition = resp.header("Content-Disposition").orEmpty(),
            )
        }
    }

    override suspend fun search(query: String, kind: MediaKind?, limit: Int): Result<List<MediaItem>> =
        Result.success(emptyList())

    override suspend fun fetchTrending(kind: MediaKind, category: String?, limit: Int): Result<List<MediaItem>> =
        Result.success(emptyList())
}

/**
 * Fetches documented public oEmbed metadata (title, creator, thumbnail) for shared links
 * from supported social platforms so the floating Share overlay shows rich preview info.
 * Never bypasses DRM or scrapes protected video streams.
 */
class SocialMetadataProvider {
    suspend fun inspectSocialUrl(url: String, platform: DetectedPlatform): Result<MediaItem> =
        withContext(Dispatchers.IO) {
            val encoded = URLEncoder.encode(url, "UTF-8")
            val oembedUrl = when (platform.id) {
                "tiktok" -> "https://www.tiktok.com/oembed?url=$encoded"
                "youtube" -> "https://www.youtube.com/oembed?url=$encoded&format=json"
                "vimeo" -> "https://vimeo.com/api/oembed.json?url=$encoded"
                "soundcloud" -> "https://soundcloud.com/oembed?format=json&url=$encoded"
                else -> null
            }

            var title = "${platform.displayName} Shared Link"
            var creator = platform.displayName
            var thumbnailUrl: String? = null
            var description = ""

            if (oembedUrl != null) {
                runCatching {
                    val req = Request.Builder()
                        .url(oembedUrl)
                        .header("User-Agent", SafeHttpClient.USER_AGENT)
                        .get()
                        .build()
                    SafeHttpClient.client.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val json = JSONObject(resp.body?.string().orEmpty())
                            json.optString("title").takeIf { it.isNotBlank() }?.let { title = it }
                            json.optString("author_name").takeIf { it.isNotBlank() }?.let { creator = it }
                            json.optString("thumbnail_url").takeIf {
                                it.isNotBlank() && Formatters.isHttpsUrl(it)
                            }?.let { thumbnailUrl = it }
                            description = json.optString("provider_name").ifBlank { platform.displayName }
                        }
                    }
                }
            }

            val formats = mutableListOf<MediaFormatOption>()
            if (thumbnailUrl != null) {
                val thumbExt = when {
                    thumbnailUrl!!.contains(".png", ignoreCase = true) -> "PNG"
                    thumbnailUrl!!.contains(".webp", ignoreCase = true) -> "WEBP"
                    else -> "JPG"
                }
                formats.add(
                    MediaFormatOption(
                        id = "cover_${platform.id}_${thumbExt}",
                        url = thumbnailUrl!!,
                        format = thumbExt,
                        resolution = "Cover Image",
                        fileSizeBytes = null,
                        videoCodec = null,
                        audioCodec = null,
                        frameRate = null,
                        hasAudio = false,
                        isAudioOnly = false,
                        isImage = true,
                        labelOverride = "Cover / Thumbnail",
                        supportsRange = false,
                    )
                )
            }

            val notice = "${platform.displayName} does not publish direct unprotected video/audio download streams via its public API. You can save the cover image above, open the link, or paste an authorized direct HTTPS media link."

            Result.success(
                MediaItem(
                    id = "social_${platform.id}_${url.hashCode()}",
                    title = title,
                    sourceName = platform.displayName,
                    sourceId = platform.id,
                    pageUrl = url,
                    thumbnailUrl = thumbnailUrl,
                    durationSec = null,
                    qualityLabel = platform.displayName,
                    kind = if (platform.id == "soundcloud") MediaKind.AUDIO else MediaKind.VIDEO,
                    creator = creator,
                    description = description,
                    license = "Official oEmbed Preview",
                    formats = formats,
                    platformBadge = platform.displayName,
                    noticeMessage = notice,
                )
            )
        }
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
        description = "Public-domain & Creative Commons videos, audio tracks, and images in multiple qualities.",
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
        val mediaTypeFilter = when (kind) {
            MediaKind.VIDEO -> "movies"
            MediaKind.AUDIO -> "audio"
            MediaKind.IMAGE -> "image"
        }
        val collectionClause = when {
            kind == MediaKind.VIDEO && category == "Animation" -> "collection:(animationandcartoons OR prelinger)"
            kind == MediaKind.VIDEO && category == "Science" -> "subject:(science OR space OR nasa OR documentary)"
            kind == MediaKind.VIDEO && category == "Classic" -> "collection:(feature_films OR prelinger)"
            kind == MediaKind.VIDEO && category == "Tech" -> "subject:(computer OR technology OR software OR open)"
            kind == MediaKind.AUDIO && category == "Music" -> "subject:(music OR ambient OR electronic OR instrumental)"
            kind == MediaKind.AUDIO && category == "Podcasts" -> "subject:(podcast OR talk OR science)"
            kind == MediaKind.AUDIO && category == "Classical" -> "subject:(classical OR orchestra OR piano)"
            kind == MediaKind.VIDEO -> "collection:(prelinger OR animationandcartoons OR nasa OR opensource_movies)"
            kind == MediaKind.AUDIO -> "collection:(netlabels OR audio_music OR jamendo OR opensource_audio)"
            else -> "collection:(nasa OR metropolitanmuseumofart-gallery)"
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
            MediaKind.IMAGE -> " AND mediatype:image"
            null -> " AND (mediatype:movies OR mediatype:audio OR mediatype:image)"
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
                val isImageItem = mediatype == "image"

                val formats = mutableListOf<MediaFormatOption>()
                var bestDurationSec: Long? = null

                if (filesArray != null) {
                    for (i in 0 until filesArray.length()) {
                        val f = filesArray.optJSONObject(i) ?: continue
                        val name = f.optString("name")
                        if (name.isBlank() || name.startsWith("_")) continue
                        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
                        val allowedExt = setOf("mp4", "webm", "mkv", "mp3", "m4a", "ogg", "wav", "jpg", "jpeg", "png", "webp")
                        if (ext !in allowedExt) continue
                        if (ext in setOf("jpg", "jpeg", "png", "webp") && name.contains("thumb", true)) continue

                        val size = f.optString("size").toLongOrNull() ?: continue
                        if (size < 10_000L) continue

                        val height = f.optString("height").toIntOrNull()
                        val lengthStr = f.optString("length")
                        val durSec = parseLengthToSeconds(lengthStr)
                        if (durSec != null && (bestDurationSec == null || durSec > bestDurationSec)) {
                            bestDurationSec = durSec
                        }
                        val isImageFile = ext in setOf("jpg", "jpeg", "png", "webp")
                        val isAudioFile = !isImageFile && ext in setOf("mp3", "m4a", "ogg", "wav")
                        val safeEncodedPath = name.split("/").joinToString("/") {
                            URLEncoder.encode(it, "UTF-8").replace("+", "%20")
                        }
                        val dlUrl = "https://archive.org/download/$encodedId/$safeEncodedPath"
                        val resLabel = when {
                            isImageFile -> if (height != null) "${height}px" else "Image"
                            isAudioFile -> f.optString("bitrate").takeIf { it.isNotBlank() }?.let { "${it}kbps" }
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
                                videoCodec = f.optString("format").ifBlank { null }.takeIf { !isAudioFile && !isImageFile },
                                audioCodec = if (isAudioFile) f.optString("format").ifBlank { ext.uppercase(Locale.US) } else if (!isImageFile) "AAC/Included" else null,
                                frameRate = null,
                                hasAudio = !isImageFile,
                                isAudioOnly = isAudioFile,
                                isImage = isImageFile,
                                supportsRange = true,
                            )
                        )
                    }
                }

                val distinctFormats = formats
                    .distinctBy { "${it.format}_${it.resolution}_${it.isAudioOnly}_${it.isImage}" }
                    .sortedWith(
                        compareBy<MediaFormatOption> {
                            when {
                                !it.isAudioOnly && !it.isImage -> 0
                                it.isAudioOnly -> 1
                                else -> 2
                            }
                        }
                            .thenByDescending { it.resolution?.removeSuffix("p")?.removeSuffix("px")?.toIntOrNull() ?: 0 }
                            .thenByDescending { it.fileSizeBytes ?: 0L }
                    )
                    .take(14)

                val thumbUrl = "https://archive.org/services/img/$encodedId"
                val finalFormats = if (distinctFormats.none { it.isImage }) {
                    distinctFormats + MediaFormatOption(
                        id = "${identifier}_cover_img",
                        url = thumbUrl,
                        format = "JPG",
                        resolution = "Cover",
                        fileSizeBytes = null,
                        videoCodec = null,
                        audioCodec = null,
                        frameRate = null,
                        hasAudio = false,
                        isAudioOnly = false,
                        isImage = true,
                        labelOverride = "Poster / Cover",
                        supportsRange = false,
                    )
                } else {
                    distinctFormats
                }

                val kind = when {
                    isImageItem -> MediaKind.IMAGE
                    isAudioItem || (distinctFormats.isNotEmpty() && distinctFormats.all { it.isAudioOnly }) -> MediaKind.AUDIO
                    else -> MediaKind.VIDEO
                }
                val qualityBadge = finalFormats.firstOrNull { !it.isAudioOnly && !it.isImage }?.resolution
                    ?: finalFormats.firstOrNull { it.isAudioOnly }?.format
                    ?: finalFormats.firstOrNull()?.format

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
                        formats = finalFormats,
                        platformBadge = "Archive.org",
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
                    val kind = expectedKind ?: when (mediaType) {
                        "audio" -> MediaKind.AUDIO
                        "image" -> MediaKind.IMAGE
                        else -> MediaKind.VIDEO
                    }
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
                            qualityLabel = when (kind) {
                                MediaKind.AUDIO -> "AUDIO"
                                MediaKind.IMAGE -> "IMAGE"
                                MediaKind.VIDEO -> "OPEN"
                            },
                            kind = kind,
                            creator = creator,
                            description = desc,
                            license = "Open Archive",
                            downloadsCount = doc.optLong("downloads", 0L),
                            formats = emptyList(),
                            platformBadge = "Archive.org",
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
    val socialMetadata = SocialMetadataProvider()

    val allProviders: List<MediaProvider> = listOf(internetArchive, directUrl)
    val providerInfos: List<ProviderInfo> = allProviders.map { it.info }

    suspend fun resolveAnyUrl(rawUrl: String): Result<MediaItem> {
        val normalized = Formatters.normalizeUrl(rawUrl)
        if (!Formatters.isValidMediaUrl(normalized)) {
            return Result.failure(IllegalArgumentException("Enter a valid public HTTPS or HTTP URL."))
        }
        val platform = PlatformDetector.detect(normalized)
        return when {
            internetArchive.canHandleUrl(normalized) -> internetArchive.resolveUrl(normalized)
            platform.isSocialPlatform -> socialMetadata.inspectSocialUrl(normalized, platform)
            else -> directUrl.resolveUrl(normalized)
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
