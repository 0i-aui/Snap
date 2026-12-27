package com.example.data.network

import android.content.Context
import android.media.MediaMetadataRetriever
import com.example.core.model.AppSettings
import com.example.core.model.DownloadStatus
import com.example.core.model.DownloadTask
import com.example.core.model.LocalMediaItem
import com.example.core.model.MediaFormatOption
import com.example.core.model.MediaItem
import com.example.core.model.MediaKind
import com.example.core.util.Formatters
import com.example.data.database.MediaRepository
import com.example.media.DownloadService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class DownloadEngine(
    private val context: Context,
    private val repository: MediaRepository,
    private val settingsProvider: () -> AppSettings,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeFlags = ConcurrentHashMap<String, DownloadStatus>()

    private val downloadsDir: File
        get() = File(context.filesDir, "downloads").apply { mkdirs() }

    private val tempDir: File
        get() = File(context.cacheDir, "dl_parts").apply { mkdirs() }

    private fun getConcurrencySemaphore(): Semaphore {
        return Semaphore(settingsProvider().maxConcurrentDownloads.coerceIn(1, 4))
    }

    @Volatile
    private var lastMaxConcurrent = 2

    @Volatile
    private var semaphore = Semaphore(2)

    private fun acquireSemaphore(): Semaphore {
        val desired = settingsProvider().maxConcurrentDownloads.coerceIn(1, 4)
        if (desired != lastMaxConcurrent) {
            lastMaxConcurrent = desired
            semaphore = Semaphore(desired)
        }
        return semaphore
    }

    suspend fun enqueue(item: MediaItem, format: MediaFormatOption): Result<DownloadTask> {
        val settings = settingsProvider()
        if (!Formatters.isValidMediaUrl(format.url)) {
            return Result.failure(IllegalArgumentException("Invalid media URL."))
        }
        if (settings.wifiOnlyDownloads && !SafeHttpClient.isWifiConnected(context)) {
            return Result.failure(IllegalStateException("Wi-Fi-only mode is enabled. Connect to Wi-Fi or disable it in Settings."))
        }
        val existing = repository.findDownloadByUrl(format.url)
        if (existing != null && existing.status != DownloadStatus.FAILED) {
            return Result.failure(IllegalStateException("Duplicate URL: already in Downloads (${existing.status.name.lowercase()})."))
        }

        val id = UUID.randomUUID().toString()
        val ext = format.format.lowercase()
        val safeName = Formatters.sanitizeFileName("${item.title}_${format.resolution ?: format.format}", ext)
        val finalFile = uniqueFile(downloadsDir, safeName)
        val partFile = File(tempDir, "$id.part")
        val now = System.currentTimeMillis()
        val kind = if (format.isAudioOnly || Formatters.isAudioExtension(ext)) MediaKind.AUDIO else MediaKind.VIDEO

        val task = DownloadTask(
            id = id,
            title = item.title,
            url = format.url,
            sourceName = item.sourceName,
            thumbnailUrl = item.thumbnailUrl,
            fileName = finalFile.name,
            localPath = finalFile.absolutePath,
            tempPath = partFile.absolutePath,
            mimeType = Formatters.guessMimeFromExtension(ext),
            format = format.format,
            resolution = format.resolution,
            kind = kind,
            totalBytes = format.fileSizeBytes ?: 0L,
            downloadedBytes = 0L,
            speedBytesPerSec = 0L,
            etaSeconds = 0L,
            supportsRange = format.supportsRange,
            status = DownloadStatus.QUEUED,
            errorMessage = null,
            sha256Checksum = null,
            durationSec = item.durationSec ?: 0L,
            retryCount = 0,
            createdAt = now,
            updatedAt = now,
        )

        repository.upsertDownload(task)
        startTask(task.id)
        return Result.success(task)
    }

    fun startTask(id: String) {
        if (activeJobs[id]?.isActive == true) return
        activeFlags[id] = DownloadStatus.DOWNLOADING
        val job = scope.launch {
            val sem = acquireSemaphore()
            sem.withPermit {
                executeDownload(id)
            }
        }
        activeJobs[id] = job
    }

    suspend fun pause(id: String) {
        activeFlags[id] = DownloadStatus.PAUSED
        activeJobs[id]?.cancel()
        activeJobs.remove(id)
        repository.updateDownloadStatus(id, DownloadStatus.PAUSED)
        updateServiceState()
    }

    suspend fun resume(id: String) {
        val task = repository.getDownloadById(id) ?: return
        if (settingsProvider().wifiOnlyDownloads && !SafeHttpClient.isWifiConnected(context)) {
            repository.markDownloadFailed(id, "Wi-Fi required for resume.", task.retryCount)
            return
        }
        repository.updateDownloadStatus(id, DownloadStatus.QUEUED)
        startTask(id)
    }

    suspend fun cancel(id: String) {
        activeFlags[id] = DownloadStatus.CANCELLED
        activeJobs[id]?.cancel()
        activeJobs.remove(id)
        repository.getDownloadById(id)?.let { task ->
            runCatching { File(task.tempPath).delete() }
        }
        repository.updateDownloadStatus(id, DownloadStatus.CANCELLED)
        updateServiceState()
    }

    suspend fun delete(id: String) {
        activeFlags[id] = DownloadStatus.CANCELLED
        activeJobs[id]?.cancel()
        activeJobs.remove(id)
        repository.getDownloadById(id)?.let { task ->
            runCatching { File(task.tempPath).delete() }
            runCatching { File(task.localPath).delete() }
        }
        repository.deleteDownload(id)
        updateServiceState()
    }

    private suspend fun executeDownload(id: String) {
        val task = repository.getDownloadById(id) ?: return
        val settings = settingsProvider()
        val maxRetries = settings.autoRetryCount.coerceIn(0, 5)
        var attempt = 0

        if (settings.downloadNotifications) {
            DownloadService.startOrUpdate(context, task.title, 0, activeJobs.size)
        }

        while (attempt <= maxRetries) {
            try {
                if (activeFlags[id] == DownloadStatus.PAUSED || activeFlags[id] == DownloadStatus.CANCELLED) {
                    return
                }
                if (settings.wifiOnlyDownloads && !SafeHttpClient.isWifiConnected(context)) {
                    throw IllegalStateException("Wi-Fi disconnected.")
                }

                val partFile = File(task.tempPath)
                partFile.parentFile?.mkdirs()
                val existingBytes = if (partFile.exists()) partFile.length() else 0L

                val requestBuilder = Request.Builder()
                    .url(task.url)
                    .header("User-Agent", SafeHttpClient.USER_AGENT)

                val useRange = existingBytes > 0L
                if (useRange) {
                    requestBuilder.header("Range", "bytes=$existingBytes-")
                }

                repository.updateDownloadStatus(id, DownloadStatus.DOWNLOADING)

                SafeHttpClient.client.newCall(requestBuilder.build()).execute().use { response ->
                    if (response.code == 416) {
                        // Already downloaded completely
                        finalizeDownload(task, partFile)
                        return
                    }
                    if (!response.isSuccessful && response.code != 206) {
                        throw IllegalStateException("HTTP ${response.code}: ${response.message}")
                    }

                    val body = response.body ?: throw IllegalStateException("Empty response body.")
                    val isPartial = response.code == 206
                    val acceptRanges = isPartial ||
                        response.header("Accept-Ranges")?.equals("bytes", ignoreCase = true) == true

                    val contentLength = body.contentLength()
                    val totalBytes = when {
                        isPartial -> existingBytes + contentLength.coerceAtLeast(0L)
                        contentLength > 0L -> contentLength
                        task.totalBytes > 0L -> task.totalBytes
                        else -> 0L
                    }

                    var downloaded = if (isPartial) existingBytes else 0L
                    if (!isPartial && partFile.exists()) {
                        partFile.delete()
                    }

                    val outputStream = if (isPartial) {
                        FileOutputStream(partFile, true)
                    } else {
                        FileOutputStream(partFile, false)
                    }

                    outputStream.use { out ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(32 * 1024)
                            var bytesRead: Int
                            var lastReportTime = System.currentTimeMillis()
                            var bytesSinceReport = 0L

                            while (input.read(buffer).also { bytesRead = it } != -1) {
                                val flag = activeFlags[id]
                                if (flag == DownloadStatus.PAUSED) {
                                    repository.updateDownloadProgress(
                                        id, downloaded, totalBytes, 0L, 0L, acceptRanges, DownloadStatus.PAUSED,
                                    )
                                    return
                                }
                                if (flag == DownloadStatus.CANCELLED) {
                                    return
                                }

                                out.write(buffer, 0, bytesRead)
                                downloaded += bytesRead
                                bytesSinceReport += bytesRead

                                val now = System.currentTimeMillis()
                                val elapsed = now - lastReportTime
                                if (elapsed >= 450L) {
                                    val speed = (bytesSinceReport * 1000L) / elapsed.coerceAtLeast(1L)
                                    val eta = if (totalBytes > downloaded && speed > 0L) {
                                        (totalBytes - downloaded) / speed
                                    } else {
                                        0L
                                    }
                                    repository.updateDownloadProgress(
                                        id, downloaded, totalBytes, speed, eta, acceptRanges, DownloadStatus.DOWNLOADING,
                                    )
                                    if (settings.downloadNotifications && totalBytes > 0L) {
                                        val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                        DownloadService.startOrUpdate(context, task.title, pct, activeJobs.size)
                                    }
                                    lastReportTime = now
                                    bytesSinceReport = 0L
                                }
                            }
                            out.flush()
                        }
                    }

                    finalizeDownload(task, partFile)
                    return
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                attempt++
                if (attempt > maxRetries) {
                    val msg = e.message?.take(180) ?: "Download failed."
                    repository.markDownloadFailed(id, msg, task.retryCount + attempt)
                    activeJobs.remove(id)
                    activeFlags.remove(id)
                    updateServiceState()
                    return
                }
                kotlinx.coroutines.delay(1500L * attempt)
            }
        }
    }

    private suspend fun finalizeDownload(task: DownloadTask, partFile: File) {
        val targetFile = File(task.localPath)
        targetFile.parentFile?.mkdirs()

        // Ensure target path stays strictly inside downloadsDir (path traversal defense)
        val canonicalDir = downloadsDir.canonicalPath
        val canonicalTarget = targetFile.canonicalPath
        if (!canonicalTarget.startsWith(canonicalDir)) {
            throw SecurityException("Invalid output path detected.")
        }

        if (targetFile.exists()) targetFile.delete()
        if (!partFile.renameTo(targetFile)) {
            partFile.copyTo(targetFile, overwrite = true)
            partFile.delete()
        }

        val finalSize = targetFile.length()
        val checksum = computeSha256(targetFile)
        val durationMs = extractDurationMs(targetFile.absolutePath)

        repository.markDownloadCompleted(task.id, finalSize, checksum, targetFile.absolutePath)

        // Automatically register in Media Library
        repository.upsertLibraryItem(
            LocalMediaItem(
                id = "dl_${task.id}",
                title = task.title,
                artist = task.sourceName,
                album = "Downloads",
                filePath = targetFile.absolutePath,
                contentUri = null,
                thumbnailUrl = task.thumbnailUrl,
                sourceName = task.sourceName,
                mimeType = task.mimeType,
                format = task.format,
                resolution = task.resolution,
                sizeBytes = finalSize,
                durationMs = if (durationMs > 0L) durationMs else task.durationSec * 1000L,
                kind = task.kind,
                isFavorite = false,
                lastPlayedAt = 0L,
                playbackPositionMs = 0L,
                addedAt = System.currentTimeMillis(),
                sha256Checksum = checksum,
            )
        )

        activeJobs.remove(task.id)
        activeFlags.remove(task.id)

        if (settingsProvider().downloadNotifications) {
            DownloadService.notifyCompleted(context, task.title)
        }
        updateServiceState()
    }

    private fun updateServiceState() {
        val stillActive = activeJobs.values.any { it.isActive }
        if (!stillActive) {
            DownloadService.stop(context)
        }
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val stem = name.substringBeforeLast('.')
        val ext = name.substringAfterLast('.', "")
        var counter = 1
        while (candidate.exists()) {
            val suffix = if (ext.isNotEmpty()) "_$counter.$ext" else "_$counter"
            candidate = File(dir, "$stem$suffix")
            counter++
        }
        return candidate
    }

    private fun computeSha256(file: File): String = withContextOrInline {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(16 * 1024)
            var read: Int
            while (input.read(buf).also { read = it } != -1) {
                md.update(buf, 0, read)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }.take(32)
    }

    private fun <T> withContextOrInline(block: () -> T): T = block()

    private fun extractDurationMs(path: String): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(path)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    @Suppress("unused")
    private fun verifyRangeSupport(file: File) {
        if (!file.exists()) return
        runCatching { RandomAccessFile(file, "r").use { it.length() } }
    }
}
