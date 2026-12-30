package com.zeng133.piliplus.nativeapp.model

data class VideoDescriptionSegment(
    val type: Int,
    val rawText: String,
    val bizId: Long = 0L,
)

data class VideoUgcSeason(
    val id: Long,
    val title: String,
    val cover: String,
    val mid: Long,
    val sections: List<VideoUgcSeasonSection>,
)

data class VideoUgcSeasonSection(
    val id: Long,
    val title: String,
    val type: Int,
    val episodes: List<VideoSeasonEpisode>,
)

data class VideoSeasonEpisode(
    val id: Long,
    val aid: Long,
    val cid: Long,
    val title: String,
    val bvid: String,
    val cover: String,
    val durationSeconds: Int,
    val viewCount: Long,
    val danmakuCount: Long,
    val badge: String = "",
    val pages: List<VideoPage> = emptyList(),
)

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
    val replyCount: Long = 0L,
    val videoCount: Int = 1,
    val copyright: Int = 1,
    val isSteinGate: Boolean = false,
    val isUpowerExclusive: Boolean = false,
    val noReprint: Boolean = false,
    val descriptionSegments: List<VideoDescriptionSegment> = emptyList(),
    val ugcSeason: VideoUgcSeason? = null,
)

data class VideoPage(
    val page: Int,
    val cid: Long,
    val title: String,
    val durationSeconds: Int,
    val width: Int,
    val height: Int,
    val firstFrame: String = "",
)

data class VideoTag(
    val id: Long,
    val name: String,
    val count: Long = 0L,
)

data class VideoRelationState(
    val liked: Boolean = false,
    val disliked: Boolean = false,
    val coinCount: Int = 0,
    val favorited: Boolean = false,
    val watchLater: Boolean = false,
)

data class VideoOwnerStats(
    val followerCount: Long = 0L,
    val archiveCount: Long = 0L,
)

data class VideoOwnerRelation(
    val attribute: Int = 0,
    val special: Int = 0,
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

data class VideoCommentPage(
    val comments: List<VideoComment>,
    val nextOffset: String,
    val hasMore: Boolean,
    val totalCount: Long,
)

data class VideoCommentPreviewReply(
    val id: Long,
    val parentId: Long,
    val rootId: Long,
    val username: String,
    val message: String,
    val mid: Long,
    val isUp: Boolean = false,
)

data class VideoComment(
    val id: Long,
    val username: String,
    val avatar: String,
    val message: String,
    val likeCount: Long,
    val replyCount: Long,
    val publishTime: Long,
    val mid: Long = 0L,
    val floor: Long = 0L,
    val isUp: Boolean = false,
    val previewReplies: List<VideoCommentPreviewReply> = emptyList(),
)
