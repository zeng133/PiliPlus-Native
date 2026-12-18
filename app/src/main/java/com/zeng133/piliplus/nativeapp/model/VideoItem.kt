package com.zeng133.piliplus.nativeapp.model

data class VideoItem(
    val aid: Long,
    val bvid: String,
    val cid: Long,
    val cover: String,
    val title: String,
    val durationSeconds: Int,
    val ownerName: String,
    val ownerMid: Long,
    val viewCount: Long,
    val likeCount: Long,
    val reason: String?,
    val danmakuCount: Long = 0L,
    val isFollowed: Boolean = false,
)
