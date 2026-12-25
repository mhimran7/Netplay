# WiStream release size rules (v0.7.111, R8 minify +
# shrinkResources on). Library consumer rules ship with
# Media3 / Firebase / Credential Manager / Compose and are
# applied automatically; only app-specific reflection/JNI
# surfaces are kept here. Nothing blanket-kept.

# JNI: native lib binds by exact class + method name
# (Java_com_wistream_app_player_legacy_FfmpegLegacy_*).
-keep class com.wistream.app.player.legacy.FfmpegLegacy {
    native <methods>;
}
# Demuxer AVIO callback: native code looks up readAt/size
# by exact name on the DemuxIo implementation.
-keep interface com.wistream.app.player.legacy.FfmpegLegacy$DemuxIo {
    *;
}
-keep class com.wistream.app.player.legacy.FfmpegDemuxExtractor {
    *;
}
-keep class com.wistream.app.player.legacy.FfmpegDemuxExtractor$* {
    *;
}

# Persisted enum names: DB/settings/cloud backup store
# enum .name and read back with valueOf(), so constant
# names must survive obfuscation.
-keep enum com.wistream.app.** { *; }
