package com.zeng133.piliplus.nativeapp.model

data class FavoriteFolder(
    val id: Long,
    val fid: Long,
    val mid: Long,
    val title: String,
    val cover: String,
    val intro: String,
    val mediaCount: Int,
    val attr: Int,
    val favoriteState: Int,
)

data class FavoriteFolderPage(
    val folders: List<FavoriteFolder>,
    val hasMore: Boolean,
    val totalCount: Int,
)

data class FavoriteVideo(
    val id: Long,
    val type: Int,
    val title: String,
    val cover: String,
    val intro: String,
    val durationSeconds: Int,
    val bvid: String,
    val cid: Long,
    val ownerName: String,
    val playCount: Long,
)

data class FavoriteVideoPage(
    val videos: List<FavoriteVideo>,
    val hasMore: Boolean,
    val totalCount: Int,
)
