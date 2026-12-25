package com.wistream.app

import com.wistream.app.data.FilenameParser
import com.wistream.app.data.MediaContainers
import com.wistream.app.player.LegacyDecoderPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContainerRoutingTest {

    @Test
    fun legacyContainersGoStraightToFfmpegDemux() {
        for (ext in listOf(
            "rm", "rmvb", "wmv", "asf", "avi", "divx",
            "flv", "f4v", "mpg", "mpeg", "m2v", "vob",
            "ogv", "ogm", "ogx", "qt", "3g2", "wtv",
            "mxf", "mod", "tod", "vro", "dv", "mk3d",
            "nsv", "bik", "bk2", "smk", "roq", "gxf",
            "nut", "ivf", "obu", "evo", "m2t", "264",
            "265", "av1"
        )) {
            assertEquals(
                ext,
                MediaContainers.Route.FFMPEG_DEMUX,
                MediaContainers.routeForExtension(ext)
            )
            assertTrue(
                ext,
                FilenameParser.isVideo("movie.$ext")
            )
        }
    }

    @Test
    fun modernContainersStayMedia3First() {
        for (ext in listOf(
            "mp4", "m4v", "mkv", "webm", "mov", "ts",
            "m2ts", "mts", "3gp"
        )) {
            assertEquals(
                ext,
                MediaContainers.Route.MEDIA3_FIRST,
                MediaContainers.routeForExtension(ext)
            )
            assertTrue(
                ext,
                FilenameParser.isVideo("movie.$ext")
            )
        }
    }

    @Test
    fun routingByNameHandlesCaseQueryAndPaths() {
        assertEquals(
            MediaContainers.Route.FFMPEG_DEMUX,
            MediaContainers.routeForName(
                "/Movies/Old Film.RMVB"
            )
        )
        assertEquals(
            MediaContainers.Route.FFMPEG_DEMUX,
            MediaContainers.routeForName(
                "https://example.com/a/b.wmv?token=x"
            )
        )
        assertEquals(
            MediaContainers.Route.MEDIA3_FIRST,
            MediaContainers.routeForName("movie.mkv")
        )
        assertEquals(
            "",
            MediaContainers.extensionOf("no-extension")
        )
        assertEquals(
            "RealMedia (.rmvb)",
            MediaContainers.displayName("rmvb")
        )
        assertEquals(
            "WMV (.wmv)",
            MediaContainers.displayName("wmv")
        )
    }

    @Test
    fun scannedExtensionsMatchRoutingTable() {
        assertEquals(
            MediaContainers.scannedExtensions,
            FilenameParser.videoExtensions
        )
        // Every scanned extension has a route; nothing
        // scanned is unplayable-by-routing.
        for (ext in MediaContainers.scannedExtensions) {
            MediaContainers.routeForExtension(ext)
        }
    }

    @Test
    fun normalAudioMayUseFfmpegWhenPhoneCannot() {
        assertTrue(
            LegacyDecoderPolicy.allowSoftwareAudioFallback(
                "audio/x-ms-wma", "wmav2"
            )
        )
        assertTrue(
            LegacyDecoderPolicy.allowSoftwareAudioFallback(
                "audio/vnd.rn-realaudio", "cook"
            )
        )
        assertTrue(
            LegacyDecoderPolicy.allowSoftwareAudioFallback(
                "audio/ac3", "ac3"
            )
        )
        assertTrue(
            LegacyDecoderPolicy.allowSoftwareAudioFallback(
                "audio/vnd.dts", "dts"
            )
        )
        // Eligible only if the phone decoder rejects the
        // codec/channel/rate; renderer prefers the phone.
        assertTrue(
            LegacyDecoderPolicy.allowSoftwareAudioFallback(
                "audio/true-hd", "truehd"
            )
        )
        assertTrue(
            LegacyDecoderPolicy.allowSoftwareAudioFallback(
                "audio/alac", "alac"
            )
        )
        assertTrue(
            LegacyDecoderPolicy.allowSoftwareAudioFallback(
                "audio/mp4a-latm", "aac"
            )
        )
        assertTrue(
            LegacyDecoderPolicy.allowSoftwareAudioFallback(
                "audio/opus", "opus"
            )
        )
        assertFalse(
            LegacyDecoderPolicy.allowSoftwareAudioFallback(
                "audio/x-unknown", "unknowncodec"
            )
        )
    }

    @Test
    fun normalVideoMimesMayUseSoftwareFallback() {
        for (mime in listOf(
            "video/x-ms-wmv1", "video/x-ms-wmv2",
            "video/h261", "video/x-vp6", "video/x-svq",
            "video/cinepak", "video/vnd.rn-realvideo",
            "video/avc", "video/hevc", "video/av01",
            "video/x-vnd.on2.vp9", "video/prores",
            "video/dnxhd", "video/x-ffmpeg-ffv1"
        )) {
            assertTrue(
                mime,
                LegacyDecoderPolicy
                    .allowSoftwareFallback(mime)
            )
        }
        assertFalse(
            LegacyDecoderPolicy
                .allowSoftwareFallback("video/dolby-vision")
        )
    }
}
