package com.snap.downloader.download

import android.content.Context
import android.os.Environment
import android.util.Log
import com.snap.downloader.core.NativeCore
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.mapper.VideoFormat
import com.yausername.youtubedl_android.mapper.VideoInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** One selectable row in the quality sheet. */
data class QualityChoice(
    val label: String,
    val height: Int,
    val formatSelector: String,
    val audioOnly: Boolean,
    val approxBytes: Long
)

/** What the extractor found behind a link. [error] is set when the link could not be read. */
data class ProbeResult(
    val url: String,
    val title: String,
    val uploader: String?,
    val thumbnail: String?,
    val durationSeconds: Int,
    val choices: List<QualityChoice>,
    val error: String? = null
)

enum class EngineState { STARTING, READY, FAILED }

/**
 * The download core for stage 1.
 *
 * Queue, pause, resume and file handling all live here. Pause is honest about how yt-dlp
 * works: the running process is killed and the partial file stays on disk, and resume runs
 * the same command again with --continue so yt-dlp picks up from the bytes it already has.
 */
object SnapDownloader {

    private const val TAG = "SnapDownloader"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _items = MutableStateFlow<List<DownloadItem>>(emptyList())
    val items: StateFlow<List<DownloadItem>> = _items.asStateFlow()

    private val _engineState = MutableStateFlow(EngineState.STARTING)
    val engineState: StateFlow<EngineState> = _engineState.asStateFlow()

    @Volatile private var context: Context? = null
    @Volatile private var store: DownloadStore? = null
    @Volatile private var nativeCore = false
    private val userPaused = mutableSetOf<String>()
    private var runner: Job? = null
    private var booted = false

    fun attach(appContext: Context) {
        if (booted) return
        booted = true
        val ctx = appContext.applicationContext
        context = ctx
        val diskStore = DownloadStore(File(ctx.filesDir, "downloads.json"))
        store = diskStore
        nativeCore = NativeCore.available &&
            runCatching { NativeCore.init(diskStore.file().absolutePath) }.getOrDefault(false)
        scope.launch {
            val restored = if (nativeCore) {
                runCatching { DownloadItem.listFromJson(NativeCore.loadQueue()) }.getOrDefault(emptyList())
            } else {
                diskStore.load()
            }
            _items.value = restored.map { item ->
                if (item.state == DownloadState.RUNNING || item.state == DownloadState.QUEUED) {
                    item.copy(state = DownloadState.PAUSED)
                } else {
                    item
                }
            }
            bootEngine(ctx)
        }
    }

    private suspend fun bootEngine(ctx: Context) {
        try {
            withContext(Dispatchers.IO) {
                YoutubeDL.getInstance().init(ctx)
                FFmpeg.getInstance().init(ctx)
            }
            _engineState.value = EngineState.READY
        } catch (t: Throwable) {
            Log.e(TAG, "engine init failed", t)
            _engineState.value = EngineState.FAILED
        }
    }

    fun downloadDir(ctx: Context): File {
        val base = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(ctx.filesDir, "Download")
        if (!base.exists()) base.mkdirs()
        return base
    }

    fun coreLabel(): String = NativeCore.label()

    fun ytDlpVersion(ctx: Context): String = runCatching {
        YoutubeDL.getInstance().versionName(ctx) ?: "unknown"
    }.getOrDefault("unknown")

    suspend fun probe(url: String): ProbeResult = withContext(Dispatchers.IO) {
        try {
            val request = YoutubeDLRequest(url).addOption("--no-playlist")
            val info = YoutubeDL.getInstance().getInfo(request)
            ProbeResult(
                url = url,
                title = info.title ?: url,
                uploader = info.uploader,
                thumbnail = info.thumbnail,
                durationSeconds = info.duration,
                choices = buildChoices(info)
            )
        } catch (canceled: CancellationException) {
            throw canceled
        } catch (t: Throwable) {
            Log.w(TAG, "probe failed", t)
            ProbeResult(
                url = url,
                title = url,
                uploader = null,
                thumbnail = null,
                durationSeconds = 0,
                choices = emptyList(),
                error = t.message ?: "unreadable link"
            )
        }
    }

    private fun buildChoices(info: VideoInfo): List<QualityChoice> {
        val formats: List<VideoFormat> = info.formats ?: arrayListOf()
        val audio = formats.filter { it.vcodec == "none" && it.acodec != "none" }
        val bestAudioBytes = audio.maxByOrNull { it.abr }?.let { sizeOf(it) } ?: 0L
        val video = formats.filter { it.vcodec != "none" && it.height > 0 }
        val bestPerHeight = video.groupBy { it.height }
            .mapValues { (_, group) -> group.maxByOrNull { it.tbr } }

        val choices = mutableListOf<QualityChoice>()
        choices += QualityChoice("Best available", 0, "bv*+ba/b", false, 0L)
        bestPerHeight.keys.sortedDescending().take(5).forEach { height ->
            val format = bestPerHeight[height] ?: return@forEach
            choices += QualityChoice(
                label = "${height}p",
                height = height,
                formatSelector = "bv*[height<=$height]+ba/b[height<=$height]/b",
                audioOnly = false,
                approxBytes = sizeOf(format) + bestAudioBytes
            )
        }
        if (audio.isNotEmpty()) {
            choices += QualityChoice(
                label = "Audio only (M4A)",
                height = 0,
                formatSelector = "ba[ext=m4a]/ba/b",
                audioOnly = true,
                approxBytes = bestAudioBytes
            )
        }
        return choices
    }

    private fun sizeOf(format: VideoFormat): Long =
        if (format.fileSize > 0) format.fileSize else format.fileSizeApproximate

    fun enqueue(url: String, title: String, thumbnail: String?, choice: QualityChoice): String {
        val item = DownloadItem(
            id = UUID.randomUUID().toString(),
            url = url,
            title = title.ifBlank { url },
            thumbnail = thumbnail,
            formatLabel = choice.label,
            formatSelector = choice.formatSelector,
            audioOnly = choice.audioOnly
        )
        _items.update { it + item }
        persist()
        DownloadService.start(context)
        ensureRunner()
        return item.id
    }

    fun pause(id: String) {
        userPaused += id
        update(id) { it.copy(state = DownloadState.PAUSED, etaSeconds = 0) }
        YoutubeDL.getInstance().destroyProcessById(id)
        persist()
    }

    fun resume(id: String) {
        userPaused -= id
        update(id) { it.copy(state = DownloadState.QUEUED, error = null) }
        persist()
        DownloadService.start(context)
        ensureRunner()
    }

    fun cancel(id: String) {
        userPaused -= id
        YoutubeDL.getInstance().destroyProcessById(id)
        update(id) { it.copy(state = DownloadState.CANCELED, progress = 0f, etaSeconds = 0) }
        persist()
    }

    fun remove(id: String) {
        userPaused -= id
        YoutubeDL.getInstance().destroyProcessById(id)
        _items.update { list -> list.filterNot { it.id == id } }
        persist()
    }

    private fun ensureRunner() {
        if (runner?.isActive == true) return
        runner = scope.launch {
            while (true) {
                val next = _items.value.firstOrNull { it.state == DownloadState.QUEUED } ?: break
                runItem(next.id)
            }
            DownloadService.stop(context)
        }
    }

    private suspend fun runItem(id: String) {
        val item = _items.value.firstOrNull { it.id == id } ?: return
        val ctx = context ?: return
        val targetDir = downloadDir(ctx)

        update(id) { it.copy(state = DownloadState.RUNNING, progress = 0f, error = null) }
        persist()

        val request = YoutubeDLRequest(item.url).apply {
            addOption("--no-playlist")
            addOption("--no-mtime")
            addOption("--newline")
            addOption("--continue")
            addOption("-o", File(targetDir, outputName(item)).absolutePath)
            addOption("-f", item.formatSelector)
            if (item.audioOnly) {
                addOption("-x")
                addOption("--audio-format", "m4a")
                addOption("--audio-quality", "0")
            } else {
                addOption("--merge-output-format", "mp4")
            }
        }

        try {
            val response = withContext(Dispatchers.IO) {
                YoutubeDL.getInstance().execute(request, id) { progress, eta, _ ->
                    update(id) {
                        it.copy(
                            progress = progress.coerceIn(0f, 1f),
                            etaSeconds = if (eta > 0) eta else it.etaSeconds
                        )
                    }
                }
            }
            val produced = findProducedFile(response.out) ?: newestFile(targetDir)
            update(id) {
                it.copy(
                    state = DownloadState.DONE,
                    progress = 1f,
                    etaSeconds = 0,
                    filePath = produced
                )
            }
        } catch (canceled: CancellationException) {
            throw canceled
        } catch (e: YoutubeDL.CanceledException) {
            val pausedByUser = userPaused.contains(id)
            update(id) {
                it.copy(state = if (pausedByUser) DownloadState.PAUSED else DownloadState.CANCELED)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "download failed", t)
            update(id) {
                it.copy(
                    state = DownloadState.FAILED,
                    error = t.message ?: "download failed",
                    etaSeconds = 0
                )
            }
        }
        persist()
    }

    private fun findProducedFile(out: String?): String? {
        if (out.isNullOrBlank()) return null
        val merged = Regex("Merging formats into \"(.+?)\"").findAll(out).lastOrNull()
        if (merged != null) return merged.groupValues[1]
        val destination = Regex("Destination: (.+)").findAll(out).lastOrNull()
        if (destination != null) return destination.groupValues[1].trim()
        return null
    }

    private fun newestFile(dir: File): String? = dir.listFiles()
        ?.filter { it.isFile && it.length() > 0 }
        ?.maxByOrNull { it.lastModified() }
        ?.absolutePath

    private fun update(id: String, block: (DownloadItem) -> DownloadItem) {
        _items.update { list -> list.map { if (it.id == id) block(it) else it } }
    }

    private fun persist() {
        val target = store ?: return
        val snapshot = _items.value
        scope.launch {
            val written = nativeCore &&
                runCatching { NativeCore.saveQueue(DownloadItem.listToJson(snapshot)) }.getOrDefault(false)
            if (!written) target.save(snapshot)
        }
    }

    /** File name for a finished download, decided by the Rust core when it is present. */
    private fun outputName(item: DownloadItem): String {
        if (!nativeCore) return "%(title).120B [%(id)s].%(ext)s"
        val safe = runCatching { NativeCore.fileName(item.title, "") }.getOrDefault("")
        if (safe.isBlank()) return "%(title).120B [%(id)s].%(ext)s"
        return "$safe [${item.id.take(8)}].%(ext)s"
    }
}
