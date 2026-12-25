/* WiStream FFmpeg fallback engine (JNI).
 *
 * Minimal FFmpeg: libavformat demuxers for containers
 * Media3 cannot open (RM/RMVB, WMV/ASF, AVI variants, FLV,
 * VOB/MPG, OGV...), libavcodec fallback decoders for
 * normal files the phone cannot decode (legacy video,
 * modern profile failures such as Hi10P, ProRes/DNxHD
 * class, TrueHD/MLP/DTS/ALAC class audio), libswscale
 * and libswresample. Hardware decoding always wins in
 * the app routing; Dolby Vision is not handled here.
 * Media3 keeps modern containers, networking, track
 * selection, subtitles and A/V sync. The demuxer reads
 * through a custom AVIO callback into the existing
 * HTTP/FTP/local DataSource (range reads), so it streams
 * and seeks without downloading the whole file.
 * FFmpeg is LGPL; see About screen credit.
 */
#include <jni.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <pthread.h>
#include <errno.h>
#include <stdlib.h>
#include <stdint.h>
#include <string.h>
#include <unistd.h>

#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavformat/avio.h>
#include <libavutil/channel_layout.h>
#include <libavutil/dict.h>
#include <libavutil/frame.h>
#include <libavutil/mathematics.h>
#include <libavutil/mem.h>
#include <libavutil/samplefmt.h>
#include <libswresample/swresample.h>
#include <libswscale/swscale.h>

#define MAX_SLOTS 16

typedef struct {
    AVCodecContext *ctx;
    AVFrame *slots[MAX_SLOTS];
    /* Frames drained while sending a packet (B-frame reorder
     * can produce several). SimpleDecoder is one-in/one-out,
     * so extras queue here and are returned on later calls
     * instead of being dropped with their packet. */
    AVFrame *pending[MAX_SLOTS];
    int pending_count;
    struct SwsContext *sws;
    int sws_src_w, sws_src_h, sws_src_fmt, sws_dst_w, sws_dst_h;
    pthread_mutex_t lock;
    /* Render (window lock + swscale) runs on the playback
     * thread; it must never hold the decode lock, or a
     * vsync wait stalls decoding and audio drifts. */
    pthread_mutex_t render_lock;
    /* Consecutive hard send_packet errors. One damaged
     * packet after a seek is skipped (flush + drop); a
     * stream of them means the decoder cannot take this
     * file at this spot and must surface an error so
     * staged rollback recovery runs, instead of silently
     * producing no frames while buffering forever. */
    int consec_errors;
    int modern_codec;
} Legacy;

static Legacy *from_handle(jlong h) { return (Legacy *) (intptr_t) h; }

JNIEXPORT jlong JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeCreate(
        JNIEnv *env, jclass clazz, jstring codec_name,
        jbyteArray extradata, jint width, jint height) {
    (void) clazz;
    const char *name = (*env)->GetStringUTFChars(env, codec_name, NULL);
    if (!name) return 0;
    const AVCodec *codec = avcodec_find_decoder_by_name(name);
    (*env)->ReleaseStringUTFChars(env, codec_name, name);
    if (!codec) return 0;
    Legacy *l = (Legacy *) calloc(1, sizeof(Legacy));
    if (!l) return 0;
    pthread_mutex_init(&l->lock, NULL);
    pthread_mutex_init(&l->render_lock, NULL);
    l->ctx = avcodec_alloc_context3(codec);
    if (!l->ctx) { free(l); return 0; }
    l->ctx->width = width;
    l->ctx->height = height;
    /* Fast software decode. Frame threading where the
     * codec supports it (MPEG-4/DivX has no slice
     * threading, so slice-only meant single-thread decode:
     * slow loading, sync drift), slice otherwise. Modern
     * codecs at HD sizes get more threads; SD legacy stays
     * at 4 so start/seek latency and battery stay sane.
     * Loop filtering: skipped for legacy codecs (barely
     * used, real CPU cost) but kept for H.264/HEVC/VP8/
     * VP9/AV1 where it is part of the picture; it is
     * dropped again when playback falls behind / speed
     * rises (nativeSetSkipNonRef). Fast flags on, cheap
     * error recognition so a damaged encode keeps playing. */
    long cores = sysconf(_SC_NPROCESSORS_ONLN);
    if (cores < 1) cores = 1;
    int modern = codec->id == AV_CODEC_ID_H264
            || codec->id == AV_CODEC_ID_HEVC
            || codec->id == AV_CODEC_ID_VP8
            || codec->id == AV_CODEC_ID_VP9
            || codec->id == AV_CODEC_ID_AV1;
    int max_threads = (modern && width >= 1280) ? 8 : 4;
    int threads = cores > max_threads ? max_threads
                                      : (int) cores;
    l->ctx->thread_count = threads;
    l->ctx->thread_type =
            (codec->capabilities & AV_CODEC_CAP_FRAME_THREADS)
            ? FF_THREAD_FRAME
            : FF_THREAD_SLICE;
    l->ctx->skip_loop_filter = modern
            ? AVDISCARD_DEFAULT : AVDISCARD_ALL;
    l->modern_codec = modern;
    l->ctx->err_recognition = AV_EF_IGNORE_ERR;
    l->ctx->flags |= AV_CODEC_FLAG_OUTPUT_CORRUPT;
    l->ctx->flags2 |= AV_CODEC_FLAG2_FAST;
    if (extradata) {
        jsize len = (*env)->GetArrayLength(env, extradata);
        if (len > 0) {
            l->ctx->extradata = (uint8_t *) av_mallocz(
                    (size_t) len + AV_INPUT_BUFFER_PADDING_SIZE);
            if (l->ctx->extradata) {
                (*env)->GetByteArrayRegion(env, extradata, 0, len,
                        (jbyte *) l->ctx->extradata);
                l->ctx->extradata_size = len;
            }
        }
    }
    if (avcodec_open2(l->ctx, codec, NULL) < 0) {
        avcodec_free_context(&l->ctx);
        free(l);
        return 0;
    }
    return (jlong) (intptr_t) l;
}

static int alloc_slot(Legacy *l, AVFrame *frame) {
    for (int i = 0; i < MAX_SLOTS; i++) {
        if (!l->slots[i]) { l->slots[i] = frame; return i; }
    }
    return -1;
}
static void push_pending(Legacy *l, AVFrame *frame) {
    if (l->pending_count < MAX_SLOTS) {
        l->pending[l->pending_count++] = frame;
    } else {
        av_frame_free(&frame);
    }
}
static AVFrame *pop_pending(Legacy *l) {
    if (l->pending_count == 0) return NULL;
    AVFrame *f = l->pending[0];
    memmove(&l->pending[0], &l->pending[1],
            sizeof(AVFrame *) * (size_t) (--l->pending_count));
    return f;
}
static void drain_frames(Legacy *l) {
    for (;;) {
        AVFrame *frame = av_frame_alloc();
        if (!frame) return;
        if (avcodec_receive_frame(l->ctx, frame) != 0) {
            av_frame_free(&frame);
            return;
        }
        push_pending(l, frame);
    }
}

/* Returns slot index of a decoded frame, -1 when the packet
 * produced no frame yet (B-frame delay), -2 on hard error.
 * pts of the frame is read back with nativeFramePts. */
JNIEXPORT jint JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeDecode(
        JNIEnv *env, jclass clazz, jlong handle, jobject data,
        jint offset, jint length,
        jlong pts_us, jboolean eos, jboolean reset) {
    (void) clazz;
    Legacy *l = from_handle(handle);
    if (!l || !l->ctx) return -2;
    pthread_mutex_lock(&l->lock);
    if (reset) {
        l->consec_errors = 0;
        avcodec_flush_buffers(l->ctx);
        for (int i = 0; i < MAX_SLOTS; i++) {
            av_frame_free(&l->slots[i]);
        }
        AVFrame *p;
        while ((p = pop_pending(l)) != NULL) av_frame_free(&p);
    }
    int ret = 0;
    if (eos) {
        ret = avcodec_send_packet(l->ctx, NULL);
        drain_frames(l);
    } else if (data && length > 0) {
        uint8_t *src = (uint8_t *)
                (*env)->GetDirectBufferAddress(env, data);
        if (!src) { pthread_mutex_unlock(&l->lock); return -2; }
        AVPacket *pkt = av_packet_alloc();
        if (!pkt || av_new_packet(pkt, length) < 0) {
            av_packet_free(&pkt);
            pthread_mutex_unlock(&l->lock);
            return -2;
        }
        memcpy(pkt->data, src + offset, (size_t) length);
        pkt->pts = pts_us;
        pkt->dts = AV_NOPTS_VALUE;
        ret = avcodec_send_packet(l->ctx, pkt);
        while (ret == AVERROR(EAGAIN)) {
            /* Drain every queued frame, then resend. The old
             * code drained one and ignored a second EAGAIN,
             * silently dropping the packet (corruption and
             * audio running ahead of video). */
            int before = l->pending_count;
            drain_frames(l);
            if (l->pending_count == before) break;
            ret = avcodec_send_packet(l->ctx, pkt);
        }
        av_packet_free(&pkt);
        if (ret == 0) {
            drain_frames(l);
        } else if (ret != AVERROR(EAGAIN)) {
            /* Damaged packet (common right after a resume
             * seek into an old encode): flush and skip it
             * so the next keyframe can recover, instead of
             * ignoring the error and wedging with no
             * frames while data keeps arriving. Only a
             * long run of them is a hard failure. */
            if (++l->consec_errors >= 30) {
                pthread_mutex_unlock(&l->lock);
                return -2;
            }
            avcodec_flush_buffers(l->ctx);
            AVFrame *stale;
            while ((stale = pop_pending(l)) != NULL) {
                av_frame_free(&stale);
            }
        }
    }
    (void) ret;
    AVFrame *frame = pop_pending(l);
    if (frame) l->consec_errors = 0;
    if (!frame) {
        pthread_mutex_unlock(&l->lock);
        return -1;
    }
    int slot = alloc_slot(l, frame);
    if (slot < 0) {
        push_pending(l, frame);
        pthread_mutex_unlock(&l->lock);
        return -1;
    }
    pthread_mutex_unlock(&l->lock);
    return slot;
}

JNIEXPORT jlong JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeFramePts(
        JNIEnv *env, jclass clazz, jlong handle, jint slot) {
    (void) env; (void) clazz;
    Legacy *l = from_handle(handle);
    if (!l || slot < 0 || slot >= MAX_SLOTS) return INT64_MIN;
    pthread_mutex_lock(&l->lock);
    AVFrame *f = l->slots[slot];
    jlong pts = INT64_MIN;
    if (f) {
        pts = (jlong) f->best_effort_timestamp;
        if (pts == AV_NOPTS_VALUE) pts = (jlong) f->pts;
    }
    pthread_mutex_unlock(&l->lock);
    return pts;
}

JNIEXPORT jint JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeFrameWidth(
        JNIEnv *env, jclass clazz, jlong handle, jint slot) {
    (void) env; (void) clazz;
    Legacy *l = from_handle(handle);
    if (!l || slot < 0 || slot >= MAX_SLOTS) return 0;
    pthread_mutex_lock(&l->lock);
    AVFrame *f = l->slots[slot];
    jint w = f ? f->width : 0;
    pthread_mutex_unlock(&l->lock);
    return w;
}

JNIEXPORT jint JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeFrameHeight(
        JNIEnv *env, jclass clazz, jlong handle, jint slot) {
    (void) env; (void) clazz;
    Legacy *l = from_handle(handle);
    if (!l || slot < 0 || slot >= MAX_SLOTS) return 0;
    pthread_mutex_lock(&l->lock);
    AVFrame *f = l->slots[slot];
    jint h = f ? f->height : 0;
    pthread_mutex_unlock(&l->lock);
    return h;
}

JNIEXPORT void JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeReleaseSlot(
        JNIEnv *env, jclass clazz, jlong handle, jint slot) {
    (void) env; (void) clazz;
    Legacy *l = from_handle(handle);
    if (!l || slot < 0 || slot >= MAX_SLOTS) return;
    pthread_mutex_lock(&l->lock);
    av_frame_free(&l->slots[slot]);
    pthread_mutex_unlock(&l->lock);
}

/* Scale/convert the frame into the Surface window buffer
 * (RGBA_8888) and post it. Returns 1 on success. */
JNIEXPORT jint JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeRender(
        JNIEnv *env, jclass clazz, jlong handle, jint slot,
        jobject surface) {
    (void) clazz;
    Legacy *l = from_handle(handle);
    if (!l || slot < 0 || slot >= MAX_SLOTS || !surface) return 0;
    ANativeWindow *window = ANativeWindow_fromSurface(env, surface);
    if (!window) return 0;
    /* Clone the frame reference (cheap) and drop the
     * decode lock before touching the window: the window
     * lock can wait for vsync and swscale takes real
     * time, and holding the decode lock through either
     * stalls the decoder thread, which showed up as
     * long loading and audio drifting out of sync. */
    pthread_mutex_lock(&l->lock);
    AVFrame *slot_frame = l->slots[slot];
    AVFrame *f = slot_frame ? av_frame_clone(slot_frame) : NULL;
    pthread_mutex_unlock(&l->lock);
    if (!f || f->width <= 0 || f->height <= 0) {
        av_frame_free(&f);
        ANativeWindow_release(window);
        return 0;
    }
    pthread_mutex_lock(&l->render_lock);
    if (ANativeWindow_getWidth(window) != f->width ||
            ANativeWindow_getHeight(window) != f->height ||
            ANativeWindow_getFormat(window) != WINDOW_FORMAT_RGBA_8888) {
        ANativeWindow_setBuffersGeometry(window, f->width, f->height,
                WINDOW_FORMAT_RGBA_8888);
    }
    ANativeWindow_Buffer buffer;
    if (ANativeWindow_lock(window, &buffer, NULL) != 0) {
        pthread_mutex_unlock(&l->render_lock);
        av_frame_free(&f);
        ANativeWindow_release(window);
        return 0;
    }
    if (!l->sws || l->sws_src_w != f->width ||
            l->sws_src_h != f->height ||
            l->sws_src_fmt != f->format ||
            l->sws_dst_w != buffer.width ||
            l->sws_dst_h != buffer.height) {
        sws_freeContext(l->sws);
        l->sws = sws_getContext(
                f->width, f->height, (enum AVPixelFormat) f->format,
                buffer.width, buffer.height, AV_PIX_FMT_RGBA,
                SWS_FAST_BILINEAR, NULL, NULL, NULL);
        l->sws_src_w = f->width;
        l->sws_src_h = f->height;
        l->sws_src_fmt = f->format;
        l->sws_dst_w = buffer.width;
        l->sws_dst_h = buffer.height;
    }
    int ok = 0;
    if (l->sws) {
        uint8_t *dst[4] = { (uint8_t *) buffer.bits, NULL, NULL, NULL };
        int dst_stride[4] = { buffer.stride * 4, 0, 0, 0 };
        ok = sws_scale(l->sws,
                (const uint8_t *const *) f->data, f->linesize,
                0, f->height, dst, dst_stride) > 0;
    }
    ANativeWindow_unlockAndPost(window);
    pthread_mutex_unlock(&l->render_lock);
    av_frame_free(&f);
    ANativeWindow_release(window);
    return ok ? 1 : 0;
}

JNIEXPORT void JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeSetSkipNonRef(
        JNIEnv *env, jclass clazz, jlong handle, jboolean skip) {
    (void) env; (void) clazz;
    Legacy *l = from_handle(handle);
    if (!l || !l->ctx) return;
    pthread_mutex_lock(&l->lock);
    /* Above ~1.25x speed a software decoder cannot decode
     * every B-frame in time; skipping non-reference frames
     * keeps video on the audio clock instead of falling
     * further and further behind. */
    l->ctx->skip_frame = skip ? AVDISCARD_NONREF
                              : AVDISCARD_DEFAULT;
    /* Behind / fast speed: loop filtering goes too, so
     * software decode catches the audio clock instead of
     * falling further behind (late frames are dropped by
     * the Media3 renderer). */
    if (l->modern_codec) {
        l->ctx->skip_loop_filter = skip
                ? AVDISCARD_ALL : AVDISCARD_DEFAULT;
    }
    pthread_mutex_unlock(&l->lock);
}

JNIEXPORT void JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeRelease(
        JNIEnv *env, jclass clazz, jlong handle) {
    (void) env; (void) clazz;
    Legacy *l = from_handle(handle);
    if (!l) return;
    pthread_mutex_lock(&l->render_lock);
    pthread_mutex_lock(&l->lock);
    for (int i = 0; i < MAX_SLOTS; i++) av_frame_free(&l->slots[i]);
    AVFrame *p;
    while ((p = pop_pending(l)) != NULL) av_frame_free(&p);
    sws_freeContext(l->sws);
    avcodec_free_context(&l->ctx);
    pthread_mutex_unlock(&l->lock);
    pthread_mutex_unlock(&l->render_lock);
    pthread_mutex_destroy(&l->render_lock);
    pthread_mutex_destroy(&l->lock);
    free(l);
}

/* ------------------------------------------------------------------ */
/* FFmpeg demuxer (libavformat) over a Java random-access source.     */
/* ------------------------------------------------------------------ */

static JavaVM *g_vm = NULL;

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void) reserved;
    g_vm = vm;
    return JNI_VERSION_1_6;
}

static JNIEnv *attach_env(int *did_attach) {
    JNIEnv *env = NULL;
    *did_attach = 0;
    if (!g_vm) return NULL;
    if ((*g_vm)->GetEnv(g_vm, (void **) &env,
            JNI_VERSION_1_6) == JNI_OK) {
        return env;
    }
    if ((*g_vm)->AttachCurrentThread(g_vm, &env, NULL)
            == JNI_OK) {
        *did_attach = 1;
        return env;
    }
    return NULL;
}

typedef struct {
    AVFormatContext *fmt;
    AVIOContext *avio;
    jobject io;              /* global ref to DemuxIo */
    jbyteArray read_buffer;  /* global ref, reused */
    jmethodID read_at;
    jmethodID size_method;
    int64_t pos;
    AVPacket *pkt;
    int pkt_stream;
    pthread_mutex_t lock;
} Demux;

static Demux *demux_from_handle(jlong h) {
    return (Demux *) (intptr_t) h;
}

static int demux_read_packet(void *opaque, uint8_t *buf,
                             int buf_size) {
    Demux *d = (Demux *) opaque;
    int did_attach = 0;
    JNIEnv *env = attach_env(&did_attach);
    if (!env) return AVERROR(EIO);
    int want = buf_size;
    jsize capacity = (*env)->GetArrayLength(env, d->read_buffer);
    if (want > capacity) want = capacity;
    jint read = (*env)->CallIntMethod(env, d->io, d->read_at,
            (jlong) d->pos, d->read_buffer, 0, want);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        read = -1;
    }
    if (read > 0) {
        (*env)->GetByteArrayRegion(env, d->read_buffer, 0,
                read, (jbyte *) buf);
        d->pos += read;
    }
    if (did_attach) {
        (*g_vm)->DetachCurrentThread(g_vm);
    }
    if (read < 0) return AVERROR_EOF;
    if (read == 0) return AVERROR(EIO);
    return read;
}

static int64_t demux_seek(void *opaque, int64_t offset,
                          int whence) {
    Demux *d = (Demux *) opaque;
    int did_attach = 0;
    JNIEnv *env = attach_env(&did_attach);
    if (!env) return -1;
    int64_t size = (*env)->CallLongMethod(env, d->io,
            d->size_method);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        size = -1;
    }
    if (did_attach) {
        (*g_vm)->DetachCurrentThread(g_vm);
    }
    if (whence & AVSEEK_SIZE) return size;
    whence &= ~AVSEEK_FORCE;
    int64_t new_pos;
    switch (whence) {
        case SEEK_SET: new_pos = offset; break;
        case SEEK_CUR: new_pos = d->pos + offset; break;
        case SEEK_END:
            if (size < 0) return -1;
            new_pos = size + offset;
            break;
        default: return -1;
    }
    if (new_pos < 0) return -1;
    d->pos = new_pos;
    return new_pos;
}

static void demux_free(JNIEnv *env, Demux *d) {
    if (!d) return;
    if (d->pkt) av_packet_free(&d->pkt);
    if (d->fmt) avformat_close_input(&d->fmt);
    if (d->avio) avio_context_free(&d->avio);
    if (env) {
        if (d->io) (*env)->DeleteGlobalRef(env, d->io);
        if (d->read_buffer) {
            (*env)->DeleteGlobalRef(env, d->read_buffer);
        }
    }
    pthread_mutex_destroy(&d->lock);
    free(d);
}

JNIEXPORT jlong JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeDemuxOpen(
        JNIEnv *env, jclass clazz, jobject io) {
    (void) clazz;
    if (!io) return 0;
    Demux *d = (Demux *) calloc(1, sizeof(Demux));
    if (!d) return 0;
    pthread_mutex_init(&d->lock, NULL);
    d->pkt_stream = -1;
    jclass io_class = (*env)->GetObjectClass(env, io);
    d->read_at = (*env)->GetMethodID(env, io_class, "readAt",
            "(J[BII)I");
    d->size_method = (*env)->GetMethodID(env, io_class, "size",
            "()J");
    (*env)->DeleteLocalRef(env, io_class);
    if (!d->read_at || !d->size_method) {
        (*env)->ExceptionClear(env);
        demux_free(env, d);
        return 0;
    }
    d->io = (*env)->NewGlobalRef(env, io);
    jbyteArray buffer = (*env)->NewByteArray(env, 64 * 1024);
    if (!d->io || !buffer) {
        (*env)->ExceptionClear(env);
        demux_free(env, d);
        return 0;
    }
    d->read_buffer = (*env)->NewGlobalRef(env, buffer);
    (*env)->DeleteLocalRef(env, buffer);
    if (!d->read_buffer) {
        demux_free(env, d);
        return 0;
    }
    const int avio_size = 64 * 1024;
    uint8_t *avio_buffer = (uint8_t *) av_malloc(avio_size);
    if (!avio_buffer) {
        demux_free(env, d);
        return 0;
    }
    d->avio = avio_alloc_context(avio_buffer, avio_size, 0, d,
            demux_read_packet, NULL, demux_seek);
    if (!d->avio) {
        av_free(avio_buffer);
        demux_free(env, d);
        return 0;
    }
    d->avio->seekable = AVIO_SEEKABLE_NORMAL;
    d->fmt = avformat_alloc_context();
    if (!d->fmt) {
        demux_free(env, d);
        return 0;
    }
    d->fmt->pb = d->avio;
    d->fmt->flags |= AVFMT_FLAG_CUSTOM_IO | AVFMT_FLAG_GENPTS;
    /* Bounded probing: enough to identify legacy containers
     * and stream parameters without reading megabytes on a
     * slow server before the first frame. */
    d->fmt->probesize = 8 * 1024 * 1024;
    d->fmt->max_analyze_duration = 10 * AV_TIME_BASE;
    if (avformat_open_input(&d->fmt, NULL, NULL, NULL) < 0) {
        demux_free(env, d);
        return 0;
    }
    if (avformat_find_stream_info(d->fmt, NULL) < 0) {
        demux_free(env, d);
        return 0;
    }
    d->pkt = av_packet_alloc();
    if (!d->pkt) {
        demux_free(env, d);
        return 0;
    }
    return (jlong) (intptr_t) d;
}

JNIEXPORT void JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeDemuxClose(
        JNIEnv *env, jclass clazz, jlong handle) {
    (void) clazz;
    Demux *d = demux_from_handle(handle);
    if (!d) return;
    pthread_mutex_lock(&d->lock);
    pthread_mutex_unlock(&d->lock);
    demux_free(env, d);
}

static AVStream *demux_stream(Demux *d, jint index) {
    if (!d || !d->fmt || index < 0
            || (unsigned) index >= d->fmt->nb_streams) {
        return NULL;
    }
    return d->fmt->streams[index];
}

static int64_t demux_start_time_us(Demux *d) {
    if (!d || !d->fmt
            || d->fmt->start_time == AV_NOPTS_VALUE) {
        return 0;
    }
    return d->fmt->start_time;
}

JNIEXPORT jlong JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeDemuxDurationUs(
        JNIEnv *env, jclass clazz, jlong handle) {
    (void) env; (void) clazz;
    Demux *d = demux_from_handle(handle);
    if (!d || !d->fmt) return -1;
    pthread_mutex_lock(&d->lock);
    int64_t duration = d->fmt->duration;
    if (duration == AV_NOPTS_VALUE || duration <= 0) {
        duration = -1;
        for (unsigned i = 0; i < d->fmt->nb_streams; i++) {
            AVStream *stream = d->fmt->streams[i];
            if (stream->duration != AV_NOPTS_VALUE
                    && stream->duration > 0) {
                int64_t us = av_rescale_q(stream->duration,
                        stream->time_base, AV_TIME_BASE_Q);
                if (us > duration) duration = us;
            }
        }
    }
    pthread_mutex_unlock(&d->lock);
    return (jlong) duration;
}

JNIEXPORT jint JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeDemuxStreamCount(
        JNIEnv *env, jclass clazz, jlong handle) {
    (void) env; (void) clazz;
    Demux *d = demux_from_handle(handle);
    if (!d || !d->fmt) return 0;
    return (jint) d->fmt->nb_streams;
}

JNIEXPORT jint JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeDemuxStreamType(
        JNIEnv *env, jclass clazz, jlong handle, jint stream) {
    (void) env; (void) clazz;
    Demux *d = demux_from_handle(handle);
    AVStream *s = demux_stream(d, stream);
    if (!s) return 0;
    switch (s->codecpar->codec_type) {
        case AVMEDIA_TYPE_VIDEO: return 1;
        case AVMEDIA_TYPE_AUDIO: return 2;
        case AVMEDIA_TYPE_SUBTITLE: return 3;
        default: return 0;
    }
}

JNIEXPORT jstring JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeDemuxCodecName(
        JNIEnv *env, jclass clazz, jlong handle, jint stream) {
    (void) clazz;
    Demux *d = demux_from_handle(handle);
    AVStream *s = demux_stream(d, stream);
    if (!s) return NULL;
    const char *name = avcodec_get_name(s->codecpar->codec_id);
    return name ? (*env)->NewStringUTF(env, name) : NULL;
}

JNIEXPORT jint JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeDemuxWidth(
        JNIEnv *env, jclass clazz, jlong handle, jint stream) {
    (void) env; (void) clazz;
    AVStream *s = demux_stream(demux_from_handle(handle), stream);
    return s ? s->codecpar->width : 0;
}

JNIEXPORT jint JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeDemuxHeight(
        JNIEnv *env, jclass clazz, jlong handle, jint stream) {
    (void) env; (void) clazz;
    AVStream *s = demux_stream(demux_from_handle(handle), stream);
    return s ? s->codecpar->height : 0;
}

JNIEXPORT jint JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeDemuxChannels(
        JNIEnv *env, jclass clazz, jlong handle, jint stream) {
    (void) env; (void) clazz;
    AVStream *s = demux_stream(demux_from_handle(handle), stream);
    return s ? s->codecpar->ch_layout.nb_channels : 0;
}

JNIEXPORT jint JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeDemuxSampleRate(
        JNIEnv *env, jclass clazz, jlong handle, jint stream) {
    (void) env; (void) clazz;
    AVStream *s = demux_stream(demux_from_handle(handle), stream);
    return s ? s->codecpar->sample_rate : 0;
}

JNIEXPORT jint JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeDemuxBitrate(
        JNIEnv *env, jclass clazz, jlong handle, jint stream) {
    (void) env; (void) clazz;
    AVStream *s = demux_stream(demux_from_handle(handle), stream);
    if (!s || s->codecpar->bit_rate <= 0) return 0;
    return s->codecpar->bit_rate > INT32_MAX
            ? INT32_MAX : (jint) s->codecpar->bit_rate;
}

JNIEXPORT jfloat JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeDemuxFrameRate(
        JNIEnv *env, jclass clazz, jlong handle, jint stream) {
    (void) env; (void) clazz;
    AVStream *s = demux_stream(demux_from_handle(handle), stream);
    if (!s) return 0;
    double fps = av_q2d(s->avg_frame_rate);
    if (fps <= 0) fps = av_q2d(s->r_frame_rate);
    return (jfloat) fps;
}

JNIEXPORT jint JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeDemuxProfile(
        JNIEnv *env, jclass clazz, jlong handle, jint stream) {
    (void) env; (void) clazz;
    AVStream *s = demux_stream(demux_from_handle(handle), stream);
    return s ? (jint) s->codecpar->profile : -99;
}

JNIEXPORT jbyteArray JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeDemuxExtradata(
        JNIEnv *env, jclass clazz, jlong handle, jint stream) {
    (void) clazz;
    AVStream *s = demux_stream(demux_from_handle(handle), stream);
    if (!s || !s->codecpar->extradata
            || s->codecpar->extradata_size <= 0) {
        return NULL;
    }
    jbyteArray out = (*env)->NewByteArray(env,
            s->codecpar->extradata_size);
    if (out) {
        (*env)->SetByteArrayRegion(env, out, 0,
                s->codecpar->extradata_size,
                (jbyte *) s->codecpar->extradata);
    }
    return out;
}

static jstring demux_metadata(JNIEnv *env, Demux *d, jint stream,
                              const char *key) {
    AVStream *s = demux_stream(d, stream);
    if (!s) return NULL;
    AVDictionaryEntry *entry = av_dict_get(s->metadata, key,
            NULL, 0);
    if (!entry || !entry->value || !entry->value[0]) return NULL;
    return (*env)->NewStringUTF(env, entry->value);
}

JNIEXPORT jstring JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeDemuxLanguage(
        JNIEnv *env, jclass clazz, jlong handle, jint stream) {
    (void) clazz;
    return demux_metadata(env, demux_from_handle(handle),
            stream, "language");
}

JNIEXPORT jstring JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeDemuxTitle(
        JNIEnv *env, jclass clazz, jlong handle, jint stream) {
    (void) clazz;
    return demux_metadata(env, demux_from_handle(handle),
            stream, "title");
}

JNIEXPORT jboolean JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeDemuxAttachedPic(
        JNIEnv *env, jclass clazz, jlong handle, jint stream) {
    (void) env; (void) clazz;
    AVStream *s = demux_stream(demux_from_handle(handle), stream);
    return s && (s->disposition & AV_DISPOSITION_ATTACHED_PIC)
            ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeDemuxSeek(
        JNIEnv *env, jclass clazz, jlong handle, jlong time_us) {
    (void) env; (void) clazz;
    Demux *d = demux_from_handle(handle);
    if (!d || !d->fmt) return JNI_FALSE;
    pthread_mutex_lock(&d->lock);
    int64_t target = time_us + demux_start_time_us(d);
    int ret = avformat_seek_file(d->fmt, -1, INT64_MIN, target,
            INT64_MAX, AVSEEK_FLAG_BACKWARD);
    if (ret < 0) {
        ret = av_seek_frame(d->fmt, -1, target,
                AVSEEK_FLAG_BACKWARD);
    }
    if (ret >= 0) {
        av_packet_unref(d->pkt);
        d->pkt_stream = -1;
    }
    pthread_mutex_unlock(&d->lock);
    return ret >= 0 ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeDemuxRead(
        JNIEnv *env, jclass clazz, jlong handle) {
    (void) env; (void) clazz;
    Demux *d = demux_from_handle(handle);
    if (!d || !d->fmt || !d->pkt) return -2;
    pthread_mutex_lock(&d->lock);
    av_packet_unref(d->pkt);
    int ret = av_read_frame(d->fmt, d->pkt);
    if (ret == AVERROR_EOF) {
        d->pkt_stream = -1;
        pthread_mutex_unlock(&d->lock);
        return -1;
    }
    if (ret < 0) {
        d->pkt_stream = -1;
        pthread_mutex_unlock(&d->lock);
        return -2;
    }
    d->pkt_stream = d->pkt->stream_index;
    jint stream = d->pkt_stream;
    pthread_mutex_unlock(&d->lock);
    return stream;
}

JNIEXPORT jlong JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeDemuxPacketPtsUs(
        JNIEnv *env, jclass clazz, jlong handle) {
    (void) env; (void) clazz;
    Demux *d = demux_from_handle(handle);
    if (!d || d->pkt_stream < 0) return -1;
    pthread_mutex_lock(&d->lock);
    AVStream *s = demux_stream(d, d->pkt_stream);
    int64_t pts = d->pkt->pts;
    if (pts == AV_NOPTS_VALUE) pts = d->pkt->dts;
    int64_t result = -1;
    if (s && pts != AV_NOPTS_VALUE) {
        result = av_rescale_q(pts, s->time_base,
                AV_TIME_BASE_Q) - demux_start_time_us(d);
        if (result < 0) result = 0;
    }
    pthread_mutex_unlock(&d->lock);
    return (jlong) result;
}

JNIEXPORT jlong JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeDemuxPacketDurationUs(
        JNIEnv *env, jclass clazz, jlong handle) {
    (void) env; (void) clazz;
    Demux *d = demux_from_handle(handle);
    if (!d || d->pkt_stream < 0) return 0;
    pthread_mutex_lock(&d->lock);
    AVStream *s = demux_stream(d, d->pkt_stream);
    int64_t result = 0;
    if (s && d->pkt->duration > 0) {
        result = av_rescale_q(d->pkt->duration, s->time_base,
                AV_TIME_BASE_Q);
    }
    pthread_mutex_unlock(&d->lock);
    return (jlong) result;
}

JNIEXPORT jboolean JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeDemuxPacketKeyFrame(
        JNIEnv *env, jclass clazz, jlong handle) {
    (void) env; (void) clazz;
    Demux *d = demux_from_handle(handle);
    if (!d || d->pkt_stream < 0) return JNI_FALSE;
    pthread_mutex_lock(&d->lock);
    jboolean key = (d->pkt->flags & AV_PKT_FLAG_KEY)
            ? JNI_TRUE : JNI_FALSE;
    pthread_mutex_unlock(&d->lock);
    return key;
}

JNIEXPORT jbyteArray JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeDemuxPacketData(
        JNIEnv *env, jclass clazz, jlong handle) {
    (void) clazz;
    Demux *d = demux_from_handle(handle);
    if (!d || d->pkt_stream < 0 || d->pkt->size <= 0) {
        return NULL;
    }
    pthread_mutex_lock(&d->lock);
    jbyteArray out = (*env)->NewByteArray(env, d->pkt->size);
    if (out) {
        (*env)->SetByteArrayRegion(env, out, 0, d->pkt->size,
                (jbyte *) d->pkt->data);
    }
    pthread_mutex_unlock(&d->lock);
    return out;
}

/* ------------------------------------------------------------------ */
/* FFmpeg audio decoder (legacy codecs) -> PCM s16 interleaved.      */
/* ------------------------------------------------------------------ */

typedef struct {
    AVCodecContext *ctx;
    struct SwrContext *swr;
    int in_channels;
    int in_sample_rate;
    int in_format;
    int out_channels;
    int out_sample_rate;
    int64_t out_pts_us;
    uint8_t *pcm;
    size_t pcm_len;
    size_t pcm_cap;
    int consec_errors;
    pthread_mutex_t lock;
} LegacyAudio;

static LegacyAudio *audio_from_handle(jlong h) {
    return (LegacyAudio *) (intptr_t) h;
}

JNIEXPORT jlong JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeAudioCreate(
        JNIEnv *env, jclass clazz, jstring codec_name,
        jbyteArray extradata, jint channels, jint sample_rate) {
    (void) clazz;
    const char *name = (*env)->GetStringUTFChars(env,
            codec_name, NULL);
    if (!name) return 0;
    const AVCodec *codec = avcodec_find_decoder_by_name(name);
    (*env)->ReleaseStringUTFChars(env, codec_name, name);
    if (!codec) return 0;
    LegacyAudio *a = (LegacyAudio *) calloc(1,
            sizeof(LegacyAudio));
    if (!a) return 0;
    pthread_mutex_init(&a->lock, NULL);
    a->out_pts_us = INT64_MIN;
    a->ctx = avcodec_alloc_context3(codec);
    if (!a->ctx) {
        free(a);
        return 0;
    }
    a->ctx->sample_rate = sample_rate > 0 ? sample_rate : 44100;
    av_channel_layout_default(&a->ctx->ch_layout,
            channels > 0 ? channels : 2);
    a->ctx->pkt_timebase = AV_TIME_BASE_Q;
    a->ctx->err_recognition = AV_EF_IGNORE_ERR;
    a->ctx->flags |= AV_CODEC_FLAG_OUTPUT_CORRUPT;
    if (extradata) {
        jsize len = (*env)->GetArrayLength(env, extradata);
        if (len > 0) {
            a->ctx->extradata = (uint8_t *) av_mallocz(
                    (size_t) len + AV_INPUT_BUFFER_PADDING_SIZE);
            if (a->ctx->extradata) {
                (*env)->GetByteArrayRegion(env, extradata, 0,
                        len, (jbyte *) a->ctx->extradata);
                a->ctx->extradata_size = len;
            }
        }
    }
    if (avcodec_open2(a->ctx, codec, NULL) < 0) {
        avcodec_free_context(&a->ctx);
        free(a);
        return 0;
    }
    a->out_channels = channels > 0 ? channels : 2;
    a->out_sample_rate = a->ctx->sample_rate;
    return (jlong) (intptr_t) a;
}

static int audio_append_pcm(LegacyAudio *a, const uint8_t *data,
                            size_t len) {
    if (a->pcm_len + len > a->pcm_cap) {
        size_t cap = a->pcm_cap ? a->pcm_cap : 64 * 1024;
        while (cap < a->pcm_len + len) cap *= 2;
        uint8_t *grown = (uint8_t *) realloc(a->pcm, cap);
        if (!grown) return -1;
        a->pcm = grown;
        a->pcm_cap = cap;
    }
    memcpy(a->pcm + a->pcm_len, data, len);
    a->pcm_len += len;
    return 0;
}

static int audio_convert_frame(LegacyAudio *a, AVFrame *frame) {
    int channels = frame->ch_layout.nb_channels;
    if (channels <= 0) channels = a->ctx->ch_layout.nb_channels;
    if (channels <= 0) channels = 2;
    int sample_rate = frame->sample_rate > 0
            ? frame->sample_rate : a->ctx->sample_rate;
    int out_channels = channels > 8 ? 2 : channels;
    if (!a->swr || a->in_channels != channels
            || a->in_sample_rate != sample_rate
            || a->in_format != frame->format
            || a->out_channels != out_channels
            || a->out_sample_rate != sample_rate) {
        swr_free(&a->swr);
        AVChannelLayout in_layout = frame->ch_layout;
        int own_in_layout = 0;
        if (in_layout.nb_channels <= 0) {
            av_channel_layout_default(&in_layout, channels);
            own_in_layout = 1;
        }
        AVChannelLayout out_layout;
        av_channel_layout_default(&out_layout, out_channels);
        int ret = swr_alloc_set_opts2(&a->swr, &out_layout,
                AV_SAMPLE_FMT_S16, sample_rate, &in_layout,
                (enum AVSampleFormat) frame->format,
                sample_rate, 0, NULL);
        av_channel_layout_uninit(&out_layout);
        if (own_in_layout) {
            av_channel_layout_uninit(&in_layout);
        }
        if (ret < 0 || swr_init(a->swr) < 0) {
            swr_free(&a->swr);
            return -1;
        }
        a->in_channels = channels;
        a->in_sample_rate = sample_rate;
        a->in_format = frame->format;
        a->out_channels = out_channels;
        a->out_sample_rate = sample_rate;
    }
    int64_t delay = swr_get_delay(a->swr, sample_rate);
    int out_samples = (int) av_rescale_rnd(delay
            + frame->nb_samples, sample_rate, sample_rate,
            AV_ROUND_UP) + 64;
    int out_bytes = av_samples_get_buffer_size(NULL,
            out_channels, out_samples, AV_SAMPLE_FMT_S16, 1);
    if (out_bytes <= 0) return -1;
    uint8_t *out = (uint8_t *) av_malloc(out_bytes);
    if (!out) return -1;
    int converted = swr_convert(a->swr, &out, out_samples,
            (const uint8_t **) frame->extended_data,
            frame->nb_samples);
    int ret = -1;
    if (converted > 0) {
        ret = audio_append_pcm(a, out,
                (size_t) converted * out_channels * 2);
    } else if (converted == 0) {
        ret = 0;
    }
    av_free(out);
    return ret;
}

static int audio_drain(LegacyAudio *a, int64_t fallback_pts) {
    int frames = 0;
    for (;;) {
        AVFrame *frame = av_frame_alloc();
        if (!frame) return -1;
        int ret = avcodec_receive_frame(a->ctx, frame);
        if (ret != 0) {
            av_frame_free(&frame);
            return frames;
        }
        if (frames == 0) {
            int64_t pts = frame->best_effort_timestamp;
            if (pts == AV_NOPTS_VALUE) pts = frame->pts;
            a->out_pts_us = pts == AV_NOPTS_VALUE
                    ? fallback_pts : pts;
        }
        int converted = audio_convert_frame(a, frame);
        av_frame_free(&frame);
        if (converted < 0) return -1;
        frames++;
    }
}

/* PCM s16 bytes for this packet (all frames it produced),
 * empty array when the decoder needs more input, NULL on
 * a hard failure run. */
JNIEXPORT jbyteArray JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeAudioDecode(
        JNIEnv *env, jclass clazz, jlong handle, jobject data,
        jint offset, jint length, jlong pts_us, jboolean eos,
        jboolean reset) {
    (void) clazz;
    LegacyAudio *a = audio_from_handle(handle);
    if (!a || !a->ctx) return NULL;
    pthread_mutex_lock(&a->lock);
    if (reset) {
        a->consec_errors = 0;
        avcodec_flush_buffers(a->ctx);
        if (a->swr) {
            swr_close(a->swr);
            swr_init(a->swr);
        }
    }
    a->pcm_len = 0;
    a->out_pts_us = INT64_MIN;
    int ret = 0;
    if (eos) {
        ret = avcodec_send_packet(a->ctx, NULL);
        if (ret == 0 || ret == AVERROR_EOF) {
            ret = audio_drain(a, pts_us) < 0 ? -1 : 0;
        }
    } else if (data && length > 0) {
        uint8_t *src = (uint8_t *)
                (*env)->GetDirectBufferAddress(env, data);
        if (!src) {
            pthread_mutex_unlock(&a->lock);
            return NULL;
        }
        AVPacket *pkt = av_packet_alloc();
        if (!pkt || av_new_packet(pkt, length) < 0) {
            av_packet_free(&pkt);
            pthread_mutex_unlock(&a->lock);
            return NULL;
        }
        memcpy(pkt->data, src + offset, (size_t) length);
        pkt->pts = pts_us;
        pkt->dts = AV_NOPTS_VALUE;
        ret = avcodec_send_packet(a->ctx, pkt);
        while (ret == AVERROR(EAGAIN)) {
            if (audio_drain(a, pts_us) <= 0) break;
            ret = avcodec_send_packet(a->ctx, pkt);
        }
        av_packet_free(&pkt);
        if (ret == 0) {
            ret = audio_drain(a, pts_us) < 0 ? -1 : 0;
        } else if (ret != AVERROR(EAGAIN)) {
            /* Damaged packet: skip it; only a long run is
             * a hard failure (same policy as video). */
            if (++a->consec_errors >= 30) {
                pthread_mutex_unlock(&a->lock);
                return NULL;
            }
            avcodec_flush_buffers(a->ctx);
            a->pcm_len = 0;
            ret = 0;
        } else {
            ret = 0;
        }
    }
    if (ret < 0) {
        pthread_mutex_unlock(&a->lock);
        return NULL;
    }
    if (a->pcm_len > 0) a->consec_errors = 0;
    jbyteArray out = (*env)->NewByteArray(env,
            (jsize) a->pcm_len);
    if (out && a->pcm_len > 0) {
        (*env)->SetByteArrayRegion(env, out, 0,
                (jsize) a->pcm_len, (jbyte *) a->pcm);
    }
    pthread_mutex_unlock(&a->lock);
    return out;
}

JNIEXPORT jlong JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeAudioPts(
        JNIEnv *env, jclass clazz, jlong handle) {
    (void) env; (void) clazz;
    LegacyAudio *a = audio_from_handle(handle);
    return a ? (jlong) a->out_pts_us : INT64_MIN;
}

JNIEXPORT jint JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeAudioChannels(
        JNIEnv *env, jclass clazz, jlong handle) {
    (void) env; (void) clazz;
    LegacyAudio *a = audio_from_handle(handle);
    return a ? a->out_channels : 0;
}

JNIEXPORT jint JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeAudioSampleRate(
        JNIEnv *env, jclass clazz, jlong handle) {
    (void) env; (void) clazz;
    LegacyAudio *a = audio_from_handle(handle);
    return a ? a->out_sample_rate : 0;
}

JNIEXPORT void JNICALL
Java_com_wistream_app_player_legacy_FfmpegLegacy_nativeAudioRelease(
        JNIEnv *env, jclass clazz, jlong handle) {
    (void) env; (void) clazz;
    LegacyAudio *a = audio_from_handle(handle);
    if (!a) return;
    pthread_mutex_lock(&a->lock);
    swr_free(&a->swr);
    avcodec_free_context(&a->ctx);
    free(a->pcm);
    pthread_mutex_unlock(&a->lock);
    pthread_mutex_destroy(&a->lock);
    free(a);
}
