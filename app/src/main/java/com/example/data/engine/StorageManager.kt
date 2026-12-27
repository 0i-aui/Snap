package com.example.data.engine

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.example.core.model.LocalMediaItem
import com.example.core.model.MediaKind
import com.example.core.model.StorageInfo
import java.io.File
import java.util.UUID

class StorageManager(private val context: Context) {

    fun getStorageInfo(): StorageInfo {
        val downloadsSize = dirSize(File(context.filesDir, "downloads"))
        val extractedSize = dirSize(File(context.filesDir, "extracted"))
        val cacheSize = dirSize(context.cacheDir)
        val stat = runCatching { StatFs(context.filesDir.absolutePath) }.getOrNull()
        val available = stat?.availableBytes ?: 0L
        val total = stat?.totalBytes ?: 0L
        return StorageInfo(
            usedAppBytes = downloadsSize + extractedSize,
            cacheTempBytes = cacheSize,
            availableDeviceBytes = available,
            totalDeviceBytes = total,
            downloadDirLabel = "App Scoped Storage / PulseMedia",
        )
    }

    fun clearTempCache(): Long {
        val tempDir = File(context.cacheDir, "dl_parts")
        val before = dirSize(tempDir)
        tempDir.listFiles()?.forEach { file ->
            runCatching { file.deleteRecursively() }
        }
        val imageCache = File(context.cacheDir, "image_cache")
        val imgBefore = dirSize(imageCache)
        imageCache.listFiles()?.forEach { runCatching { it.deleteRecursively() } }
        return before + imgBefore
    }

    fun shareMedia(item: LocalMediaItem) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = item.mimeType.ifBlank { if (item.kind == MediaKind.AUDIO) "audio/*" else "video/*" }
            val uri = if (item.contentUri != null) {
                Uri.parse(item.contentUri)
            } else {
                val file = File(item.filePath)
                if (!file.exists()) return
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            }
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, item.title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, item.title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }

    fun importFromSafUri(uri: Uri): LocalMediaItem? {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
        var displayName = "Imported Media"
        var sizeBytes = 0L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) displayName = c.getString(nameIdx) ?: displayName
                if (sizeIdx >= 0) sizeBytes = c.getLong(sizeIdx)
            }
        }
        val mime = context.contentResolver.getType(uri) ?: "video/mp4"
        val isAudio = mime.startsWith("audio/")
        val ext = displayName.substringAfterLast('.', if (isAudio) "mp3" else "mp4").uppercase()
        var durationMs = 0L
        var artist = "Local Device"
        var album = "Imported"
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() } ?: artist
            album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.takeIf { it.isNotBlank() } ?: album
        } catch (_: Exception) {
        } finally {
            runCatching { retriever.release() }
        }
        return LocalMediaItem(
            id = "saf_${UUID.randomUUID()}",
            title = displayName.substringBeforeLast('.').ifBlank { displayName },
            artist = artist,
            album = album,
            filePath = "",
            contentUri = uri.toString(),
            thumbnailUrl = null,
            sourceName = "Device Storage",
            mimeType = mime,
            format = ext,
            resolution = null,
            sizeBytes = sizeBytes,
            durationMs = durationMs,
            kind = if (isAudio) MediaKind.AUDIO else MediaKind.VIDEO,
            isFavorite = false,
            lastPlayedAt = 0L,
            playbackPositionMs = 0L,
            addedAt = System.currentTimeMillis(),
            sha256Checksum = null,
        )
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        var total = 0L
        dir.walkTopDown().forEach { if (it.isFile) total += it.length() }
        return total
    }
}
