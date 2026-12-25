package com.wistream.app.player.legacy;

import android.net.Uri;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.ParserException;
import androidx.media3.common.util.ParsableByteArray;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;
import androidx.media3.extractor.Extractor;
import androidx.media3.extractor.ExtractorInput;
import androidx.media3.extractor.ExtractorOutput;
import androidx.media3.extractor.PositionHolder;
import androidx.media3.extractor.SeekMap;
import androidx.media3.extractor.SeekPoint;
import androidx.media3.extractor.TrackOutput;

import com.wistream.app.data.MediaContainers;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Media3 Extractor bridge over the bundled FFmpeg demuxer
 * (libavformat). Used only for containers Media3 cannot
 * open (RM/RMVB, WMV/ASF, AVI variants, FLV, VOB/MPG,
 * OGV...) or after Media3's extractor rejects a file.
 *
 * The demuxer reads through a custom AVIO callback into
 * the existing HTTP/FTP/local DataSource with range /
 * restart-offset reads, so playback streams and seeks
 * without downloading the whole file. Samples are handed
 * to the normal Media3 renderers: codecs/profiles the
 * phone supports stay on its hardware decoder, normal
 * codecs/profiles it cannot decode go to the FFmpeg
 * video/audio renderers. Track selection,
 * subtitles (external files merge as usual), buffering
 * watchdog and source fallback all stay Media3/engine
 * behaviour.
 */
@UnstableApi
public final class FfmpegDemuxExtractor implements Extractor {

    private final DataSource.Factory dataSourceFactory;
    @Nullable
    private final TransferListener transferListener;
    private final LongSupplier knownSizeBytes;
    private final String extension;
    // Media3 1.5.1 ExtractorInput has no getUri(); the
    // engine supplies the current item URI instead.
    private final Supplier<Uri> uriSupplier;

    private ExtractorOutput output;
    private Uri uri;
    private DataSource dataSource;
    private long nextPosition = -1;
    private long totalSize = -1;
    @Nullable
    private IOException ioError;

    private long handle;
    private boolean endOfInput;
    private long pendingSeekUs = -1;
    private final Map<Integer, TrackState> tracks =
            new HashMap<>();

    private static final class TrackState {
        final TrackOutput output;
        final int type;
        final String codecName;
        final int nalLengthSize;
        long lastPtsUs = -1;

        TrackState(TrackOutput output, int type,
                   String codecName, int nalLengthSize) {
            this.output = output;
            this.type = type;
            this.codecName = codecName;
            this.nalLengthSize = nalLengthSize;
        }
    }

    public FfmpegDemuxExtractor(
            DataSource.Factory dataSourceFactory,
            @Nullable TransferListener transferListener,
            LongSupplier knownSizeBytes,
            String extension,
            Supplier<Uri> uriSupplier) {
        this.dataSourceFactory = dataSourceFactory;
        this.transferListener = transferListener;
        this.knownSizeBytes = knownSizeBytes;
        this.extension = extension == null ? "" : extension;
        this.uriSupplier = uriSupplier;
    }

    @Override
    public boolean sniff(ExtractorInput input) {
        // Only constructed when routing already chose the
        // FFmpeg demuxer for this item.
        return true;
    }

    @Override
    public void init(ExtractorOutput output) {
        this.output = output;
    }

    // ---- AVIO byte source over the Media3 DataSource ----

    private final FfmpegLegacy.DemuxIo io =
            new FfmpegLegacy.DemuxIo() {
                @Override
                public int readAt(long position, byte[] buffer,
                                  int offset, int length) {
                    try {
                        return readAtGuarded(position, buffer,
                                offset, length);
                    } catch (IOException e) {
                        ioError = e;
                        return -1;
                    }
                }

                @Override
                public long size() {
                    return totalSize;
                }
            };

    private int readAtGuarded(long position, byte[] buffer,
                              int offset, int length)
            throws IOException {
        if (uri == null || length <= 0) return -1;
        if (totalSize > 0 && position >= totalSize) return -1;
        if (dataSource == null || nextPosition != position) {
            // Small forward skip: discard instead of paying
            // a reconnect (FTP login / HTTP range request).
            if (dataSource != null && position > nextPosition
                    && position - nextPosition <= 512 * 1024) {
                byte[] scratch = new byte[32 * 1024];
                long remaining = position - nextPosition;
                while (remaining > 0) {
                    int read = dataSource.read(scratch, 0,
                            (int) Math.min(scratch.length,
                                    remaining));
                    if (read == C.RESULT_END_OF_INPUT) {
                        return -1;
                    }
                    nextPosition += read;
                    remaining -= read;
                }
            } else {
                openAt(position);
            }
        }
        int read = dataSource.read(buffer, offset, length);
        if (read > 0) nextPosition += read;
        return read;
    }

    private void openAt(long position) throws IOException {
        closeDataSource();
        DataSource created = dataSourceFactory.createDataSource();
        if (transferListener != null) {
            created.addTransferListener(transferListener);
        }
        long remaining = created.open(new DataSpec.Builder()
                .setUri(uri)
                .setPosition(position)
                .build());
        dataSource = created;
        nextPosition = position;
        if (remaining >= 0) {
            totalSize = position + remaining;
        }
    }

    private void closeDataSource() {
        if (dataSource != null) {
            try {
                dataSource.close();
            } catch (Throwable ignored) {
            }
            dataSource = null;
            nextPosition = -1;
        }
    }

    // ---- Extractor ----

    @Override
    public int read(ExtractorInput input,
                    PositionHolder seekPosition)
            throws IOException {
        if (endOfInput) return RESULT_END_OF_INPUT;
        if (handle == 0) {
            openDemuxer(input);
        }
        int packets = 0;
        long bytes = 0;
        long firstPtsUs = -1;
        while (packets < 64 && bytes < 512 * 1024) {
            int stream = FfmpegLegacy.nativeDemuxRead(handle);
            if (stream == -1) {
                endOfInput = true;
                return packets > 0
                        ? RESULT_CONTINUE : RESULT_END_OF_INPUT;
            }
            if (stream == -2) {
                if (ioError != null) {
                    throw new IOException(
                            "WiStreamDemuxIO: could not read "
                                    + "this file from the server",
                            ioError);
                }
                throw ParserException
                        .createForUnsupportedContainerFeature(
                                "WiStreamDemuxFormat: "
                                        + MediaContainers.INSTANCE
                                                .displayName(
                                                        extension)
                                        + " could not be "
                                        + "opened");
            }
            TrackState track = tracks.get(stream);
            byte[] data = FfmpegLegacy
                    .nativeDemuxPacketData(handle);
            if (track == null || data == null
                    || data.length == 0) {
                continue;
            }
            long ptsUs = FfmpegLegacy
                    .nativeDemuxPacketPtsUs(handle);
            if (ptsUs < 0) {
                long duration = FfmpegLegacy
                        .nativeDemuxPacketDurationUs(handle);
                ptsUs = track.lastPtsUs >= 0
                        ? track.lastPtsUs
                                + Math.max(duration, 0)
                        : 0;
            }
            track.lastPtsUs = ptsUs;
            if (firstPtsUs < 0) firstPtsUs = ptsUs;
            byte[] sample = convertSample(track, data);
            ParsableByteArray parsable =
                    new ParsableByteArray(sample);
            track.output.sampleData(parsable, sample.length);
            int flags = (FfmpegLegacy
                    .nativeDemuxPacketKeyFrame(handle)
                    || track.type != C.TRACK_TYPE_VIDEO)
                    ? C.BUFFER_FLAG_KEY_FRAME : 0;
            track.output.sampleMetadata(
                    ptsUs, flags, sample.length, 0, null);
            packets++;
            bytes += sample.length;
            if (ptsUs - firstPtsUs >= 3_000_000L) break;
        }
        return RESULT_CONTINUE;
    }

    private void openDemuxer(ExtractorInput input)
            throws IOException {
        uri = uriSupplier != null ? uriSupplier.get() : null;
        if (uri == null) {
            throw ParserException
                    .createForUnsupportedContainerFeature(
                            "WiStreamDemuxFormat: no file "
                                    + "to open");
        }
        long known = knownSizeBytes.getAsLong();
        if (known > 0) totalSize = known;
        ioError = null;
        handle = FfmpegLegacy.nativeDemuxOpen(io);
        if (handle == 0) {
            if (ioError != null) {
                throw new IOException(
                        "WiStreamDemuxIO: could not read this "
                                + "file from the server",
                        ioError);
            }
            throw ParserException
                    .createForUnsupportedContainerFeature(
                            "WiStreamDemuxFormat: "
                                    + MediaContainers.INSTANCE
                                            .displayName(
                                                    extension)
                                    + " could not be opened");
        }
        sendTracks();
        if (pendingSeekUs > 0) {
            long target = pendingSeekUs;
            pendingSeekUs = -1;
            if (!FfmpegLegacy.nativeDemuxSeek(handle, target)) {
                // Seek unsupported in this container: play
                // from the start rather than failing.
                FfmpegLegacy.nativeDemuxSeek(handle, 0);
            }
        } else {
            pendingSeekUs = -1;
        }
    }

    private void sendTracks() throws IOException {
        int count = FfmpegLegacy.nativeDemuxStreamCount(handle);
        boolean firstVideo = true;
        boolean firstAudio = true;
        for (int stream = 0; stream < count; stream++) {
            int nativeType = FfmpegLegacy
                    .nativeDemuxStreamType(handle, stream);
            String codec = FfmpegLegacy
                    .nativeDemuxCodecName(handle, stream);
            if (codec == null) continue;
            codec = codec.toLowerCase();
            int type;
            String mime;
            if (nativeType == 1) {
                if (FfmpegLegacy.nativeDemuxAttachedPic(
                        handle, stream)) {
                    continue;
                }
                type = C.TRACK_TYPE_VIDEO;
                mime = videoMimeForCodec(codec);
            } else if (nativeType == 2) {
                type = C.TRACK_TYPE_AUDIO;
                mime = audioMimeForCodec(codec);
            } else if (nativeType == 3) {
                type = C.TRACK_TYPE_TEXT;
                mime = textMimeForCodec(codec);
                if (mime == null) continue;
            } else {
                continue;
            }
            byte[] extradata = FfmpegLegacy
                    .nativeDemuxExtradata(handle, stream);
            Format.Builder builder = new Format.Builder()
                    .setId(Integer.toString(stream))
                    .setSampleMimeType(mime)
                    .setCodecs(codecsString(
                            handle, stream, codec));
            int bitrate = FfmpegLegacy
                    .nativeDemuxBitrate(handle, stream);
            if (bitrate > 0) builder.setAverageBitrate(bitrate);
            String language = FfmpegLegacy
                    .nativeDemuxLanguage(handle, stream);
            if (language != null
                    && !language.equals("und")
                    && !language.equals("unknown")) {
                builder.setLanguage(language);
            }
            String title = FfmpegLegacy
                    .nativeDemuxTitle(handle, stream);
            if (title != null && !title.isEmpty()) {
                builder.setLabel(title);
            }
            int nalLengthSize = 0;
            if (type == C.TRACK_TYPE_VIDEO) {
                int width = FfmpegLegacy
                        .nativeDemuxWidth(handle, stream);
                int height = FfmpegLegacy
                        .nativeDemuxHeight(handle, stream);
                if (width > 0) builder.setWidth(width);
                if (height > 0) builder.setHeight(height);
                float fps = FfmpegLegacy
                        .nativeDemuxFrameRate(handle, stream);
                if (fps > 0 && fps <= 240) {
                    builder.setFrameRate(fps);
                }
                if (firstVideo) {
                    builder.setSelectionFlags(
                            C.SELECTION_FLAG_DEFAULT);
                    firstVideo = false;
                }
                if (codec.equals("h264")) {
                    nalLengthSize = avcNalLengthSize(extradata);
                    builder.setInitializationData(
                            avcInitializationData(extradata));
                } else if (codec.equals("hevc")) {
                    nalLengthSize = hevcNalLengthSize(extradata);
                    builder.setInitializationData(
                            hevcInitializationData(extradata));
                } else if (extradata != null
                        && extradata.length > 0) {
                    builder.setInitializationData(
                            Collections.singletonList(extradata));
                }
            } else if (type == C.TRACK_TYPE_AUDIO) {
                int channels = FfmpegLegacy
                        .nativeDemuxChannels(handle, stream);
                int sampleRate = FfmpegLegacy
                        .nativeDemuxSampleRate(handle, stream);
                if (channels > 0) {
                    builder.setChannelCount(channels);
                }
                if (sampleRate > 0) {
                    builder.setSampleRate(sampleRate);
                }
                if (firstAudio) {
                    builder.setSelectionFlags(
                            C.SELECTION_FLAG_DEFAULT);
                    firstAudio = false;
                }
                if (codec.equals("opus")) {
                    builder.setInitializationData(
                            opusInitializationData(extradata));
                } else if (codec.equals("vorbis")) {
                    builder.setInitializationData(
                            xiphInitializationData(extradata));
                } else if (mime.equals("audio/raw")) {
                    builder.setPcmEncoding(
                            pcmEncodingForCodec(codec));
                } else if (extradata != null
                        && extradata.length > 0) {
                    builder.setInitializationData(
                            Collections.singletonList(extradata));
                }
            } else if (extradata != null
                    && extradata.length > 0) {
                builder.setInitializationData(
                        Collections.singletonList(extradata));
            }
            TrackOutput trackOutput =
                    output.track(stream, type);
            trackOutput.format(builder.build());
            tracks.put(stream, new TrackState(
                    trackOutput, type, codec, nalLengthSize));
        }
        if (tracks.isEmpty()) {
            throw ParserException
                    .createForMalformedContainer(
                            "WiStreamDemuxFormat: "
                                    + MediaContainers.INSTANCE
                                            .displayName(
                                                    extension)
                                    + " has no playable "
                                    + "video or audio track",
                            null);
        }
        output.endTracks();
        final long durationUs = FfmpegLegacy
                .nativeDemuxDurationUs(handle);
        if (durationUs > 0) {
            output.seekMap(new SeekMap() {
                @Override
                public boolean isSeekable() {
                    return true;
                }

                @Override
                public long getDurationUs() {
                    return durationUs;
                }

                @Override
                public SeekPoints getSeekPoints(long timeUs) {
                    // Byte position is always 0: the demuxer
                    // seeks by time through its own AVIO
                    // source, not through the loader input.
                    return new SeekPoints(
                            new SeekPoint(timeUs, 0));
                }
            });
        } else {
            output.seekMap(
                    new SeekMap.Unseekable(C.TIME_UNSET));
        }
    }

    @Override
    public void seek(long position, long timeUs) {
        endOfInput = false;
        for (TrackState track : tracks.values()) {
            track.lastPtsUs = -1;
        }
        if (handle == 0) {
            // Resume position arrives before first read.
            pendingSeekUs = timeUs;
            return;
        }
        ioError = null;
        if (!FfmpegLegacy.nativeDemuxSeek(handle, timeUs)
                && timeUs > 0) {
            FfmpegLegacy.nativeDemuxSeek(handle, 0);
        }
    }

    @Override
    public void release() {
        if (handle != 0) {
            FfmpegLegacy.nativeDemuxClose(handle);
            handle = 0;
        }
        closeDataSource();
    }

    // ---- Sample conversion ----

    private byte[] convertSample(TrackState track, byte[] data) {
        if (track.type == C.TRACK_TYPE_VIDEO
                && track.nalLengthSize > 0) {
            return lengthPrefixedToAnnexB(
                    data, track.nalLengthSize);
        }
        if (track.type == C.TRACK_TYPE_AUDIO
                && track.codecName.equals("aac")) {
            return stripAdtsHeader(data);
        }
        return data;
    }

    private static boolean startsWithAnnexB(byte[] data) {
        return data.length >= 4
                && data[0] == 0 && data[1] == 0
                && ((data[2] == 1)
                        || (data[2] == 0 && data[3] == 1));
    }

    private static byte[] lengthPrefixedToAnnexB(
            byte[] data, int nalLengthSize) {
        if (startsWithAnnexB(data)) return data;
        int offset = 0;
        int total = 0;
        while (offset + nalLengthSize <= data.length) {
            int length = 0;
            for (int i = 0; i < nalLengthSize; i++) {
                length = (length << 8)
                        | (data[offset + i] & 0xFF);
            }
            offset += nalLengthSize;
            if (length < 0 || offset + length > data.length) {
                return data;
            }
            total += 4 + length;
            offset += length;
        }
        if (offset != data.length || total == 0) return data;
        byte[] out = new byte[total];
        int in = 0;
        int outPos = 0;
        while (in + nalLengthSize <= data.length) {
            int length = 0;
            for (int i = 0; i < nalLengthSize; i++) {
                length = (length << 8)
                        | (data[in + i] & 0xFF);
            }
            in += nalLengthSize;
            out[outPos++] = 0;
            out[outPos++] = 0;
            out[outPos++] = 0;
            out[outPos++] = 1;
            System.arraycopy(data, in, out, outPos, length);
            in += length;
            outPos += length;
        }
        return out;
    }

    private static byte[] stripAdtsHeader(byte[] data) {
        if (data.length < 7
                || (data[0] & 0xFF) != 0xFF
                || (data[1] & 0xF6) != 0xF0) {
            return data;
        }
        int headerLength = (data[1] & 0x01) == 0 ? 9 : 7;
        if (data.length <= headerLength) return data;
        byte[] out = new byte[data.length - headerLength];
        System.arraycopy(data, headerLength, out, 0,
                out.length);
        return out;
    }

    // ---- Initialization data ----

    private static int avcNalLengthSize(
            @Nullable byte[] extradata) {
        if (extradata == null || extradata.length < 7
                || extradata[0] != 1
                || startsWithAnnexB(extradata)) {
            return 0;
        }
        return (extradata[4] & 0x03) + 1;
    }

    private static List<byte[]> avcInitializationData(
            @Nullable byte[] extradata) {
        if (extradata == null || extradata.length == 0) {
            return Collections.emptyList();
        }
        if (avcNalLengthSize(extradata) == 0) {
            return Collections.singletonList(extradata);
        }
        List<byte[]> out = new ArrayList<>();
        int offset = 5;
        int spsCount = extradata[offset++] & 0x1F;
        for (int i = 0; i < spsCount; i++) {
            if (offset + 2 > extradata.length) return out;
            int length = ((extradata[offset] & 0xFF) << 8)
                    | (extradata[offset + 1] & 0xFF);
            offset += 2;
            if (offset + length > extradata.length) return out;
            byte[] sps = new byte[length];
            System.arraycopy(extradata, offset, sps, 0, length);
            out.add(sps);
            offset += length;
        }
        if (offset >= extradata.length) return out;
        int ppsCount = extradata[offset++] & 0xFF;
        for (int i = 0; i < ppsCount; i++) {
            if (offset + 2 > extradata.length) return out;
            int length = ((extradata[offset] & 0xFF) << 8)
                    | (extradata[offset + 1] & 0xFF);
            offset += 2;
            if (offset + length > extradata.length) return out;
            byte[] pps = new byte[length];
            System.arraycopy(extradata, offset, pps, 0, length);
            out.add(pps);
            offset += length;
        }
        return out;
    }

    private static int hevcNalLengthSize(
            @Nullable byte[] extradata) {
        if (extradata == null || extradata.length < 23
                || extradata[0] != 1
                || startsWithAnnexB(extradata)) {
            return 0;
        }
        return (extradata[21] & 0x03) + 1;
    }

    private static List<byte[]> hevcInitializationData(
            @Nullable byte[] extradata) {
        if (extradata == null || extradata.length == 0) {
            return Collections.emptyList();
        }
        if (hevcNalLengthSize(extradata) == 0) {
            return Collections.singletonList(extradata);
        }
        List<byte[]> out = new ArrayList<>();
        int offset = 22;
        int arrays = extradata[offset++] & 0xFF;
        for (int a = 0; a < arrays; a++) {
            if (offset + 3 > extradata.length) return out;
            offset++; // array header byte
            int count = ((extradata[offset] & 0xFF) << 8)
                    | (extradata[offset + 1] & 0xFF);
            offset += 2;
            for (int i = 0; i < count; i++) {
                if (offset + 2 > extradata.length) return out;
                int length = ((extradata[offset] & 0xFF) << 8)
                        | (extradata[offset + 1] & 0xFF);
                offset += 2;
                if (offset + length > extradata.length) {
                    return out;
                }
                byte[] nal = new byte[length];
                System.arraycopy(extradata, offset, nal, 0,
                        length);
                out.add(nal);
                offset += length;
            }
        }
        return out;
    }

    private static List<byte[]> opusInitializationData(
            @Nullable byte[] extradata) {
        if (extradata == null || extradata.length == 0) {
            return Collections.emptyList();
        }
        // Media3/MediaCodec Opus expects OpusHead, codec
        // delay (ns) and seek pre-roll (ns) as three
        // initialization data entries.
        long preSkipSamples = extradata.length >= 12
                ? (extradata[10] & 0xFF)
                        | ((extradata[11] & 0xFF) << 8)
                : 0;
        long delayNs = preSkipSamples * 1_000_000_000L / 48_000L;
        List<byte[]> out = new ArrayList<>();
        out.add(extradata);
        out.add(littleEndian64(delayNs));
        out.add(littleEndian64(80_000_000L));
        return out;
    }

    private static byte[] littleEndian64(long value) {
        byte[] out = new byte[8];
        for (int i = 0; i < 8; i++) {
            out[i] = (byte) (value >> (8 * i));
        }
        return out;
    }

    /** Xiph-laced header pack (Vorbis/Theora style). */
    private static List<byte[]> xiphInitializationData(
            @Nullable byte[] extradata) {
        if (extradata == null || extradata.length == 0) {
            return Collections.emptyList();
        }
        if (extradata[0] != 2) {
            return Collections.singletonList(extradata);
        }
        int offset = 1;
        int[] sizes = new int[2];
        for (int i = 0; i < 2; i++) {
            int size = 0;
            while (offset < extradata.length) {
                int part = extradata[offset++] & 0xFF;
                size += part;
                if (part < 255) break;
            }
            sizes[i] = size;
        }
        List<byte[]> out = new ArrayList<>();
        for (int size : sizes) {
            if (offset + size > extradata.length) {
                return Collections.singletonList(extradata);
            }
            byte[] header = new byte[size];
            System.arraycopy(extradata, offset, header, 0,
                    size);
            out.add(header);
            offset += size;
        }
        byte[] setup = new byte[extradata.length - offset];
        System.arraycopy(extradata, offset, setup, 0,
                setup.length);
        out.add(setup);
        return out;
    }

    private static int pcmEncodingForCodec(String codec) {
        switch (codec) {
            case "pcm_u8":
            case "pcm_s8":
                return C.ENCODING_PCM_8BIT;
            case "pcm_s32le":
                return C.ENCODING_PCM_32BIT;
            case "pcm_f32le":
                return C.ENCODING_PCM_FLOAT;
            default:
                return C.ENCODING_PCM_16BIT;
        }
    }

    /**
     * Codec string for capability routing: modern codecs
     * carry their profile (avc1.6e..., hvc1.2...,
     * vp09.02..., av01.1...) so the hardware check can
     * reject Hi10P/4:2:2/Main10-class profiles up front
     * and start FFmpeg directly instead of failing first.
     */
    private static String codecsString(
            long handle, int stream, String codec) {
        int profile = FfmpegLegacy
                .nativeDemuxProfile(handle, stream);
        if (profile < 0) return codec;
        switch (codec) {
            case "h264":
                return String.format(
                        "avc1.%02x0000", profile & 0xFF);
            case "hevc":
                return "hvc1." + profile;
            case "vp9":
                return String.format("vp09.%02d", profile);
            case "vp8":
                return String.format("vp08.%02d", profile);
            case "av1":
                return "av01." + profile;
            default:
                return codec;
        }
    }

    // ---- Codec -> MIME table ----

    static String videoMimeForCodec(String codec) {
        switch (codec) {
            case "h264":
                return "video/avc";
            case "hevc":
                return "video/hevc";
            case "av1":
                return "video/av01";
            case "vp9":
                return "video/x-vnd.on2.vp9";
            case "vp8":
                return "video/x-vnd.on2.vp8";
            case "mpeg4":
            case "divx":
            case "msmpeg4v1":
            case "msmpeg4v2":
            case "msmpeg4v3":
                return "video/mp4v-es";
            case "h263":
                return "video/3gpp";
            case "h261":
                return "video/h261";
            case "mpeg1video":
            case "mpeg2video":
                return "video/mpeg2";
            case "vc1":
                return "video/vc1";
            case "wmv1":
                return "video/x-ms-wmv1";
            case "wmv2":
                return "video/x-ms-wmv2";
            case "wmv3":
                return "video/x-ms-wmv";
            case "flv":
                return "video/x-flv";
            case "mjpeg":
                return "video/mjpeg";
            case "rv10":
            case "rv20":
            case "rv30":
            case "rv40":
                return "video/vnd.rn-realvideo";
            case "theora":
                return "video/theora";
            case "vp6":
            case "vp6a":
            case "vp6f":
                return "video/x-vp6";
            case "svq1":
            case "svq3":
                return "video/x-svq";
            case "cinepak":
                return "video/cinepak";
            case "prores":
                return "video/prores";
            case "dnxhd":
                return "video/dnxhd";
            case "dvvideo":
                return "video/dv";
            case "jpeg2000":
                return "video/jpeg2000";
            default:
                return "video/x-ffmpeg-" + codec;
        }
    }

    static String audioMimeForCodec(String codec) {
        switch (codec) {
            case "aac":
                return "audio/mp4a-latm";
            case "mp3":
            case "mp2":
                return "audio/mpeg";
            case "ac3":
                return "audio/ac3";
            case "eac3":
                return "audio/eac3";
            case "dts":
                return "audio/vnd.dts";
            case "vorbis":
                return "audio/vorbis";
            case "opus":
                return "audio/opus";
            case "flac":
                return "audio/flac";
            case "wmav1":
            case "wmav2":
            case "wmapro":
                return "audio/x-ms-wma";
            case "cook":
            case "ra_144":
            case "ra_288":
            case "sipr":
                return "audio/vnd.rn-realaudio";
            case "atrac3":
            case "atrac3p":
                return "audio/atrac";
            case "amr_nb":
                return "audio/3gpp";
            case "amr_wb":
                return "audio/amr-wb";
            case "truehd":
                return "audio/true-hd";
            case "mlp":
                return "audio/x-ffmpeg-mlp";
            case "alac":
                return "audio/alac";
            case "ape":
                return "audio/x-ape";
            case "wavpack":
                return "audio/x-wavpack";
            case "tta":
                return "audio/x-tta";
            case "gsm":
                return "audio/gsm";
            case "qcelp":
                return "audio/qcelp";
            case "evrc":
                return "audio/evrc";
            case "speex":
                return "audio/speex";
            case "pcm_s16le":
            case "pcm_u8":
            case "pcm_s8":
            case "pcm_s32le":
            case "pcm_f32le":
                return "audio/raw";
            default:
                if (codec.startsWith("pcm_")
                        || codec.startsWith("adpcm_")) {
                    return "audio/x-ffmpeg-" + codec;
                }
                return "audio/x-ffmpeg-" + codec;
        }
    }

    @Nullable
    static String textMimeForCodec(String codec) {
        switch (codec) {
            case "subrip":
                return "application/x-subrip";
            case "ass":
            case "ssa":
                return "text/x-ssa";
            case "webvtt":
                return "text/vtt";
            case "dvd_subtitle":
                // Bitmap subtitles render through Media3's
                // built-in VobSub/PGS/DVB subtitle decoders;
                // no FFmpeg subtitle decoder is bundled.
                return "application/vobsub";
            case "hdmv_pgs_subtitle":
                return "application/pgs";
            case "dvb_subtitle":
                return "application/dvb";
            case "mov_text":
                return "application/x-quicktime-tx3g";
            default:
                return null;
        }
    }
}
