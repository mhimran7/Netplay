cmake_minimum_required(VERSION 3.22.1)
project(wistream_legacy)

# Minimal static FFmpeg (libavformat selected demuxers +
# libavcodec fallback decoders + libswscale + libswresample
# + libavutil) built by tools/build_ffmpeg_legacy.sh
# in CI into cpp/ffmpeg/<abi>/{include,lib}. Fail early with a
# clear message instead of a linker error.
set(FF ${CMAKE_CURRENT_SOURCE_DIR}/ffmpeg/${ANDROID_ABI})
foreach(L avformat avcodec swscale swresample avutil)
  if(NOT EXISTS "${FF}/lib/lib${L}.a")
    message(FATAL_ERROR
      "Minimal FFmpeg for ${ANDROID_ABI} missing at ${FF}/lib/lib${L}.a. "
      "Run tools/build_ffmpeg_legacy.sh (CI does this before Gradle).")
  endif()
endforeach()

add_library(wistream_legacy SHARED legacy_ffmpeg.c)
target_compile_options(wistream_legacy PRIVATE -O3 -ffunction-sections -fdata-sections)
target_include_directories(wistream_legacy PRIVATE ${FF}/include)
target_link_libraries(wistream_legacy PRIVATE
    ${FF}/lib/libavformat.a
    ${FF}/lib/libavcodec.a
    ${FF}/lib/libswresample.a
    ${FF}/lib/libswscale.a
    ${FF}/lib/libavutil.a
    android log m z)
target_link_options(wistream_legacy PRIVATE
    -Wl,--exclude-libs,ALL -Wl,--gc-sections -Wl,-z,max-page-size=16384)
