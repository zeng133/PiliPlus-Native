package com.zeng133.piliplus.nativeapp.model

data class VideoDetail(
    val aid: Long,
    val bvid: String,
    val title: String,
    val cover: String,
    val description: String,
    val durationSeconds: Int,
    val ownerName: String,
    val ownerFace: String,
    val ownerMid: Long,
    val viewCount: Long,
    val danmakuCount: Long,
    val likeCount: Long,
    val coinCount: Long,
    val favoriteCount: Long,
    val shareCount: Long,
    val publishTime: Long,
    val pages: List<VideoPage>,
)

data class VideoPage(
    val page: Int,
    val cid: Long,
    val title: String,
    val durationSeconds: Int,
    val width: Int,
    val height: Int,
)

data class PlayQuality(
    val id: Int,
    val description: String,
    val format: String,
    val codecs: List<String>,
)

data class PlayStream(
    val quality: Int,
    val durationSeconds: Int,
    val videoStreams: List<MediaStream>,
    val audioStreams: List<MediaStream>,
    val acceptedQualities: List<PlayQuality>,
    val acceptQualityIds: List<Int> = emptyList(),
    val legacyStreams: List<MediaStream> = emptyList(),
)

data class MediaStream(
    val id: Int,
    val url: String,
    val backupUrls: List<String>,
    val mimeType: String,
    val codecs: String,
    val width: Int,
    val height: Int,
    val bandwidth: Long,
    val initializationRange: String = "",
    val indexRange: String = "",
    /** DURL segment length in milliseconds, as returned by /x/player/wbi/playurl. */
    val durationMs: Long = 0L,
)

data class VideoComment(
    val id: Long,
    val username: String,
    val avatar: String,
    val message: String,
    val likeCount: Long,
    val replyCount: Long,
    val publishTime: Long,
)
