package com.wistream.app.player.legacy;

import android.os.Handler;
import android.view.Surface;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.common.util.Util;
import androidx.media3.decoder.CryptoConfig;
import androidx.media3.decoder.Decoder;
import androidx.media3.decoder.DecoderException;
import androidx.media3.decoder.DecoderInputBuffer;
import androidx.media3.decoder.SimpleDecoder;
import androidx.media3.decoder.DecoderOutputBuffer;
import androidx.media3.decoder.SimpleDecoderOutputBuffer;
import androidx.media3.decoder.VideoDecoderOutputBuffer;
import androidx.media3.exoplayer.ExoPlaybackException;
import androidx.media3.exoplayer.RendererCapabilities;
import androidx.media3.exoplayer.audio.AudioRendererEventListener;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DecoderAudioRenderer;
import androidx.media3.exoplayer.video.DecoderVideoRenderer;
import androidx.media3.exoplayer.video.VideoRendererEventListener;

import java.nio.ByteBuffer;
import java.util.function.Predicate;
import java.util.List;

/**
 * FFmpeg software fallback renderer for normal files the
 * phone cannot decode: legacy codecs (MPEG-4 Part 2/DivX,
 * H.263, MPEG-2, VC-1/WMV, FLV, MJPEG, RealVideo,
 * Theora...), modern profile failures (Hi10P / 4:2:2 /
 * 4:4:4 H.264, HEVC/VP8/VP9/AV1 profiles the chip lacks),
 * and normal professional/lossless codecs (ProRes, DNxHD,
 * CineForm, FFV1, HuffYUV...).
 *
 * Hardware always wins: this renderer claims a format
 * only when the capability check says no phone hardware
 * decoder accepts that codec/profile/size/fps, so
 * supported H.264/HEVC/AV1/VP9 never enter software.
 * Dolby Vision is deliberately not claimed. The native
 * side is a minimal FFmpeg build (selected libavformat
 * demuxers + libavcodec fallback decoders, libswscale,
 * libswresample). Media3 still handles modern containers,
 * networking, track selection and A/V sync.
 *
 * If the native library cannot load, {@link #isAvailable()}
 * is false and the renderer is not added, so playback falls
 * back to the previous phone-decoder behaviour.
 */
@UnstableApi
public final class FfmpegLegacy {

    private static final boolean AVAILABLE;

    static {
        boolean ok;
        try {
            System.loadLibrary("wistream_legacy");
            ok = true;
        } catch (Throwable t) {
            ok = false;
        }
        AVAILABLE = ok;
    }

    private FfmpegLegacy() {}

    public static boolean isAvailable() {
        return AVAILABLE;
    }

    /** FFmpeg decoder name for a video MIME type, or null.
     *  Claiming a MIME here does not mean software plays
     *  it: the renderer only claims when the phone
     *  hardware capability check fails for the format. */
    @Nullable
    public static String codecNameForMime(@Nullable String mimeType) {
        if (mimeType == null) return null;
        switch (mimeType.toLowerCase()) {
            case "video/avc":
                return "h264";
            case "video/hevc":
                return "hevc";
            case "video/av01":
                return "av1";
            case "video/x-vnd.on2.vp9":
                return "vp9";
            case "video/x-vnd.on2.vp8":
                return "vp8";
            case "video/mp4v-es":
            case "video/divx":
            case "video/x-divx":
                return "mpeg4";
            case "video/3gpp":
            case "video/h263":
                return "h263";
            case "video/mpeg2":
            case "video/mpeg":
            case "video/x-mpeg2":
            case "video/mp2v":
                return "mpeg2video";
            case "video/vc1":
            case "video/x-ms-vc1":
                return "vc1";
            case "video/x-ms-wmv":
                return "wmv3";
            case "video/x-flv":
            case "video/sorenson":
            case "video/x-sorenson":
                return "flv";
            case "video/mjpeg":
            case "video/x-motion-jpeg":
                return "mjpeg";
            case "video/vnd.rn-realvideo":
            case "video/x-pn-realvideo":
                return "rv40";
            case "video/theora":
                return "theora";
            case "video/x-ms-wmv1":
                return "wmv1";
            case "video/x-ms-wmv2":
                return "wmv2";
            case "video/h261":
                return "h261";
            case "video/x-vp6":
                return "vp6f";
            case "video/x-svq":
                return "svq3";
            case "video/cinepak":
                return "cinepak";
            case "video/prores":
            case "video/x-prores":
                return "prores";
            case "video/dnxhd":
            case "video/x-dnxhd":
                return "dnxhd";
            case "video/dv":
                return "dvvideo";
            case "video/jpeg2000":
            case "video/x-jpeg2000":
                return "jpeg2000";
            default:
                String lower = mimeType.toLowerCase();
                if (lower.startsWith("video/x-ffmpeg-")) {
                    String name = lower.substring(
                            "video/x-ffmpeg-".length());
                    return isBundledVideoDecoder(name)
                            ? name : null;
                }
                return null;
        }
    }

    /** Exact bundled FFmpeg video decoder names. */
    static boolean isBundledVideoDecoder(String name) {
        switch (name) {
            case "h264": case "hevc": case "vp8":
            case "vp9": case "av1": case "prores":
            case "dnxhd": case "cfhd": case "jpeg2000":
            case "huffyuv": case "ffv1": case "lagarith":
            case "utvideo": case "magicyuv":
            case "dirac": case "snow": case "mpeg4":
            case "h263": case "h261":
            case "mpeg1video": case "mpeg2video":
            case "mpegvideo": case "vc1": case "wmv1":
            case "wmv2": case "wmv3": case "flv":
            case "mjpeg": case "mjpegb": case "rv10":
            case "rv20": case "rv30": case "rv40":
            case "theora": case "vp6": case "vp6a":
            case "vp6f": case "vp7": case "svq1":
            case "svq3": case "msmpeg4v1":
            case "msmpeg4v2": case "msmpeg4":
            case "cinepak": case "indeo2":
            case "indeo3": case "indeo4":
            case "indeo5": case "qtrle": case "rpza":
            case "msrle": case "msvideo1":
            case "vcr1": case "cljr": case "8bps":
            case "qpeg": case "sp5x": case "fraps":
            case "camtasia": case "tscc2":
            case "dvvideo": case "aic": case "amv":
            case "binkvideo": case "smackvid":
            case "kmvc": case "roqvideo": case "dxa":
            case "flic": case "gif": case "webp":
            case "png": case "jpegls": case "v210":
            case "rawvideo": case "mss1": case "mss2":
            case "cyuv":
                return true;
            default:
                return false;
        }
    }

    /**
     * Exact FFmpeg video decoder for a format. The demuxer
     * sets Format.codecs to the real codec name (rv30 vs
     * rv40, wmv1 vs wmv3, msmpeg4v1/2/3 share one MIME
     * type), so prefer it; fall back to the MIME table for
     * Media3-extracted files. Dolby Vision codec strings
     * are never claimed (excluded by direction).
     */
    @Nullable
    public static String codecNameForFormat(Format format) {
        String codecs = format.codecs;
        if (codecs != null) {
            String lower = codecs.toLowerCase();
            if (lower.startsWith("dvh")
                    || lower.startsWith("dovi")
                    || lower.contains("dolby")) {
                return null;
            }
            if (lower.startsWith("avc1")
                    || lower.startsWith("avc3")) {
                return "h264";
            }
            if (lower.startsWith("hev1")
                    || lower.startsWith("hvc1")) {
                return "hevc";
            }
            if (lower.startsWith("vp09")) return "vp9";
            if (lower.startsWith("vp08")) return "vp8";
            if (lower.startsWith("av01")) return "av1";
            if (lower.startsWith("mp4v")) return "mpeg4";
            switch (lower) {
                case "divx":
                    return "mpeg4";
                case "msmpeg4v3":
                    // Decoder struct name in FFmpeg.
                    return "msmpeg4";
                case "tscc":
                    return "camtasia";
                case "jpeg2000":
                case "j2k":
                    return "jpeg2000";
                default:
                    if (isBundledVideoDecoder(lower)) {
                        return lower;
                    }
                    break;
            }
        }
        if (format.sampleMimeType != null
                && format.sampleMimeType.toLowerCase()
                        .contains("dolby")) {
            return null;
        }
        return codecNameForMime(format.sampleMimeType);
    }

    /** Exact bundled FFmpeg audio decoder names. */
    static boolean isBundledAudioDecoder(String name) {
        switch (name) {
            case "aac": case "mp3": case "mp2":
            case "mp1": case "ac3": case "eac3":
            case "dca": case "truehd": case "mlp":
            case "vorbis": case "opus": case "flac":
            case "alac": case "ape": case "wavpack":
            case "tta": case "dsd_lsbf":
            case "dsd_msbf": case "dsd_lsbf_planar":
            case "dsd_msbf_planar": case "wmav1":
            case "wmav2": case "wmapro":
            case "wmalossless": case "wmavoice":
            case "real_144": case "real_288":
            case "cook": case "sipr": case "ralf":
            case "atrac1": case "atrac3":
            case "atrac3plus": case "atrac9":
            case "amrnb": case "amrwb": case "gsm":
            case "gsm_ms": case "qcelp":
            case "evrc": case "speex":
            case "binkaudio_dct":
            case "binkaudio_rdft": case "mpc7":
            case "mpc8": case "tak": case "shorten":
            case "nellymoser": case "qdm2":
            case "qdmc": case "truespeech":
            case "mace3": case "mace6":
            case "ilbc": case "xma1": case "xma2":
            case "on2avc": case "dss_sp":
            case "sol_dpcm": case "g722":
            case "g726": case "g726le":
                return true;
            default:
                return name.startsWith("pcm_")
                        || name.startsWith("adpcm_");
        }
    }

    /** FFmpeg audio decoder for a format, or null. */
    @Nullable
    public static String audioCodecNameForFormat(Format format) {
        String codecs = format.codecs;
        if (codecs != null) {
            String lower = codecs.toLowerCase();
            if (lower.startsWith("mp4a")) return "aac";
            if (lower.startsWith("ac-3")) return "ac3";
            if (lower.startsWith("ec-3")) return "eac3";
            if (lower.startsWith("dts")) return "dca";
            switch (lower) {
                case "dts":
                    return "dca";
                case "ra_144":
                    return "real_144";
                case "ra_288":
                    return "real_288";
                case "atrac3p":
                    return "atrac3plus";
                case "amr_nb":
                    return "amrnb";
                case "amr_wb":
                    return "amrwb";
                case "gsm_ms":
                    return "gsm_ms";
                default:
                    if (isBundledAudioDecoder(lower)) {
                        return lower;
                    }
                    break;
            }
        }
        String mime = format.sampleMimeType;
        if (mime == null) return null;
        switch (mime.toLowerCase()) {
            case "audio/mp4a-latm":
                return "aac";
            case "audio/mpeg":
                return "mp3";
            case "audio/ac3":
                return "ac3";
            case "audio/eac3":
                return "eac3";
            case "audio/vnd.dts":
            case "audio/vnd.dts.hd":
                return "dca";
            case "audio/true-hd":
                return "truehd";
            case "audio/x-ms-wma":
                return "wmav2";
            case "audio/vnd.rn-realaudio":
            case "audio/x-realaudio":
                return "cook";
            case "audio/vorbis":
                return "vorbis";
            case "audio/opus":
                return "opus";
            case "audio/flac":
                return "flac";
            case "audio/alac":
                return "alac";
            case "audio/3gpp":
                return "amrnb";
            case "audio/amr-wb":
                return "amrwb";
            case "audio/gsm":
                return "gsm";
            case "audio/qcelp":
                return "qcelp";
            case "audio/evrc":
                return "evrc";
            case "audio/speex":
                return "speex";
            case "audio/x-ape":
                return "ape";
            case "audio/x-wavpack":
                return "wavpack";
            case "audio/x-tta":
                return "tta";
            default:
                String lower = mime.toLowerCase();
                if (lower.startsWith("audio/x-ffmpeg-")) {
                    String name = lower.substring(
                            "audio/x-ffmpeg-".length());
                    return isBundledAudioDecoder(name)
                            ? name : null;
                }
                return null;
        }
    }

    /**
     * Random-access byte source for the FFmpeg demuxer.
     * Implemented by the extractor over the existing
     * HTTP/FTP/local DataSource (range/restart-offset
     * reads), so demuxing streams and seeks without
     * downloading the whole file. Called on the loader
     * thread from native code; method name is bound by
     * JNI lookup, keep it in proguard-rules.pro.
     */
    public interface DemuxIo {
        /** Bytes read, or -1 at end of file / on error. */
        int readAt(long position, byte[] buffer,
                   int offset, int length);

        /** Total size in bytes, or -1 when unknown. */
        long size();
    }

    static native long nativeDemuxOpen(DemuxIo io);

    static native void nativeDemuxClose(long handle);

    static native long nativeDemuxDurationUs(long handle);

    static native int nativeDemuxStreamCount(long handle);

    /** 1 = video, 2 = audio, 3 = text, 0 = other. */
    static native int nativeDemuxStreamType(
            long handle, int stream);

    static native String nativeDemuxCodecName(
            long handle, int stream);

    static native int nativeDemuxWidth(long handle, int stream);

    static native int nativeDemuxHeight(long handle, int stream);

    static native int nativeDemuxChannels(
            long handle, int stream);

    static native int nativeDemuxSampleRate(
            long handle, int stream);

    static native int nativeDemuxBitrate(
            long handle, int stream);

    static native float nativeDemuxFrameRate(
            long handle, int stream);

    /** FFmpeg profile id (H.264/HEVC profile_idc, VP9/AV1
     *  profile number), or -99 when unknown. */
    static native int nativeDemuxProfile(
            long handle, int stream);

    @Nullable
    static native byte[] nativeDemuxExtradata(
            long handle, int stream);

    @Nullable
    static native String nativeDemuxLanguage(
            long handle, int stream);

    @Nullable
    static native String nativeDemuxTitle(
            long handle, int stream);

    static native boolean nativeDemuxAttachedPic(
            long handle, int stream);

    static native boolean nativeDemuxSeek(
            long handle, long timeUs);

    /**
     * Read one packet. Returns its stream index, -1 at
     * end of file, -2 on a read/format error. Packet
     * fields are then read with the getters below.
     */
    static native int nativeDemuxRead(long handle);

    static native long nativeDemuxPacketPtsUs(long handle);

    static native long nativeDemuxPacketDurationUs(long handle);

    static native boolean nativeDemuxPacketKeyFrame(long handle);

    @Nullable
    static native byte[] nativeDemuxPacketData(long handle);

    private static native long nativeAudioCreate(
            String codecName, @Nullable byte[] extradata,
            int channels, int sampleRate);

    /** PCM s16 interleaved, empty = no frame yet,
     *  null = hard decode error. */
    @Nullable
    private static native byte[] nativeAudioDecode(
            long handle, @Nullable ByteBuffer data, int offset,
            int length, long ptsUs, boolean eos, boolean reset);

    private static native long nativeAudioPts(long handle);

    private static native int nativeAudioChannels(long handle);

    private static native int nativeAudioSampleRate(long handle);

    private static native void nativeAudioRelease(long handle);

    private static native long nativeCreate(
            String codecName, @Nullable byte[] extradata,
            int width, int height);

    private static native int nativeDecode(
            long handle, @Nullable ByteBuffer data, int offset,
            int length, long ptsUs, boolean eos, boolean reset);

    private static native void nativeSetSkipNonRef(
            long handle, boolean skip);

    /** Above this speed, skip non-reference (B) frames so
     *  software decoding stays on the audio clock. */
    public static boolean shouldSkipNonRef(float speed) {
        return speed > 1.25f;
    }

    private static native long nativeFramePts(long handle, int slot);

    private static native int nativeFrameWidth(long handle, int slot);

    private static native int nativeFrameHeight(long handle, int slot);

    private static native void nativeReleaseSlot(long handle, int slot);

    private static native int nativeRender(
            long handle, int slot, Surface surface);

    private static native void nativeRelease(long handle);

    /**
     * Renderer placed before MediaCodec. It claims a format
     * only when no phone hardware decoder accepts that
     * codec/profile/size/fps, so hardware-supported files
     * stay on the phone decoder and unsupported normal
     * files start here directly, with no failed phone
     * attempt first. A forced retry (hardware failed at
     * start) also claims through the same predicate.
     */
    public static final class Renderer extends DecoderVideoRenderer {

        private LegacyDecoder decoder;
        private final Predicate<Format> phoneHardwareSupported;
        private float currentSpeed = 1f;

        public Renderer(
                long allowedJoiningTimeMs,
                @Nullable Handler eventHandler,
                @Nullable VideoRendererEventListener eventListener,
                int maxDroppedFramesToNotify,
                Predicate<Format> phoneHardwareSupported) {
            super(allowedJoiningTimeMs, eventHandler, eventListener,
                    maxDroppedFramesToNotify);
            this.phoneHardwareSupported = phoneHardwareSupported;
        }

        @Override
        public String getName() {
            return "FfmpegLegacyVideoRenderer";
        }

        @Override
        public int supportsFormat(Format format) {
          try {
            if (!AVAILABLE
                    || codecNameForFormat(format) == null
                    || phoneHardwareSupported.test(format)) {
                return RendererCapabilities.create(
                        C.FORMAT_UNSUPPORTED_TYPE);
            }
            if (isHeavyForSoftware(format.width,
                    format.height, format.frameRate)) {
                // 8K / 4K120-class software decoding is
                // excluded by direction: honest limit
                // instead of a stuttering attempt.
                return RendererCapabilities.create(
                        C.FORMAT_EXCEEDS_CAPABILITIES);
            }
            return RendererCapabilities.create(
                    C.FORMAT_HANDLED,
                    RendererCapabilities.ADAPTIVE_NOT_SEAMLESS,
                    RendererCapabilities.TUNNELING_NOT_SUPPORTED);
          } catch (Throwable t) {
            // Never crash track selection for any video.
            return RendererCapabilities.create(
                    C.FORMAT_UNSUPPORTED_TYPE);
          }
        }

        @Override
        protected Decoder<DecoderInputBuffer,
                VideoDecoderOutputBuffer,
                DecoderException> createDecoder(
                Format format, @Nullable CryptoConfig cryptoConfig)
                throws DecoderException {
            decoder = new LegacyDecoder(format);
            decoder.setSkipNonRef(shouldSkipNonRef(currentSpeed));
            return decoder;
        }

        @Override
        protected void renderOutputBufferToSurface(
                VideoDecoderOutputBuffer outputBuffer, Surface surface)
                throws DecoderException {
            LegacyDecoder current = decoder;
            if (current != null && outputBuffer.decoderPrivate >= 0) {
                try {
                    nativeRender(current.handle,
                            outputBuffer.decoderPrivate, surface);
                } catch (Throwable ignored) {
                    // Native render failure drops the frame,
                    // it must not force-close the app.
                }
            }
            outputBuffer.release();
        }

        // Media3 1.5.1 speed hook for renderers (there is
        // no onPlaybackParametersChanged on a renderer in
        // this version). targetPlaybackSpeed is the speed
        // the user selected; above 1.25x the decoder skips
        // non-reference frames to stay on the audio clock.
        @Override
        public void setPlaybackSpeed(
                float currentPlaybackSpeed,
                float targetPlaybackSpeed)
                throws ExoPlaybackException {
            super.setPlaybackSpeed(
                    currentPlaybackSpeed, targetPlaybackSpeed);
            currentSpeed = targetPlaybackSpeed;
            LegacyDecoder current = decoder;
            if (current != null) {
                current.setSkipNonRef(
                        shouldSkipNonRef(targetPlaybackSpeed));
            }
        }

        @Override
        protected void setDecoderOutputMode(int outputMode) {
            // Frames are always rendered to the Surface in
            // native code; no mode switch needed.
        }
    }

    private static final class LegacyDecoder
            extends SimpleDecoder<DecoderInputBuffer,
                    VideoDecoderOutputBuffer, DecoderException>
            implements VideoDecoderOutputBuffer.Owner<
                    VideoDecoderOutputBuffer> {

        private final long handle;
        private final String codecName;
        private volatile boolean released;

        LegacyDecoder(Format format) throws DecoderException {
            super(new DecoderInputBuffer[16],
                    new VideoDecoderOutputBuffer[
                            outputBufferCount(format)]);
            codecName = codecNameForFormat(format);
            if (codecName == null) {
                throw new DecoderException(
                        "No FFmpeg legacy decoder for "
                                + format.sampleMimeType);
            }
            byte[] extradata = videoExtradata(
                    codecName, format.initializationData);
            long created;
            try {
                created = nativeCreate(codecName, extradata,
                        Math.max(0, format.width),
                        Math.max(0, format.height));
            } catch (Throwable t) {
                throw new DecoderException(
                        "FFmpeg legacy decoder unavailable: "
                                + codecName, t);
            }
            handle = created;
            if (handle == 0) {
                throw new DecoderException(
                        "FFmpeg legacy decoder init failed: "
                                + codecName);
            }
            setInitialInputBufferSize(
                    initialInputBufferSize(format));
        }

        @Override
        public String getName() {
            return "ffmpeg-" + codecName;
        }

        @Override
        protected DecoderInputBuffer createInputBuffer() {
            return new DecoderInputBuffer(
                    DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_DIRECT);
        }

        @Override
        protected VideoDecoderOutputBuffer createOutputBuffer() {
            VideoDecoderOutputBuffer buffer =
                    new VideoDecoderOutputBuffer(this);
            buffer.decoderPrivate = -1;
            return buffer;
        }

        @Override
        public void releaseOutputBuffer(
                VideoDecoderOutputBuffer outputBuffer) {
            if (outputBuffer.decoderPrivate >= 0 && !released) {
                try {
                    nativeReleaseSlot(handle,
                            outputBuffer.decoderPrivate);
                } catch (Throwable ignored) {
                }
                outputBuffer.decoderPrivate = -1;
            }
            super.releaseOutputBuffer(outputBuffer);
        }

        @Override
        protected DecoderException createUnexpectedDecodeException(
                Throwable error) {
            return new DecoderException(
                    "FFmpeg legacy decode error", error);
        }

        @Override
        @Nullable
        protected DecoderException decode(
                DecoderInputBuffer inputBuffer,
                VideoDecoderOutputBuffer outputBuffer,
                boolean reset) {
            boolean eos = inputBuffer.isEndOfStream();
            ByteBuffer data = null;
            int offset = 0;
            int length = 0;
            if (!eos && inputBuffer.data != null) {
                data = inputBuffer.data;
                offset = data.position();
                length = data.remaining();
                if (length == 0) data = null;
            }
            if (data != null
                    && (codecName.equals("h264")
                            || codecName.equals("hevc"))) {
                // MP4/MKV samples are length-prefixed for
                // MediaCodec; FFmpeg wants Annex B.
                ByteBuffer annexB = toAnnexB(
                        data, offset, length);
                if (annexB != null) {
                    data = annexB;
                    offset = 0;
                    length = annexB.remaining();
                }
            }
            int slot = nativeDecode(handle, data, offset, length,
                    inputBuffer.timeUs, eos, reset);
            if (slot == -2) {
                return new DecoderException(
                        "FFmpeg legacy decoder failed: " + codecName);
            }
            if (slot < 0) {
                if (eos) {
                    outputBuffer.addFlag(C.BUFFER_FLAG_END_OF_STREAM);
                } else {
                    // B-frame delay: no frame for this packet yet.
                    outputBuffer.shouldBeSkipped = true;
                }
                return null;
            }
            outputBuffer.decoderPrivate = slot;
            long pts = nativeFramePts(handle, slot);
            if (pts == Long.MIN_VALUE || pts == 0) {
                // No timestamp from the decoder: fall back
                // to the sample time so sync never breaks.
                pts = inputBuffer.timeUs;
            }
            // Media3 1.4+ removed Buffer.isDecodeOnly and
            // the decode-only buffer flag: frames before
            // the output start time (e.g. pre-seek
            // reference frames) are skipped by timestamp
            // instead. Never skip the EOS drain frame.
            if (!eos && !isAtLeastOutputStartTimeUs(pts)) {
                outputBuffer.shouldBeSkipped = true;
            }
            outputBuffer.init(pts, C.VIDEO_OUTPUT_MODE_SURFACE_YUV,
                    null);
            if (eos) {
                // Drained frame at end of stream: flag EOS
                // with it or playback hangs at the tail and
                // autoplay-next never fires.
                outputBuffer.addFlag(C.BUFFER_FLAG_END_OF_STREAM);
            }
            outputBuffer.initForPrivateFrame(
                    nativeFrameWidth(handle, slot),
                    nativeFrameHeight(handle, slot));
            return null;
        }

        void setSkipNonRef(boolean skip) {
            if (!released) {
                try {
                    nativeSetSkipNonRef(handle, skip);
                } catch (Throwable ignored) {
                }
            }
        }

        @Override
        public void release() {
            if (released) return;
            released = true;
            super.release();
            try {
                nativeRelease(handle);
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * FFmpeg audio renderer for codecs the phone cannot
     * decode (TrueHD/MLP, DTS, WMA, RealAudio/Cook, ALAC,
     * APE, WavPack, ATRAC, AC-3/E-AC-3 without a phone
     * decoder, channel/rate combinations the phone
     * decoder rejects...). It claims a format only when
     * no phone decoder accepts it, so supported
     * AAC/MP3/Opus/Vorbis/FLAC stay on the phone decoder.
     * Output is PCM s16 through the normal Media3 audio
     * sink, so sync, speed and the audio-delay processor
     * behave exactly like phone-decoded audio.
     */
    public static final class AudioRenderer
            extends DecoderAudioRenderer<LegacyAudioDecoder> {

        private final Predicate<Format> phoneSupported;

        public AudioRenderer(
                @Nullable Handler eventHandler,
                @Nullable AudioRendererEventListener eventListener,
                AudioSink audioSink,
                Predicate<Format> phoneSupported) {
            super(eventHandler, eventListener, audioSink);
            this.phoneSupported = phoneSupported;
        }

        @Override
        public String getName() {
            return "FfmpegLegacyAudioRenderer";
        }

        // Media3 1.5.1: DecoderAudioRenderer.supportsFormat
        // is final; subclasses report C.FormatSupport here.
        @Override
        protected int supportsFormatInternal(Format format) {
            try {
                if (!AVAILABLE
                        || audioCodecNameForFormat(format) == null
                        || phoneSupported.test(format)) {
                    return C.FORMAT_UNSUPPORTED_TYPE;
                }
                return C.FORMAT_HANDLED;
            } catch (Throwable t) {
                return C.FORMAT_UNSUPPORTED_TYPE;
            }
        }

        @Override
        protected LegacyAudioDecoder createDecoder(
                Format format, @Nullable CryptoConfig cryptoConfig)
                throws DecoderException {
            return new LegacyAudioDecoder(format);
        }

        @Override
        protected Format getOutputFormat(
                LegacyAudioDecoder decoder) {
            return decoder.outputFormat();
        }
    }

    private static final class LegacyAudioDecoder
            extends SimpleDecoder<DecoderInputBuffer,
                    SimpleDecoderOutputBuffer, DecoderException>
            implements DecoderOutputBuffer.Owner<
                    SimpleDecoderOutputBuffer> {

        private final long handle;
        private final String codecName;
        private int channels;
        private int sampleRate;
        private volatile boolean released;

        LegacyAudioDecoder(Format format) throws DecoderException {
            super(new DecoderInputBuffer[16],
                    new SimpleDecoderOutputBuffer[8]);
            codecName = audioCodecNameForFormat(format);
            if (codecName == null) {
                throw new DecoderException(
                        "No FFmpeg audio decoder for "
                                + format.sampleMimeType);
            }
            channels = format.channelCount > 0
                    ? format.channelCount : 2;
            sampleRate = format.sampleRate > 0
                    ? format.sampleRate : 44100;
            byte[] extradata = audioExtradata(
                    codecName, format.initializationData);
            long created;
            try {
                created = nativeAudioCreate(codecName, extradata,
                        channels, sampleRate);
            } catch (Throwable t) {
                throw new DecoderException(
                        "FFmpeg audio decoder unavailable: "
                                + codecName, t);
            }
            handle = created;
            if (handle == 0) {
                throw new DecoderException(
                        "FFmpeg audio decoder init failed: "
                                + codecName);
            }
            setInitialInputBufferSize(64 * 1024);
        }

        @Override
        public String getName() {
            return "ffmpeg-" + codecName;
        }

        @Override
        protected DecoderInputBuffer createInputBuffer() {
            return new DecoderInputBuffer(
                    DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_DIRECT);
        }

        @Override
        protected SimpleDecoderOutputBuffer createOutputBuffer() {
            return new SimpleDecoderOutputBuffer(this);
        }

        Format outputFormat() {
            return Util.getPcmFormat(
                    C.ENCODING_PCM_16BIT, channels, sampleRate);
        }

        @Override
        public void releaseOutputBuffer(
                SimpleDecoderOutputBuffer outputBuffer) {
            super.releaseOutputBuffer(outputBuffer);
        }

        @Override
        protected DecoderException createUnexpectedDecodeException(
                Throwable error) {
            return new DecoderException(
                    "FFmpeg audio decode error", error);
        }

        @Override
        @Nullable
        protected DecoderException decode(
                DecoderInputBuffer inputBuffer,
                SimpleDecoderOutputBuffer outputBuffer,
                boolean reset) {
            boolean eos = inputBuffer.isEndOfStream();
            ByteBuffer data = null;
            int offset = 0;
            int length = 0;
            if (!eos && inputBuffer.data != null) {
                data = inputBuffer.data;
                offset = data.position();
                length = data.remaining();
                if (length == 0) data = null;
            }
            byte[] pcm = nativeAudioDecode(handle, data, offset,
                    length, inputBuffer.timeUs, eos, reset);
            if (pcm == null) {
                return new DecoderException(
                        "FFmpeg audio decoder failed: " + codecName);
            }
            int outChannels = nativeAudioChannels(handle);
            int outRate = nativeAudioSampleRate(handle);
            if (outChannels > 0) channels = outChannels;
            if (outRate > 0) sampleRate = outRate;
            long pts = nativeAudioPts(handle);
            if (pts == Long.MIN_VALUE) pts = inputBuffer.timeUs;
            // SimpleDecoderOutputBuffer (core media3-decoder)
            // carries PCM bytes + pts; channel count / sample
            // rate come from getOutputFormat() above, updated
            // from the native decoder before init.
            ByteBuffer out = outputBuffer.init(pts, pcm.length);
            if (pcm.length == 0) {
                if (eos) {
                    outputBuffer.addFlag(
                            C.BUFFER_FLAG_END_OF_STREAM);
                } else {
                    // Decoder priming: no frame for this
                    // packet yet.
                    outputBuffer.shouldBeSkipped = true;
                }
                return null;
            }
            out.clear();
            out.put(pcm);
            out.flip();
            if (eos) {
                outputBuffer.addFlag(C.BUFFER_FLAG_END_OF_STREAM);
            }
            return null;
        }

        @Override
        public void release() {
            if (released) return;
            released = true;
            super.release();
            try {
                nativeAudioRelease(handle);
            } catch (Throwable ignored) {
            }
        }
    }

    /** Heavy software targets excluded: above 4K, or
     *  above 1080p at more than 60fps. Unknown size/fps
     *  is attempted (normal files report both). */
    static boolean isHeavyForSoftware(
            int width, int height, float frameRate) {
        long pixels = (long) Math.max(0, width)
                * Math.max(0, height);
        if (pixels > 4096L * 2160L) return true;
        return pixels > 1920L * 1080L && frameRate > 60f;
    }

    // ---- Extradata / sample conversion helpers ----

    private static int outputBufferCount(Format format) {
        long pixels = (long) Math.max(0, format.width)
                * Math.max(0, format.height);
        // 4K software frames are ~12MB each in RGBA;
        // fewer in-flight buffers bound memory.
        if (pixels > 1920L * 1080L) return 6;
        if (pixels > 1280L * 720L) return 8;
        return 12;
    }

    private static int initialInputBufferSize(Format format) {
        long pixels = (long) Math.max(0, format.width)
                * Math.max(0, format.height);
        long size = Math.max(256L * 1024L, pixels / 2L);
        return (int) Math.min(size, 4L * 1024L * 1024L);
    }

    @Nullable
    private static byte[] joinInit(List<byte[]> init) {
        if (init == null || init.isEmpty()) return null;
        int total = 0;
        for (byte[] part : init) total += part.length;
        if (total == 0) return null;
        byte[] out = new byte[total];
        int offset = 0;
        for (byte[] part : init) {
            System.arraycopy(part, 0, out, offset,
                    part.length);
            offset += part.length;
        }
        return out;
    }

    /** Xiph-laced header pack from split headers
     *  (Vorbis/Theora extradata form FFmpeg expects). */
    @Nullable
    private static byte[] xiphJoin(List<byte[]> init) {
        if (init == null || init.isEmpty()) return null;
        if (init.size() == 1) return init.get(0);
        int headerBytes = 1;
        for (int i = 0; i < init.size() - 1; i++) {
            headerBytes += init.get(i).length / 255 + 1;
        }
        int total = headerBytes;
        for (byte[] part : init) total += part.length;
        byte[] out = new byte[total];
        int offset = 0;
        out[offset++] = (byte) (init.size() - 1);
        for (int i = 0; i < init.size() - 1; i++) {
            int remaining = init.get(i).length;
            while (remaining >= 255) {
                out[offset++] = (byte) 255;
                remaining -= 255;
            }
            out[offset++] = (byte) remaining;
        }
        for (byte[] part : init) {
            System.arraycopy(part, 0, out, offset,
                    part.length);
            offset += part.length;
        }
        return out;
    }

    @Nullable
    private static byte[] videoExtradata(
            String codecName, List<byte[]> init) {
        if (init == null || init.isEmpty()) return null;
        if (codecName.equals("h264")
                || codecName.equals("hevc")) {
            // Media3/demuxer init data is split SPS/PPS
            // (VPS/SPS/PPS); FFmpeg wants Annex B here.
            boolean annexB = init.get(0).length >= 4
                    && init.get(0)[0] == 0
                    && init.get(0)[1] == 0
                    && (init.get(0)[2] == 1
                            || (init.get(0)[2] == 0
                                    && init.get(0)[3] == 1));
            if (annexB) return joinInit(init);
            int total = 0;
            for (byte[] part : init) total += 4 + part.length;
            byte[] out = new byte[total];
            int offset = 0;
            for (byte[] part : init) {
                out[offset + 3] = 1;
                offset += 4;
                System.arraycopy(part, 0, out, offset,
                        part.length);
                offset += part.length;
            }
            return out;
        }
        if (codecName.equals("theora")) {
            return xiphJoin(init);
        }
        return joinInit(init);
    }

    @Nullable
    private static byte[] audioExtradata(
            String codecName, List<byte[]> init) {
        if (init == null || init.isEmpty()) return null;
        if (codecName.equals("opus")
                || codecName.equals("flac")
                || codecName.equals("aac")) {
            // OpusHead / STREAMINFO / AudioSpecificConfig
            // is the first entry; later entries are
            // MediaCodec delay/pre-roll values.
            return init.get(0);
        }
        if (codecName.equals("vorbis")) {
            return xiphJoin(init);
        }
        return joinInit(init);
    }

    /**
     * Convert a 4-byte length-prefixed H.264/HEVC sample
     * (MP4/MKV form) to Annex B for FFmpeg. Returns null
     * when the sample is already Annex B or does not parse
     * as length-prefixed (pass it through unchanged).
     */
    @Nullable
    static ByteBuffer toAnnexB(
            ByteBuffer data, int offset, int length) {
        if (length < 5) return null;
        ByteBuffer view = data.duplicate();
        view.position(offset);
        view.limit(offset + length);
        if (view.get(offset) == 0 && view.get(offset + 1) == 0
                && (view.get(offset + 2) == 1
                        || (view.get(offset + 2) == 0
                                && view.get(offset + 3) == 1))) {
            return null;
        }
        int pos = offset;
        int end = offset + length;
        int count = 0;
        while (pos + 4 <= end) {
            int nalLength = view.getInt(pos);
            if (nalLength <= 0
                    || pos + 4 + nalLength > end) {
                return null;
            }
            pos += 4 + nalLength;
            count++;
        }
        if (pos != end || count == 0) return null;
        ByteBuffer out = ByteBuffer.allocateDirect(length);
        pos = offset;
        while (pos + 4 <= end) {
            int nalLength = view.getInt(pos);
            out.putInt(1);
            ByteBuffer nal = view.duplicate();
            nal.position(pos + 4);
            nal.limit(pos + 4 + nalLength);
            out.put(nal);
            pos += 4 + nalLength;
        }
        out.flip();
        return out;
    }
}
