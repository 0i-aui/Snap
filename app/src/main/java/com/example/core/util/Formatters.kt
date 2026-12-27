package com.example.core.util

import java.net.URI
import java.util.Locale
import java.util.regex.Pattern

object Formatters {
    private val URL_REGEX = Pattern.compile("https?://[^\\s<>\"']+", Pattern.CASE_INSENSITIVE)

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var idx = 0
        while (value >= 1024.0 && idx < units.lastIndex) {
            value /= 1024.0
            idx++
        }
        return if (idx == 0) {
            "${bytes} B"
        } else {
            String.format(Locale.US, "%.1f %s", value, units[idx])
        }
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "--"
        return "${formatBytes(bytesPerSec)}/s"
    }

    fun formatEta(seconds: Long): String {
        if (seconds <= 0L) return "--"
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return when {
            h > 0 -> String.format(Locale.US, "%dh %02dm", h, m)
            m > 0 -> String.format(Locale.US, "%dm %02ds", m, s)
            else -> "${s}s"
        }
    }

    fun formatDurationMs(ms: Long): String {
        if (ms <= 0L) return "0:00"
        return formatDurationSec(ms / 1000L)
    }

    fun formatDurationSec(sec: Long): String {
        if (sec <= 0L) return "0:00"
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%d:%02d", m, s)
        }
    }

    /**
     * Generates a safe filename preventing path traversal, reserved chars, and excessive length.
     */
    fun sanitizeFileName(rawName: String, fallbackExt: String = "mp4"): String {
        val baseOnly = rawName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._\\-\\u0600-\\u06FF ]"), "_")
            .replace(Regex("\\.{2,}"), "_")
            .trim()
            .trim('.')
            .replace(Regex("\\s+"), "_")

        val safeBase = if (baseOnly.isBlank()) "pulsemedia_${System.currentTimeMillis()}" else baseOnly
        val truncated = if (safeBase.length > 96) safeBase.take(96) else safeBase
        val hasExt = truncated.contains('.') && truncated.substringAfterLast('.').length in 2..5
        val ext = fallbackExt.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "").ifBlank { "bin" }
        return if (hasExt) truncated else "$truncated.$ext"
    }

    /**
     * Strict URL validation: allows only https/http schemes with a non-empty public host.
     * Blocks localhost, loopback, link-local metadata, private IPv4/IPv6 ranges, and local domains.
     */
    fun isValidMediaUrl(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > 2048) return false
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
            if (scheme != "https" && scheme != "http") return false
            val host = uri.host ?: return false
            if (host.isBlank()) return false
            isSafePublicHost(host)
        } catch (_: Exception) {
            false
        }
    }

    fun isHttpsUrl(raw: String): Boolean {
        return raw.trim().startsWith("https://", ignoreCase = true) && isValidMediaUrl(raw)
    }

    fun isSafePublicHost(rawHost: String): Boolean {
        val host = rawHost.trim().trim('[', ']').lowercase(Locale.US)
        if (host.isBlank()) return false
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal")) {
            return false
        }
        if (host == "::1" || host == "0:0:0:0:0:0:0:1" || host == "::" || host == "0.0.0.0") {
            return false
        }
        if (host.startsWith("fe80:") || host.startsWith("fc") || host.startsWith("fd") || host.startsWith("::ffff:")) {
            return false
        }
        val ipv4Match = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$").matchEntire(host)
        if (ipv4Match != null) {
            val octets = ipv4Match.groupValues.drop(1).mapNotNull { it.toIntOrNull() }
            if (octets.size != 4 || octets.any { it !in 0..255 }) return false
            val a = octets[0]
            val b = octets[1]
            if (a == 0 || a == 10 || a == 127) return false
            if (a == 169 && b == 254) return false
            if (a == 172 && b in 16..31) return false
            if (a == 192 && b == 168) return false
            if (a == 100 && b in 64..127) return false
        }
        return true
    }

    /**
     * Normalizes user-entered URLs, defaulting bare domains to HTTPS.
     */
    fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return when {
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("http://", ignoreCase = true) -> trimmed
            trimmed.contains(".") && !trimmed.contains(" ") -> "https://$trimmed"
            else -> trimmed
        }
    }

    fun extractFirstUrl(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val matcher = URL_REGEX.matcher(text)
        return if (matcher.find()) {
            matcher.group().trimEnd('.', ',', ')', ']', '!', '?', '؟', '،', ';', ':', '»', '«')
        } else null
    }

    fun guessMimeFromExtension(ext: String): String {
        return when (ext.lowercase(Locale.US).removePrefix(".")) {
            "mp4", "m4v" -> "video/mp4"
            "webm" -> "video/webm"
            "mkv" -> "video/x-matroska"
            "mov" -> "video/quicktime"
            "mp3" -> "audio/mpeg"
            "m4a", "aac" -> "audio/mp4"
            "ogg", "opus" -> "audio/ogg"
            "wav" -> "audio/wav"
            "flac" -> "audio/flac"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "avif" -> "image/avif"
            "bmp" -> "image/bmp"
            else -> "application/octet-stream"
        }
    }

    fun isAudioExtension(ext: String): Boolean {
        return ext.lowercase(Locale.US).removePrefix(".") in setOf(
            "mp3", "m4a", "aac", "ogg", "opus", "wav", "flac",
        )
    }

    fun isImageExtension(ext: String): Boolean {
        return ext.lowercase(Locale.US).removePrefix(".") in setOf(
            "jpg", "jpeg", "png", "webp", "gif", "avif", "bmp",
        )
    }

    fun parseSubtitles(content: String): List<com.example.core.model.SubtitleCue> {
        val cues = mutableListOf<com.example.core.model.SubtitleCue>()
        val blocks = content.replace("\r\n", "\n").split(Regex("\n\\s*\n"))
        val timeRegex = Regex("(\\d{1,2}:)?(\\d{2}):(\\d{2})[,.](\\d{3})\\s*-->\\s*(\\d{1,2}:)?(\\d{2}):(\\d{2})[,.](\\d{3})")

        fun toMs(h: String?, m: String, s: String, ms: String): Long {
            val hours = h?.removeSuffix(":")?.toLongOrNull() ?: 0L
            return hours * 3600_000L + m.toLong() * 60_000L + s.toLong() * 1000L + ms.toLong()
        }

        for (block in blocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val timeLineIdx = lines.indexOfFirst { timeRegex.containsMatchIn(it) }
            if (timeLineIdx == -1) continue
            val match = timeRegex.find(lines[timeLineIdx]) ?: continue
            val g = match.groupValues
            val start = toMs(g[1].ifEmpty { null }, g[2], g[3], g[4])
            val end = toMs(g[5].ifEmpty { null }, g[6], g[7], g[8])
            val text = lines.drop(timeLineIdx + 1).joinToString("\n").replace(Regex("<[^>]+>"), "")
            if (text.isNotBlank() && end > start) {
                cues.add(com.example.core.model.SubtitleCue(start, end, text))
            }
        }
        return cues
    }
}
