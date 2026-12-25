package com.wistream.app.data

/**
 * Container routing table (pure, unit tested).
 *
 * Hardware-first is about codecs, not containers: a legacy
 * container opened by the FFmpeg demuxer still sends
 * H.264/HEVC/AV1/VP9 samples to the phone hardware decoder
 * when the phone supports that profile/size, and only
 * codecs/profiles it cannot decode go to the bundled
 * FFmpeg decoder. Containers Media3 opens well (MP4/MKV/WebM/TS...)
 * stay on Media3 first; if its extractor rejects one anyway
 * (misnamed file, odd variant), playback retries once through
 * the FFmpeg demuxer before source fallback. Containers
 * Media3 cannot open, or opens only in a limited subset
 * (RM/RMVB, WMV/ASF, AVI variants, FLV, VOB/MPG, OGV...),
 * go straight to the FFmpeg demuxer so they do not fail
 * first with "container is not supported".
 */
object MediaContainers {

    enum class Route {
        /** Media3 extractor first, FFmpeg demux on failure. */
        MEDIA3_FIRST,

        /** FFmpeg demuxer from the start. */
        FFMPEG_DEMUX
    }

    /** Every video extension the library scans/indexes. */
    val scannedExtensions: Set<String> = setOf(
        // Modern containers (Media3 first).
        "mp4", "m4v", "mkv", "webm", "mov", "ts", "m2ts",
        "mts", "3gp",
        // Legacy / raw containers (FFmpeg demuxer).
        "avi", "divx", "wmv", "asf", "flv", "f4v", "f4p", "mpg",
        "mpeg", "m2v", "vob", "rm", "rmvb", "ogv", "ogm",
        "ogx", "anx", "qt", "3g2", "3gpp", "wtv", "mxf",
        "mod", "tod", "vro", "dv", "mk3d", "nsv", "bik",
        "bk2", "smk", "roq", "gxf", "nut", "ivf", "obu",
        "evo", "m2t", "viv", "vivo", "264", "265", "av1"
    )

    private val ffmpegDemuxExtensions = setOf(
        "avi", "divx", "wmv", "asf", "flv", "f4v", "f4p", "mpg",
        "mpeg", "m2v", "vob", "rm", "rmvb", "ogv", "ogm",
        "ogx", "anx", "qt", "3g2", "3gpp", "wtv", "mxf",
        "mod", "tod", "vro", "dv", "mk3d", "nsv", "bik",
        "bk2", "smk", "roq", "gxf", "nut", "ivf", "obu",
        "evo", "m2t", "viv", "vivo", "264", "265", "av1"
    )

    /** Extension of a file name or path, lower case, no dot. */
    fun extensionOf(nameOrPath: String?): String {
        if (nameOrPath.isNullOrBlank()) return ""
        val clean = nameOrPath.substringBefore('?')
            .substringBefore('#')
        val lastSegment = clean.substringAfterLast('/')
        if (!lastSegment.contains('.')) return ""
        return lastSegment.substringAfterLast('.')
            .lowercase()
            .filter { it.isLetterOrDigit() }
    }

    fun routeForExtension(extension: String?): Route =
        if (extension?.lowercase() in ffmpegDemuxExtensions) {
            Route.FFMPEG_DEMUX
        } else {
            Route.MEDIA3_FIRST
        }

    fun routeForName(nameOrPath: String?): Route =
        routeForExtension(extensionOf(nameOrPath))

    /** Human container name for honest error messages. */
    fun displayName(extension: String?): String =
        when (extension?.lowercase()) {
            "rm", "rmvb" -> "RealMedia (.${extension.lowercase()})"
            "wmv" -> "WMV (.wmv)"
            "asf" -> "ASF (.asf)"
            "avi", "divx" -> "AVI (.${extension.lowercase()})"
            "flv", "f4v" -> "Flash Video (.${extension.lowercase()})"
            "vob", "vro" -> "DVD Video (.${extension.lowercase()})"
            "mpg", "mpeg", "m2v", "mod", "tod" ->
                "MPEG Program Stream (.${extension.lowercase()})"
            "ogv", "ogm" -> "Ogg Video (.${extension.lowercase()})"
            "mov", "qt" -> "QuickTime (.${extension.lowercase()})"
            "ts", "m2ts", "mts" ->
                "MPEG Transport Stream (.${extension.lowercase()})"
            "mkv" -> "Matroska (.mkv)"
            "webm" -> "WebM (.webm)"
            "mp4", "m4v", "3gp", "3g2" ->
                "MP4 (.${extension.lowercase()})"
            "wtv" -> "Windows TV (.wtv)"
            "mxf" -> "MXF (.mxf)"
            "dv" -> "DV (.dv)"
            "mk3d" -> "Matroska 3D (.mk3d)"
            "nsv" -> "Nullsoft Video (.nsv)"
            "bik", "bk2" -> "Bink Video (.${extension.lowercase()})"
            "smk" -> "Smacker Video (.smk)"
            "ivf", "obu", "av1" ->
                "Raw AV1/VP9 stream (.${extension.lowercase()})"
            "264" -> "Raw H.264 stream (.264)"
            "265" -> "Raw HEVC stream (.265)"
            null, "" -> "this file"
            else -> ".${extension.lowercase()} file"
        }
}
