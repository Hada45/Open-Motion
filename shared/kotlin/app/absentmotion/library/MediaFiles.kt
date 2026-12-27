package app.absentmotion.library

object MediaFiles {
    val videos = mapOf(
        "mp4" to "video/mp4", "m4v" to "video/mp4", "f4v" to "video/mp4", "mov" to "video/quicktime", "webm" to "video/webm", "mkv" to "video/x-matroska",
        "avi" to "video/x-msvideo", "wmv" to "video/x-ms-wmv", "asf" to "video/x-ms-asf", "3gp" to "video/3gpp", "3g2" to "video/3gpp2",
        "ts" to "video/mp2t", "mts" to "video/mp2t", "m2ts" to "video/mp2t", "flv" to "video/x-flv", "mxf" to "video/mxf", "dv" to "video/x-dv", "dif" to "video/x-dv",
        "mpg" to "video/mpeg", "mpeg" to "video/mpeg", "m2p" to "video/mpeg", "vob" to "video/mpeg", "m1v" to "video/mpeg", "m2v" to "video/mpeg",
        "h264" to "video/h264", "264" to "video/h264", "h265" to "video/h265", "265" to "video/h265", "hevc" to "video/h265",
    )

    val sounds = mapOf(
        "mp3" to "audio/mpeg", "mp2" to "audio/mpeg", "wav" to "audio/wav", "m4a" to "audio/mp4", "m4b" to "audio/mp4", "aac" to "audio/mp4", "ogg" to "audio/ogg", "oga" to "audio/ogg", "opus" to "audio/ogg",
        "flac" to "audio/flac", "wma" to "audio/x-ms-wma", "aif" to "audio/aiff", "aiff" to "audio/aiff", "aifc" to "audio/aiff", "caf" to "audio/x-caf", "amr" to "audio/amr",
        "mka" to "audio/x-matroska", "weba" to "audio/webm", "ac3" to "audio/ac3", "eac3" to "audio/eac3", "dts" to "audio/vnd.dts", "thd" to "audio/vnd.dolby.mlp", "mlp" to "audio/vnd.dolby.mlp",
        "au" to "audio/basic", "snd" to "audio/basic", "w64" to "audio/x-w64", "wv" to "audio/x-wavpack", "tta" to "audio/x-tta",
    )

    val galleryVideos = videos.keys - "ts"

    fun mime(name: String): String? = name.substringAfterLast('.', "").lowercase().let { videos[it] ?: sounds[it] }
}
