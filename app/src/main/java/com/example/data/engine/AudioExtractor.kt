package com.example.data.engine

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import com.example.core.model.ConversionState
import com.example.core.model.LocalMediaItem
import com.example.core.model.MediaKind
import com.example.core.util.Formatters
import com.example.data.database.MediaRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID

/**
 * Native Android audio extraction engine using MediaExtractor, MediaMuxer, and MediaCodec.
 * Preserves original AAC audio streams with zero re-encoding loss when compatible.
 * Outputs standard M4A container files.
 */
class AudioExtractor(
    private val context: Context,
    private val repository: MediaRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var currentJob: Job? = null

    private val _state = MutableStateFlow(ConversionState())
    val state: StateFlow<ConversionState> = _state.asStateFlow()

    private val extractedDir: File
        get() = File(context.filesDir, "extracted").apply { mkdirs() }

    val supportedBitratesKbps: List<Int> = listOf(96, 128, 192, 256, 320)

    fun startExtraction(
        source: LocalMediaItem,
        bitrateKbps: Int,
        preserveOriginal: Boolean,
    ) {
        cancel()
        val safeBitrate = if (bitrateKbps in supportedBitratesKbps) bitrateKbps else 192
        val safeName = Formatters.sanitizeFileName("${source.title}_audio", "m4a")
        val outputFile = File(extractedDir, "${UUID.randomUUID().toString().take(6)}_$safeName")

        _state.value = ConversionState(
            isRunning = true,
            sourceTitle = source.title,
            outputFormat = "M4A",
            bitrateKbps = safeBitrate,
            progress = 0f,
            statusText = "Inspecting audio track...",
        )

        currentJob = scope.launch {
            try {
                val extractor = MediaExtractor()
                try {
                    if (source.contentUri != null) {
                        extractor.setDataSource(context, Uri.parse(source.contentUri), null)
                    } else {
                        extractor.setDataSource(source.filePath)
                    }

                    var audioTrackIdx = -1
                    var audioFormat: MediaFormat? = null
                    for (i in 0 until extractor.trackCount) {
                        val fmt = extractor.getTrackFormat(i)
                        val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                        if (mime.startsWith("audio/")) {
                            audioTrackIdx = i
                            audioFormat = fmt
                            break
                        }
                    }

                    if (audioTrackIdx == -1 || audioFormat == null) {
                        throw IllegalStateException("No audio track found in this media file.")
                    }

                    val inputMime = audioFormat.getString(MediaFormat.KEY_MIME).orEmpty()
                    val durationUs = if (audioFormat.containsKey(MediaFormat.KEY_DURATION)) {
                        audioFormat.getLong(MediaFormat.KEY_DURATION)
                    } else {
                        source.durationMs * 1000L
                    }

                    val canStreamCopy = preserveOriginal && inputMime == MediaFormat.MIMETYPE_AUDIO_AAC
                    extractor.selectTrack(audioTrackIdx)

                    if (canStreamCopy) {
                        _state.value = _state.value.copy(
                            statusText = "Copying AAC stream losslessly...",
                            modeUsed = "Lossless AAC Copy",
                        )
                        val muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                        try {
                            val muxTrack = muxer.addTrack(audioFormat)
                            muxer.start()
                            val buf = ByteBuffer.allocate(256 * 1024)
                            val info = MediaCodec.BufferInfo()
                            while (isActive) {
                                val sampleSize = extractor.readSampleData(buf, 0)
                                if (sampleSize < 0) break
                                info.offset = 0
                                info.size = sampleSize
                                info.presentationTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                                info.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                                } else {
                                    0
                                }
                                muxer.writeSampleData(muxTrack, buf, info)
                                if (durationUs > 0L) {
                                    val prog = (info.presentationTimeUs.toFloat() / durationUs.toFloat()).coerceIn(0f, 0.99f)
                                    _state.value = _state.value.copy(progress = prog)
                                }
                                extractor.advance()
                            }
                            muxer.stop()
                        } finally {
                            runCatching { muxer.release() }
                        }
                    } else {
                        _state.value = _state.value.copy(
                            statusText = "Transcoding to M4A ($safeBitrate kbps AAC)...",
                            modeUsed = "AAC ${safeBitrate} kbps",
                        )
                        transcodeToAacM4a(extractor, audioFormat, inputMime, outputFile, safeBitrate, durationUs) { prog ->
                            _state.value = _state.value.copy(progress = prog)
                        }
                    }

                    if (!isActive) {
                        outputFile.delete()
                        return@launch
                    }

                    val sizeBytes = outputFile.length()
                    if (sizeBytes <= 0L) {
                        throw IllegalStateException("Output file is empty.")
                    }

                    val newItem = LocalMediaItem(
                        id = "ext_${UUID.randomUUID()}",
                        title = "${source.title} (Audio)",
                        artist = source.artist.ifBlank { "Extracted Audio" },
                        album = "Extracted",
                        filePath = outputFile.absolutePath,
                        contentUri = null,
                        thumbnailUrl = source.thumbnailUrl,
                        sourceName = "PulseMedia Extractor",
                        mimeType = "audio/mp4",
                        format = "M4A",
                        resolution = "$safeBitrate kbps",
                        sizeBytes = sizeBytes,
                        durationMs = if (durationUs > 0L) durationUs / 1000L else source.durationMs,
                        kind = MediaKind.AUDIO,
                        isFavorite = false,
                        lastPlayedAt = 0L,
                        playbackPositionMs = 0L,
                        addedAt = System.currentTimeMillis(),
                        sha256Checksum = null,
                    )
                    repository.upsertLibraryItem(newItem)

                    _state.value = _state.value.copy(
                        isRunning = false,
                        progress = 1f,
                        outputPath = outputFile.absolutePath,
                        statusText = "Complete (${Formatters.formatBytes(sizeBytes)})",
                    )
                } finally {
                    runCatching { extractor.release() }
                }
            } catch (ce: CancellationException) {
                outputFile.delete()
                _state.value = ConversionState()
            } catch (e: Exception) {
                outputFile.delete()
                _state.value = _state.value.copy(
                    isRunning = false,
                    error = e.message ?: "Unsupported audio codec or corrupted file.",
                )
            }
        }
    }

    private fun transcodeToAacM4a(
        extractor: MediaExtractor,
        inputFormat: MediaFormat,
        inputMime: String,
        outputFile: File,
        bitrateKbps: Int,
        durationUs: Long,
        onProgress: (Float) -> Unit,
    ) {
        val sampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val channels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)

        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerTrack = -1
        var muxerStarted = false

        val decInfo = MediaCodec.BufferInfo()
        val encInfo = MediaCodec.BufferInfo()
        var inputEos = false
        var decEos = false
        var encEos = false

        // Retained decoder output buffer when encoder input is unavailable or smaller than chunk
        var pendingDecOutIdx = -1
        var pendingDecOffset = 0
        var pendingDecRemaining = 0
        var pendingDecPtsUs = 0L
        var pendingDecFlags = 0

        try {
            decoder = MediaCodec.createDecoderByType(inputMime).apply {
                configure(inputFormat, null, null, 0)
                start()
            }

            val outputFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrateKbps * 1000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(outputFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            while (!encEos) {
                if (currentJob?.isActive != true) throw CancellationException()

                if (!inputEos) {
                    val inIdx = decoder.dequeueInputBuffer(5000)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)!!
                        val size = extractor.readSampleData(inBuf, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEos = true
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                // Dequeue next decoded PCM buffer only if no previous buffer is still waiting
                if (!decEos && pendingDecOutIdx < 0) {
                    val outIdx = decoder.dequeueOutputBuffer(decInfo, 5000)
                    if (outIdx >= 0) {
                        pendingDecOutIdx = outIdx
                        pendingDecOffset = decInfo.offset
                        pendingDecRemaining = decInfo.size
                        pendingDecPtsUs = decInfo.presentationTimeUs
                        pendingDecFlags = decInfo.flags
                    }
                }

                // Feed pending decoded PCM data to encoder without dropping frames
                if (pendingDecOutIdx >= 0) {
                    val encInIdx = encoder.dequeueInputBuffer(5000)
                    if (encInIdx >= 0) {
                        val decBuf = decoder.getOutputBuffer(pendingDecOutIdx)!!
                        val encInBuf = encoder.getInputBuffer(encInIdx)!!
                        encInBuf.clear()

                        val isEosBuffer = (pendingDecFlags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        val chunkSize = pendingDecRemaining.coerceAtMost(encInBuf.remaining())
                        if (chunkSize > 0) {
                            val oldLimit = decBuf.limit()
                            decBuf.position(pendingDecOffset)
                            decBuf.limit(pendingDecOffset + chunkSize)
                            encInBuf.put(decBuf)
                            decBuf.limit(oldLimit)
                            pendingDecOffset += chunkSize
                            pendingDecRemaining -= chunkSize
                        }

                        val doneWithBuffer = pendingDecRemaining <= 0
                        val queueFlags = if (doneWithBuffer && isEosBuffer) {
                            decEos = true
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM
                        } else {
                            0
                        }
                        encoder.queueInputBuffer(encInIdx, 0, chunkSize, pendingDecPtsUs, queueFlags)

                        if (doneWithBuffer) {
                            decoder.releaseOutputBuffer(pendingDecOutIdx, false)
                            pendingDecOutIdx = -1
                        }
                    }
                }

                val encOutIdx = encoder.dequeueOutputBuffer(encInfo, 5000)
                if (encOutIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (!muxerStarted) {
                        muxerTrack = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    }
                } else if (encOutIdx >= 0) {
                    val encBuf = encoder.getOutputBuffer(encOutIdx)!!
                    if ((encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                        encInfo.size = 0
                    }
                    if (encInfo.size > 0 && muxerStarted) {
                        encBuf.position(encInfo.offset)
                        encBuf.limit(encInfo.offset + encInfo.size)
                        muxer.writeSampleData(muxerTrack, encBuf, encInfo)
                        if (durationUs > 0L) {
                            onProgress((encInfo.presentationTimeUs.toFloat() / durationUs.toFloat()).coerceIn(0f, 0.99f))
                        }
                    }
                    encoder.releaseOutputBuffer(encOutIdx, false)
                    if ((encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        encEos = true
                    }
                }
            }
        } finally {
            if (pendingDecOutIdx >= 0) {
                runCatching { decoder?.releaseOutputBuffer(pendingDecOutIdx, false) }
            }
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
        }
    }

    fun cancel() {
        currentJob?.cancel()
        currentJob = null
        if (_state.value.isRunning) {
            _state.value = ConversionState()
        }
    }

    fun reset() {
        _state.value = ConversionState()
    }
}
