#!/usr/bin/env bash
# Build the smallest FFmpeg that opens containers Media3
# cannot and decodes normal files the phone cannot:
# libavformat (selected demuxers) + libavcodec (selected
# fallback video/audio decoders) +
# libswscale + libswresample + libavutil. No avfilter /
# network / protocols / programs: the demuxer reads through
# a custom AVIO callback into the app DataSource, and
# modern codecs stay on the phone hardware decoder.
# Output: app/src/main/cpp/ffmpeg/<abi>/{include,lib}
# Requires: curl, tar, make, nasm (optional), Android NDK.
set -euo pipefail

FF_VERSION=${FF_VERSION:-7.1.1}
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
WORK="$ROOT/.ffmpeg-legacy-build"
SRC="$WORK/ffmpeg-$FF_VERSION"

# ---- locate NDK ----
if [ -z "${ANDROID_NDK_HOME:-}" ]; then
  SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-/usr/local/lib/android/sdk}}"
  if [ -d "$SDK/ndk" ]; then
    ANDROID_NDK_HOME="$(ls -d "$SDK"/ndk/* | sort -V | tail -1)"
  fi
fi
[ -d "${ANDROID_NDK_HOME:-/nonexistent}" ] || {
  echo "NDK not found. Install it via sdkmanager (build.yml does)."
  exit 1
}
HOST=linux-x86_64
[ "$(uname -s)" = "Darwin" ] && HOST=darwin-x86_64
TC="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$HOST"
echo "Using NDK: $ANDROID_NDK_HOME"

mkdir -p "$WORK"
if [ ! -d "$SRC" ]; then
  cd "$WORK"
  curl -fL -o ffmpeg.tar.xz \
    "https://ffmpeg.org/releases/ffmpeg-$FF_VERSION.tar.xz"
  tar xf ffmpeg.tar.xz
fi

# Normal-file FFmpeg fallback decoders (v1.0.3): the
# phone hardware decoder always plays first; these are
# only for files/profiles the phone cannot decode
# (Hi10P / 4:2:2 / 4:4:4 H.264, HEVC/VP9/AV1 profile
# failures at normal resolutions, ProRes/DNxHD/CineForm,
# lossless and old codecs, TrueHD/MLP/DTS/ALAC class
# audio...). Dolby Vision profile handling and heavy
# software targets (8K120 class) are deliberately NOT
# included. Both ABIs, gc-sections keeps unused code out.
VIDEO_DECODERS="h264,hevc,vp8,vp9,av1,prores,dnxhd,cfhd,jpeg2000,huffyuv,ffv1,lagarith,utvideo,magicyuv,dirac,snow,mpeg4,h263,h261,mpeg1video,mpeg2video,mpegvideo,vc1,wmv1,wmv2,wmv3,flv,mjpeg,mjpegb,rv10,rv20,rv30,rv40,theora,vp6,vp6a,vp6f,vp7,svq1,svq3,msmpeg4v1,msmpeg4v2,msmpeg4,cinepak,indeo2,indeo3,indeo4,indeo5,qtrle,rpza,msrle,msvideo1,vcr1,cljr,8bps,qpeg,sp5x,fraps,camtasia,tscc2,dvvideo,aic,amv,binkvideo,smackvid,kmvc,roqvideo,dxa,flic,gif,webp,png,jpegls,v210,rawvideo,mss1,mss2,cyuv"
AUDIO_DECODERS="aac,mp3,mp2,mp1,ac3,eac3,dca,truehd,mlp,vorbis,opus,flac,alac,ape,wavpack,tta,dsd_lsbf,dsd_msbf,dsd_lsbf_planar,dsd_msbf_planar,wmav1,wmav2,wmapro,wmalossless,wmavoice,real_144,real_288,cook,sipr,ralf,atrac1,atrac3,atrac3plus,atrac9,amrnb,amrwb,gsm,gsm_ms,qcelp,evrc,speex,binkaudio_dct,binkaudio_rdft,mpc7,mpc8,tak,shorten,nellymoser,qdm2,qdmc,truespeech,mace3,mace6,ilbc,xma1,xma2,on2avc,dss_sp,sol_dpcm,adpcm_ima_wav,adpcm_ms,adpcm_ima_qt,adpcm_swf,adpcm_yamaha,adpcm_xa,adpcm_ima_amv,adpcm_ima_apc,g722,g726,g726le,pcm_s16le,pcm_s16be,pcm_s24le,pcm_s24be,pcm_s32le,pcm_s32be,pcm_u8,pcm_s8,pcm_f32le,pcm_f64le,pcm_alaw,pcm_mulaw,pcm_dvd,pcm_bluray,pcm_s24daud,pcm_lxf,pcm_vidc"
DECODERS="$VIDEO_DECODERS,$AUDIO_DECODERS"
PARSERS="mpeg4video,h263,h261,mpegvideo,vc1,h264,hevc,vp8,vp9,av1,mjpeg,aac,aac_latm,ac3,dca,mpegaudio,vorbis,opus,flac,cook,rv30,rv40,sipr,dirac,dnxhd,gsm,g729,mlp,png,tak,webp,xma,dvdsub,dvbsub"
# Containers Media3 cannot open (or only in a limited
# subset), plus raw/normal variants for the misnamed-file
# fallback. Modern MP4/MKV/WebM/TS stay Media3-first in
# the app; mov/matroska/mpegts here only serve that retry.
DEMUXERS="mov,matroska,avi,asf,flv,rm,ogg,mpeg,mpegts,mxf,wtv,dv,gxf,nut,ivf,mpjpeg,aac,ac3,aiff,amr,ape,au,av1,bink,caf,dirac,dnxhd,dsf,dts,eac3,flac,gif,gsm,h261,h263,h264,hevc,iff,ilbc,loas,m4v,mlp,mp3,nsv,oma,rawvideo,roq,tta,voc,wav,wv,xmv,yuv4mpegpipe,truehd,dtshd,spdif,mpc,mpc8,tak,mmf,qcp,w64,xwma,apng,anm,dxa,flic,film_cpk,ea,idcin,ipmovie,mm,mtv,pva,sol,vmd,wsaud,wsd"

build_abi() {
  ABI="$1"; TRIPLE="$2"; ARCH="$3"; CPU="$4"
  OUT="$ROOT/app/src/main/cpp/ffmpeg/$ABI"
  if [ -f "$OUT/lib/libavcodec.a" ] && [ -f "$OUT/lib/libavformat.a" ] \
      && [ -f "$OUT/lib/libswscale.a" ] \
      && [ -f "$OUT/lib/libswresample.a" ] \
      && [ -f "$OUT/lib/libavutil.a" ]; then
    echo "FFmpeg fallback $ABI already built, skipping."
    return
  fi
  echo "Building FFmpeg fallback for $ABI ..."
  BUILD="$WORK/build-$ABI"
  rm -rf "$BUILD"; mkdir -p "$BUILD"
  cd "$BUILD"
  "$SRC/configure" \
    --prefix="$OUT" \
    --target-os=android \
    --arch="$ARCH" --cpu="$CPU" \
    --enable-cross-compile \
    --cross-prefix="$TC/bin/$TRIPLE-" \
    --cc="$TC/bin/${TRIPLE}26-clang" \
    --cxx="$TC/bin/${TRIPLE}26-clang++" \
    --ar="$TC/bin/llvm-ar" \
    --ranlib="$TC/bin/llvm-ranlib" \
    --strip="$TC/bin/llvm-strip" \
    --nm="$TC/bin/llvm-nm" \
    --disable-everything \
    --disable-programs --disable-doc \
    --disable-avdevice --disable-avfilter \
    --disable-network \
    --disable-encoders --disable-muxers \
    --disable-protocols --disable-filters --disable-bsfs \
    --disable-indevs --disable-outdevs \
    --enable-avformat --enable-avcodec \
    --enable-swscale --enable-swresample \
    --enable-decoder="$DECODERS" \
    --enable-parser="$PARSERS" \
    --enable-demuxer="$DEMUXERS" \
    --enable-static --disable-shared \
    --disable-debug \
    --extra-cflags="-O3 -fPIC -ffunction-sections -fdata-sections" \
    --extra-ldflags="-Wl,-z,max-page-size=16384"
  make -j"$(nproc 2>/dev/null || echo 4)"
  make install
  echo "FFmpeg fallback $ABI done:"
  ls -lh "$OUT/lib/"*.a
}

build_abi arm64-v8a aarch64-linux-android aarch64 armv8-a
build_abi armeabi-v7a armv7a-linux-androideabi arm armv7-a
echo "Minimal FFmpeg fallback build complete."
