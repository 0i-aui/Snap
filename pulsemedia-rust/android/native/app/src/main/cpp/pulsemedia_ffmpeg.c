#include <android/log.h>
#include <jni.h>
#include <pthread.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>

#define LOG_TAG "PulseMediaFFmpeg"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

#define MAX_CANCEL_SLOTS 16
#define MAX_JOB_ID_LEN 128

typedef struct {
    bool active;
    volatile bool cancelled;
    char job_id[MAX_JOB_ID_LEN];
} CancelSlot;

static pthread_mutex_t g_cancel_mutex = PTHREAD_MUTEX_INITIALIZER;
static CancelSlot g_cancel_slots[MAX_CANCEL_SLOTS];

static int register_job(const char *job_id) {
    pthread_mutex_lock(&g_cancel_mutex);
    int chosen = -1;
    for (int i = 0; i < MAX_CANCEL_SLOTS; ++i) {
        if (!g_cancel_slots[i].active) {
            g_cancel_slots[i].active = true;
            g_cancel_slots[i].cancelled = false;
            strncpy(g_cancel_slots[i].job_id, job_id, MAX_JOB_ID_LEN - 1);
            g_cancel_slots[i].job_id[MAX_JOB_ID_LEN - 1] = '\0';
            chosen = i;
            break;
        }
    }
    pthread_mutex_unlock(&g_cancel_mutex);
    return chosen;
}

static bool is_job_cancelled(int slot) {
    if (slot < 0 || slot >= MAX_CANCEL_SLOTS) return false;
    pthread_mutex_lock(&g_cancel_mutex);
    bool flag = g_cancel_slots[slot].cancelled;
    pthread_mutex_unlock(&g_cancel_mutex);
    return flag;
}

static void finish_job(int slot) {
    if (slot < 0 || slot >= MAX_CANCEL_SLOTS) return;
    pthread_mutex_lock(&g_cancel_mutex);
    g_cancel_slots[slot].active = false;
    g_cancel_slots[slot].cancelled = false;
    g_cancel_slots[slot].job_id[0] = '\0';
    pthread_mutex_unlock(&g_cancel_mutex);
}

static void report_progress(
    JNIEnv *env,
    jclass bridge_cls,
    jmethodID progress_mid,
    jstring j_job_id,
    float progress,
    const char *status
) {
    if (!progress_mid) return;
    if (progress < 0.0f) progress = 0.0f;
    if (progress > 1.0f) progress = 1.0f;
    jstring j_status = (*env)->NewStringUTF(env, status);
    if (!j_status) return;
    (*env)->CallStaticVoidMethod(env, bridge_cls, progress_mid, j_job_id, progress, j_status);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
    }
    (*env)->DeleteLocalRef(env, j_status);
}

#if PULSEMEDIA_HAS_FFMPEG
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/audio_fifo.h>
#include <libavutil/channel_layout.h>
#include <libavutil/error.h>
#include <libavutil/mathematics.h>
#include <libavutil/opt.h>
#include <libswresample/swresample.h>

static void format_av_error(int errnum, const char *prefix, char *out, size_t out_len) {
    char errbuf[AV_ERROR_MAX_STRING_SIZE] = {0};
    av_strerror(errnum, errbuf, sizeof(errbuf));
    snprintf(out, out_len, "%s: %s", prefix, errbuf);
}

static int run_m4a_remux(
    JNIEnv *env,
    jclass bridge_cls,
    jmethodID progress_mid,
    jstring j_job_id,
    int slot,
    AVFormatContext *in_ctx,
    int audio_stream_idx,
    const char *output_path,
    char *err_out,
    size_t err_out_len
) {
    AVFormatContext *out_ctx = NULL;
    AVStream *in_stream = in_ctx->streams[audio_stream_idx];
    int ret = avformat_alloc_output_context2(&out_ctx, NULL, "ipod", output_path);
    if (ret < 0 || !out_ctx) {
        format_av_error(ret, "Cannot allocate M4A output context", err_out, err_out_len);
        return ret < 0 ? ret : -1;
    }

    AVStream *out_stream = avformat_new_stream(out_ctx, NULL);
    if (!out_stream) {
        snprintf(err_out, err_out_len, "Cannot create output audio stream");
        avformat_free_context(out_ctx);
        return -1;
    }

    ret = avcodec_parameters_copy(out_stream->codecpar, in_stream->codecpar);
    if (ret < 0) {
        format_av_error(ret, "Cannot copy audio stream parameters", err_out, err_out_len);
        avformat_free_context(out_ctx);
        return ret;
    }
    out_stream->codecpar->codec_tag = 0;

    if (!(out_ctx->oformat->flags & AVFMT_NOFILE)) {
        ret = avio_open(&out_ctx->pb, output_path, AVIO_FLAG_WRITE);
        if (ret < 0) {
            format_av_error(ret, "Cannot open output M4A file", err_out, err_out_len);
            avformat_free_context(out_ctx);
            return ret;
        }
    }

    ret = avformat_write_header(out_ctx, NULL);
    if (ret < 0) {
        format_av_error(ret, "Cannot write M4A header", err_out, err_out_len);
        if (!(out_ctx->oformat->flags & AVFMT_NOFILE)) avio_closep(&out_ctx->pb);
        avformat_free_context(out_ctx);
        return ret;
    }

    AVPacket *pkt = av_packet_alloc();
    if (!pkt) {
        snprintf(err_out, err_out_len, "Out of memory allocating AVPacket");
        if (!(out_ctx->oformat->flags & AVFMT_NOFILE)) avio_closep(&out_ctx->pb);
        avformat_free_context(out_ctx);
        return -1;
    }

    int64_t duration_us = in_ctx->duration > 0 ? in_ctx->duration : 0;
    int last_pct = -1;

    while ((ret = av_read_frame(in_ctx, pkt)) >= 0) {
        if (is_job_cancelled(slot)) {
            av_packet_unref(pkt);
            av_packet_free(&pkt);
            if (!(out_ctx->oformat->flags & AVFMT_NOFILE)) avio_closep(&out_ctx->pb);
            avformat_free_context(out_ctx);
            remove(output_path);
            snprintf(err_out, err_out_len, "CANCELLED");
            return -2;
        }
        if (pkt->stream_index != audio_stream_idx) {
            av_packet_unref(pkt);
            continue;
        }
        int64_t pts_us = pkt->pts != AV_NOPTS_VALUE
            ? av_rescale_q(pkt->pts, in_stream->time_base, AV_TIME_BASE_Q)
            : 0;
        pkt->pts = av_rescale_q_rnd(pkt->pts, in_stream->time_base, out_stream->time_base,
                                    AV_ROUND_NEAR_INF | AV_ROUND_PASS_MINMAX);
        pkt->dts = av_rescale_q_rnd(pkt->dts, in_stream->time_base, out_stream->time_base,
                                    AV_ROUND_NEAR_INF | AV_ROUND_PASS_MINMAX);
        pkt->duration = av_rescale_q(pkt->duration, in_stream->time_base, out_stream->time_base);
        pkt->pos = -1;
        pkt->stream_index = 0;

        ret = av_interleaved_write_frame(out_ctx, pkt);
        av_packet_unref(pkt);
        if (ret < 0) {
            format_av_error(ret, "Failed writing M4A packet", err_out, err_out_len);
            break;
        }

        if (duration_us > 0 && pts_us > 0) {
            int pct = (int)((pts_us * 100) / duration_us);
            if (pct > last_pct && pct < 100) {
                last_pct = pct;
                char status[48];
                snprintf(status, sizeof(status), "Extracting... %d%%", pct);
                report_progress(env, bridge_cls, progress_mid, j_job_id, (float)pct / 100.0f, status);
            }
        }
    }

    av_packet_free(&pkt);
    if (ret == AVERROR_EOF || ret >= 0) {
        av_write_trailer(out_ctx);
        ret = 0;
    } else {
        remove(output_path);
    }

    if (!(out_ctx->oformat->flags & AVFMT_NOFILE)) avio_closep(&out_ctx->pb);
    avformat_free_context(out_ctx);
    return ret;
}

static int run_audio_transcode(
    JNIEnv *env,
    jclass bridge_cls,
    jmethodID progress_mid,
    jstring j_job_id,
    int slot,
    AVFormatContext *in_ctx,
    int audio_stream_idx,
    const char *output_path,
    const char *fmt_name,
    int bitrate_kbps,
    char *err_out,
    size_t err_out_len
) {
    bool is_mp3 = (strcmp(fmt_name, "mp3") == 0);
#if !PULSEMEDIA_HAS_MP3LAME
    if (is_mp3) {
        snprintf(err_out, err_out_len,
                 "MP3 encoding requires building FFmpeg with ENABLE_MP3LAME=1 (GPL/libmp3lame). Use M4A for LGPL builds.");
        return -1;
    }
#endif

    const AVCodec *encoder = is_mp3
        ? avcodec_find_encoder_by_name("libmp3lame")
        : avcodec_find_encoder(AV_CODEC_ID_AAC);
    if (!encoder) {
        snprintf(err_out, err_out_len, "Requested audio encoder (%s) not available in libavcodec", fmt_name);
        return -1;
    }

    AVStream *in_stream = in_ctx->streams[audio_stream_idx];
    const AVCodec *decoder = avcodec_find_decoder(in_stream->codecpar->codec_id);
    if (!decoder) {
        snprintf(err_out, err_out_len, "Input audio decoder not found");
        return -1;
    }

    AVCodecContext *dec_ctx = avcodec_alloc_context3(decoder);
    AVCodecContext *enc_ctx = avcodec_alloc_context3(encoder);
    AVFormatContext *out_ctx = NULL;
    SwrContext *swr_ctx = NULL;
    AVAudioFifo *fifo = NULL;
    AVFrame *dec_frame = NULL;
    AVFrame *enc_frame = NULL;
    AVPacket *in_pkt = NULL;
    AVPacket *out_pkt = NULL;
    int ret = -1;

    if (!dec_ctx || !enc_ctx) {
        snprintf(err_out, err_out_len, "Out of memory allocating codec contexts");
        goto cleanup;
    }

    ret = avcodec_parameters_to_context(dec_ctx, in_stream->codecpar);
    if (ret < 0) {
        format_av_error(ret, "Cannot copy decoder params", err_out, err_out_len);
        goto cleanup;
    }
    ret = avcodec_open2(dec_ctx, decoder, NULL);
    if (ret < 0) {
        format_av_error(ret, "Cannot open decoder", err_out, err_out_len);
        goto cleanup;
    }

    ret = avformat_alloc_output_context2(&out_ctx, NULL, is_mp3 ? "mp3" : "ipod", output_path);
    if (ret < 0 || !out_ctx) {
        format_av_error(ret, "Cannot allocate output muxer", err_out, err_out_len);
        goto cleanup;
    }

    AVStream *out_stream = avformat_new_stream(out_ctx, NULL);
    if (!out_stream) {
        snprintf(err_out, err_out_len, "Cannot allocate output stream");
        ret = -1;
        goto cleanup;
    }

    enc_ctx->sample_rate = dec_ctx->sample_rate > 0 ? dec_ctx->sample_rate : 44100;
    enc_ctx->sample_fmt = encoder->sample_fmts ? encoder->sample_fmts[0] : AV_SAMPLE_FMT_FLTP;
    enc_ctx->bit_rate = (int64_t)(bitrate_kbps > 0 ? bitrate_kbps : 192) * 1000;
    enc_ctx->time_base = (AVRational){1, enc_ctx->sample_rate};

#if LIBAVUTIL_VERSION_MAJOR >= 57
    if (dec_ctx->ch_layout.nb_channels > 0) {
        av_channel_layout_copy(&enc_ctx->ch_layout, &dec_ctx->ch_layout);
    } else {
        av_channel_layout_default(&enc_ctx->ch_layout, 2);
    }
#else
    enc_ctx->channels = dec_ctx->channels > 0 ? dec_ctx->channels : 2;
    enc_ctx->channel_layout = av_get_default_channel_layout(enc_ctx->channels);
#endif

    if (out_ctx->oformat->flags & AVFMT_GLOBALHEADER) {
        enc_ctx->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
    }

    ret = avcodec_open2(enc_ctx, encoder, NULL);
    if (ret < 0) {
        format_av_error(ret, "Cannot open encoder", err_out, err_out_len);
        goto cleanup;
    }

    ret = avcodec_parameters_from_context(out_stream->codecpar, enc_ctx);
    if (ret < 0) {
        format_av_error(ret, "Cannot copy encoder params", err_out, err_out_len);
        goto cleanup;
    }
    out_stream->time_base = enc_ctx->time_base;

#if LIBAVUTIL_VERSION_MAJOR >= 57
    ret = swr_alloc_set_opts2(
        &swr_ctx,
        &enc_ctx->ch_layout, enc_ctx->sample_fmt, enc_ctx->sample_rate,
        &dec_ctx->ch_layout, dec_ctx->sample_fmt, dec_ctx->sample_rate,
        0, NULL
    );
    int out_channels = enc_ctx->ch_layout.nb_channels;
#else
    swr_ctx = swr_alloc_set_opts(
        NULL,
        enc_ctx->channel_layout, enc_ctx->sample_fmt, enc_ctx->sample_rate,
        dec_ctx->channel_layout, dec_ctx->sample_fmt, dec_ctx->sample_rate,
        0, NULL
    );
    int out_channels = enc_ctx->channels;
    ret = swr_ctx ? 0 : -1;
#endif
    if (ret < 0 || !swr_ctx || swr_init(swr_ctx) < 0) {
        snprintf(err_out, err_out_len, "Cannot initialize audio resampler");
        ret = -1;
        goto cleanup;
    }

    fifo = av_audio_fifo_alloc(enc_ctx->sample_fmt, out_channels, enc_ctx->frame_size > 0 ? enc_ctx->frame_size : 1024);
    if (!fifo) {
        snprintf(err_out, err_out_len, "Cannot allocate audio FIFO");
        ret = -1;
        goto cleanup;
    }

    if (!(out_ctx->oformat->flags & AVFMT_NOFILE)) {
        ret = avio_open(&out_ctx->pb, output_path, AVIO_FLAG_WRITE);
        if (ret < 0) {
            format_av_error(ret, "Cannot open output audio file", err_out, err_out_len);
            goto cleanup;
        }
    }

    ret = avformat_write_header(out_ctx, NULL);
    if (ret < 0) {
        format_av_error(ret, "Cannot write output header", err_out, err_out_len);
        goto cleanup;
    }

    dec_frame = av_frame_alloc();
    enc_frame = av_frame_alloc();
    in_pkt = av_packet_alloc();
    out_pkt = av_packet_alloc();
    if (!dec_frame || !enc_frame || !in_pkt || !out_pkt) {
        snprintf(err_out, err_out_len, "Out of memory allocating FFmpeg buffers");
        ret = -1;
        goto cleanup;
    }

    int64_t next_pts = 0;
    int64_t duration_us = in_ctx->duration > 0 ? in_ctx->duration : 0;
    int frame_size = enc_ctx->frame_size > 0 ? enc_ctx->frame_size : 1152;
    int last_pct = -1;

    while ((ret = av_read_frame(in_ctx, in_pkt)) >= 0) {
        if (is_job_cancelled(slot)) {
            av_packet_unref(in_pkt);
            snprintf(err_out, err_out_len, "CANCELLED");
            ret = -2;
            goto cleanup;
        }
        if (in_pkt->stream_index != audio_stream_idx) {
            av_packet_unref(in_pkt);
            continue;
        }
        int send_ret = avcodec_send_packet(dec_ctx, in_pkt);
        av_packet_unref(in_pkt);
        if (send_ret < 0) continue;

        while (avcodec_receive_frame(dec_ctx, dec_frame) == 0) {
            uint8_t **converted = NULL;
            int max_out_samples = (int)av_rescale_rnd(
                swr_get_delay(swr_ctx, dec_ctx->sample_rate) + dec_frame->nb_samples,
                enc_ctx->sample_rate, dec_ctx->sample_rate, AV_ROUND_UP
            );
            if (av_samples_alloc_array_and_samples(&converted, NULL, out_channels, max_out_samples, enc_ctx->sample_fmt, 0) < 0) {
                snprintf(err_out, err_out_len, "Failed allocating resample buffer");
                ret = -1;
                goto cleanup;
            }
            int conv_samples = swr_convert(
                swr_ctx, converted, max_out_samples,
                (const uint8_t **)dec_frame->data, dec_frame->nb_samples
            );
            if (conv_samples > 0) {
                av_audio_fifo_realloc(fifo, av_audio_fifo_size(fifo) + conv_samples);
                av_audio_fifo_write(fifo, (void **)converted, conv_samples);
            }
            av_freep(&converted[0]);
            av_freep(&converted);

            while (av_audio_fifo_size(fifo) >= frame_size) {
                enc_frame->nb_samples = frame_size;
                enc_frame->format = enc_ctx->sample_fmt;
                enc_frame->sample_rate = enc_ctx->sample_rate;
#if LIBAVUTIL_VERSION_MAJOR >= 57
                av_channel_layout_copy(&enc_frame->ch_layout, &enc_ctx->ch_layout);
#else
                enc_frame->channel_layout = enc_ctx->channel_layout;
#endif
                if (av_frame_get_buffer(enc_frame, 0) < 0) {
                    snprintf(err_out, err_out_len, "Failed allocating encoder frame");
                    ret = -1;
                    goto cleanup;
                }
                av_audio_fifo_read(fifo, (void **)enc_frame->data, frame_size);
                enc_frame->pts = next_pts;
                next_pts += frame_size;

                if (avcodec_send_frame(enc_ctx, enc_frame) == 0) {
                    while (avcodec_receive_packet(enc_ctx, out_pkt) == 0) {
                        av_packet_rescale_ts(out_pkt, enc_ctx->time_base, out_stream->time_base);
                        out_pkt->stream_index = 0;
                        av_interleaved_write_frame(out_ctx, out_pkt);
                        av_packet_unref(out_pkt);
                    }
                }
                av_frame_unref(enc_frame);

                if (duration_us > 0) {
                    int64_t pts_us = (next_pts * 1000000LL) / enc_ctx->sample_rate;
                    int pct = (int)((pts_us * 100) / duration_us);
                    if (pct > last_pct && pct < 100) {
                        last_pct = pct;
                        char status[48];
                        snprintf(status, sizeof(status), "Encoding... %d%%", pct);
                        report_progress(env, bridge_cls, progress_mid, j_job_id, (float)pct / 100.0f, status);
                    }
                }
            }
        }
    }

    // Drain remaining FIFO samples and flush encoder.
    int remaining = av_audio_fifo_size(fifo);
    if (remaining > 0) {
        enc_frame->nb_samples = remaining;
        enc_frame->format = enc_ctx->sample_fmt;
        enc_frame->sample_rate = enc_ctx->sample_rate;
#if LIBAVUTIL_VERSION_MAJOR >= 57
        av_channel_layout_copy(&enc_frame->ch_layout, &enc_ctx->ch_layout);
#else
        enc_frame->channel_layout = enc_ctx->channel_layout;
#endif
        if (av_frame_get_buffer(enc_frame, 0) >= 0) {
            av_audio_fifo_read(fifo, (void **)enc_frame->data, remaining);
            enc_frame->pts = next_pts;
            avcodec_send_frame(enc_ctx, enc_frame);
            av_frame_unref(enc_frame);
        }
    }
    avcodec_send_frame(enc_ctx, NULL);
    while (avcodec_receive_packet(enc_ctx, out_pkt) == 0) {
        av_packet_rescale_ts(out_pkt, enc_ctx->time_base, out_stream->time_base);
        out_pkt->stream_index = 0;
        av_interleaved_write_frame(out_ctx, out_pkt);
        av_packet_unref(out_pkt);
    }

    av_write_trailer(out_ctx);
    ret = 0;

cleanup:
    if (ret != 0 && output_path) remove(output_path);
    if (out_pkt) av_packet_free(&out_pkt);
    if (in_pkt) av_packet_free(&in_pkt);
    if (enc_frame) av_frame_free(&enc_frame);
    if (dec_frame) av_frame_free(&dec_frame);
    if (fifo) av_audio_fifo_free(fifo);
    if (swr_ctx) swr_free(&swr_ctx);
    if (out_ctx) {
        if (!(out_ctx->oformat->flags & AVFMT_NOFILE) && out_ctx->pb) {
            avio_closep(&out_ctx->pb);
        }
        avformat_free_context(out_ctx);
    }
    if (enc_ctx) avcodec_free_context(&enc_ctx);
    if (dec_ctx) avcodec_free_context(&dec_ctx);
    return ret;
}
#endif

JNIEXPORT jstring JNICALL
Java_com_aistudio_pulsemedia_rust_PulseFfmpegBridge_nativeExtractAudio(
    JNIEnv *env,
    jclass bridge_cls,
    jstring j_job_id,
    jstring j_input_path,
    jstring j_output_path,
    jstring j_format,
    jint bitrate_kbps,
    jboolean preserve_original
) {
#if !PULSEMEDIA_HAS_FFMPEG
    return (*env)->NewStringUTF(
        env,
        "Prebuilt FFmpeg shared libraries (libav*.so) are not linked in this build. Run scripts/build-ffmpeg-android.sh first."
    );
#else
    const char *job_id = (*env)->GetStringUTFChars(env, j_job_id, NULL);
    const char *input_path = (*env)->GetStringUTFChars(env, j_input_path, NULL);
    const char *output_path = (*env)->GetStringUTFChars(env, j_output_path, NULL);
    const char *fmt_name = (*env)->GetStringUTFChars(env, j_format, NULL);

    jmethodID progress_mid = (*env)->GetStaticMethodID(
        env, bridge_cls, "onNativeProgress", "(Ljava/lang/String;FLjava/lang/String;)V"
    );
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        progress_mid = NULL;
    }

    int slot = register_job(job_id);
    char err_msg[256] = {0};
    AVFormatContext *in_ctx = NULL;
    int ret = avformat_open_input(&in_ctx, input_path, NULL, NULL);
    if (ret < 0 || !in_ctx) {
        format_av_error(ret, "Cannot open input media", err_msg, sizeof(err_msg));
        goto done;
    }
    ret = avformat_find_stream_info(in_ctx, NULL);
    if (ret < 0) {
        format_av_error(ret, "Cannot inspect media streams", err_msg, sizeof(err_msg));
        goto done;
    }
    int audio_idx = av_find_best_stream(in_ctx, AVMEDIA_TYPE_AUDIO, -1, -1, NULL, 0);
    if (audio_idx < 0) {
        snprintf(err_msg, sizeof(err_msg), "No audio stream found in input media");
        ret = -1;
        goto done;
    }

    if (preserve_original && strcmp(fmt_name, "m4a") == 0) {
        ret = run_m4a_remux(env, bridge_cls, progress_mid, j_job_id, slot,
                            in_ctx, audio_idx, output_path, err_msg, sizeof(err_msg));
    } else {
        ret = run_audio_transcode(env, bridge_cls, progress_mid, j_job_id, slot,
                                  in_ctx, audio_idx, output_path, fmt_name, bitrate_kbps,
                                  err_msg, sizeof(err_msg));
    }

    if (ret == 0) {
        report_progress(env, bridge_cls, progress_mid, j_job_id, 1.0f, "Complete");
    }

done:
    if (in_ctx) avformat_close_input(&in_ctx);
    finish_job(slot);
    (*env)->ReleaseStringUTFChars(env, j_job_id, job_id);
    (*env)->ReleaseStringUTFChars(env, j_input_path, input_path);
    (*env)->ReleaseStringUTFChars(env, j_output_path, output_path);
    (*env)->ReleaseStringUTFChars(env, j_format, fmt_name);

    if (ret == 0) {
        return (*env)->NewStringUTF(env, "");
    }
    return (*env)->NewStringUTF(env, err_msg[0] ? err_msg : "FFmpeg native processing failed");
#endif
}

JNIEXPORT void JNICALL
Java_com_aistudio_pulsemedia_rust_PulseFfmpegBridge_nativeCancelConversion(
    JNIEnv *env,
    jclass bridge_cls,
    jstring j_job_id
) {
    const char *job_id = (*env)->GetStringUTFChars(env, j_job_id, NULL);
    pthread_mutex_lock(&g_cancel_mutex);
    for (int i = 0; i < MAX_CANCEL_SLOTS; ++i) {
        if (g_cancel_slots[i].active && strcmp(g_cancel_slots[i].job_id, job_id) == 0) {
            g_cancel_slots[i].cancelled = true;
            LOGI("Requested cancellation for FFmpeg job %s", job_id);
        }
    }
    pthread_mutex_unlock(&g_cancel_mutex);
    (*env)->ReleaseStringUTFChars(env, j_job_id, job_id);
}
