package com.zeng133.piliplus.nativeapp.data

import com.zeng133.piliplus.nativeapp.AppDiagnostics
import android.os.SystemClock
import com.zeng133.piliplus.nativeapp.model.MediaStream
import com.zeng133.piliplus.nativeapp.model.PlayQuality
import com.zeng133.piliplus.nativeapp.model.PlayStream
import com.zeng133.piliplus.nativeapp.model.VideoDetail
import com.zeng133.piliplus.nativeapp.model.VideoDescriptionSegment
import com.zeng133.piliplus.nativeapp.model.VideoUgcSeason
import com.zeng133.piliplus.nativeapp.model.VideoUgcSeasonSection
import com.zeng133.piliplus.nativeapp.model.VideoSeasonEpisode
import com.zeng133.piliplus.nativeapp.model.VideoComment
import com.zeng133.piliplus.nativeapp.model.VideoCommentPreviewReply
import com.zeng133.piliplus.nativeapp.model.VideoCommentPage
import com.zeng133.piliplus.nativeapp.model.DanmakuItem
import com.zeng133.piliplus.nativeapp.model.DanmakuProtoParser
import com.zeng133.piliplus.nativeapp.model.VideoPage
import com.zeng133.piliplus.nativeapp.model.VideoItem
import com.zeng133.piliplus.nativeapp.model.VideoTag
import com.zeng133.piliplus.nativeapp.model.VideoOwnerStats
import com.zeng133.piliplus.nativeapp.model.VideoOwnerRelation
import com.zeng133.piliplus.nativeapp.network.BiliHttpClient
import com.zeng133.piliplus.nativeapp.network.WbiSigner
import org.json.JSONObject
import org.json.JSONArray
import android.util.Base64
import java.security.SecureRandom
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Mirrors PiliPlus VideoHttp.videoIntro and VideoHttp.videoUrl for UGC videos. */
class VideoRepository(private val http: BiliHttpClient) {
    private val mixinKeys = ConcurrentHashMap<String, String>()

    fun loadDetail(bvid: String, accountId: String? = null): VideoDetail {
        val params = sign(mapOf("bvid" to bvid), accountId)
        val response = http.get("/x/web-interface/wbi/view", accountId, params)
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) throw IOException("Video detail HTTP ${response.code}")
        val root = JSONObject(body)
        if (root.optInt("code", -1) != 0) {
            throw IOException(root.optString("message", "视频详情获取失败"))
        }
        val data = root.optJSONObject("data") ?: throw IOException("视频详情数据为空")
        val owner = data.optJSONObject("owner") ?: JSONObject()
        val stat = data.optJSONObject("stat") ?: JSONObject()
        val pagesJson = data.optJSONArray("pages")
        val pages = ArrayList<VideoPage>()
        val ugcSeason = parseUgcSeason(data.optJSONObject("ugc_season"))
        val descriptionJson = data.optJSONArray("desc_v2")
        val descriptionSegments = buildList {
            if (descriptionJson != null) {
                for (index in 0 until descriptionJson.length()) {
                    val segment = descriptionJson.optJSONObject(index) ?: continue
                    val rawText = segment.optString("raw_text", segment.optString("rawText"))
                    if (rawText.isEmpty()) continue
                    add(
                        VideoDescriptionSegment(
                            type = segment.optInt("type", 1),
                            rawText = rawText,
                            bizId = segment.optLong("biz_id", segment.optLong("bizId")),
                        )
                    )
                }
            }
        }
        if (pagesJson != null) {
            for (i in 0 until pagesJson.length()) {
                val page = pagesJson.optJSONObject(i) ?: continue
                val dimension = page.optJSONObject("dimension") ?: JSONObject()
                pages += VideoPage(
                    page = page.optInt("page", i + 1),
                    cid = page.optLong("cid"),
                    title = page.optString("part", "P${i + 1}"),
                    durationSeconds = page.optInt("duration"),
                    width = dimension.optInt("width"),
                    height = dimension.optInt("height"),
                    firstFrame = normalizeUrl(page.optString("first_frame")),
                )
            }
        }
        return VideoDetail(
            aid = data.optLong("aid"),
            bvid = data.optString("bvid", bvid),
            title = data.optString("title"),
            cover = normalizeUrl(data.optString("pic")),
            description = data.optString("desc"),
            durationSeconds = data.optInt("duration"),
            ownerName = owner.optString("name"),
            ownerFace = normalizeUrl(owner.optString("face")),
            ownerMid = owner.optLong("mid"),
            viewCount = stat.optLong("view"),
            danmakuCount = stat.optLong("danmaku"),
            likeCount = stat.optLong("like"),
            coinCount = stat.optLong("coin"),
            favoriteCount = stat.optLong("favorite"),
            shareCount = stat.optLong("share"),
            publishTime = data.optLong("pubdate"),
            pages = pages,
            replyCount = stat.optLong("reply"),
            videoCount = data.optInt("videos", pages.size.coerceAtLeast(1)),
            copyright = data.optInt("copyright", 1),
            isSteinGate = data.optJSONObject("rights")?.optInt("is_stein_gate") == 1,
            isUpowerExclusive = data.optBoolean("is_upower_exclusive"),
            noReprint = data.optJSONObject("rights")?.optInt("no_reprint") == 1,
            descriptionSegments = descriptionSegments,
            ugcSeason = ugcSeason,
        )
    }

    private fun parseUgcSeason(json: JSONObject?): VideoUgcSeason? {
        if (json == null) return null
        val sectionJson = json.optJSONArray("sections") ?: JSONArray()
        val sections = buildList {
            for (sectionIndex in 0 until sectionJson.length()) {
                val section = sectionJson.optJSONObject(sectionIndex) ?: continue
                val episodeJson = section.optJSONArray("episodes") ?: JSONArray()
                val episodes = buildList {
                    for (episodeIndex in 0 until episodeJson.length()) {
                        val episode = episodeJson.optJSONObject(episodeIndex) ?: continue
                        val arc = episode.optJSONObject("arc") ?: JSONObject()
                        val stat = arc.optJSONObject("stat") ?: JSONObject()
                        val episodePagesJson = episode.optJSONArray("pages")
                        val episodePages = buildList {
                            if (episodePagesJson != null) {
                                for (pageIndex in 0 until episodePagesJson.length()) {
                                    val page = episodePagesJson.optJSONObject(pageIndex) ?: continue
                                    val dimension = page.optJSONObject("dimension") ?: JSONObject()
                                    val cid = page.optLong("cid")
                                    if (cid <= 0L) continue
                                    add(
                                        VideoPage(
                                            page = page.optInt("page", pageIndex + 1),
                                            cid = cid,
                                            title = page.optString("part").ifBlank { "P${pageIndex + 1}" },
                                            durationSeconds = page.optInt("duration"),
                                            width = dimension.optInt("width"),
                                            height = dimension.optInt("height"),
                                            firstFrame = normalizeUrl(page.optString("first_frame")),
                                        )
                                    )
                                }
                            }
                        }
                        val bvid = episode.optString("bvid").ifBlank { arc.optString("bvid") }
                        val cid = episode.optLong("cid").takeIf { it > 0L }
                            ?: arc.optLong("cid").takeIf { it > 0L }
                            ?: episodePages.firstOrNull()?.cid
                            ?: 0L
                        val aid = episode.optLong("aid").takeIf { it > 0L }
                            ?: arc.optLong("aid")
                        val title = episode.optString("title").ifBlank {
                            arc.optString("title").ifBlank { "未命名视频" }
                        }
                        if (bvid.isBlank() && aid <= 0L && cid <= 0L) continue
                        add(
                            VideoSeasonEpisode(
                                id = episode.optLong("id"),
                                aid = aid,
                                cid = cid,
                                title = title,
                                bvid = bvid,
                                cover = normalizeUrl(
                                    arc.optString("pic").ifBlank {
                                        episode.optString("cover").ifBlank { json.optString("cover") }
                                    }
                                ),
                                durationSeconds = arc.optInt("duration", episode.optInt("duration")),
                                viewCount = stat.optLong("view"),
                                danmakuCount = stat.optLong("danmaku"),
                                badge = episode.optString("badge"),
                                pages = episodePages,
                            )
                        )
                    }
                }
                if (episodes.isNotEmpty()) {
                    add(
                        VideoUgcSeasonSection(
                            id = section.optLong("id"),
                            title = section.optString("title").ifBlank { "分区 ${sectionIndex + 1}" },
                            type = section.optInt("type"),
                            episodes = episodes,
                        )
                    )
                }
            }
        }
        if (sections.isEmpty()) return null
        return VideoUgcSeason(
            id = json.optLong("id"),
            title = json.optString("title").ifBlank { "合集" },
            cover = normalizeUrl(json.optString("cover")),
            mid = json.optLong("mid"),
            sections = sections,
        )
    }

    fun loadRelatedVideos(bvid: String, accountId: String? = null): List<VideoItem> {
        val response = http.get(
            "/x/web-interface/archive/related",
            accountId,
            mapOf("bvid" to bvid),
        )
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) throw IOException("相关视频请求 HTTP ${response.code}")
        val root = JSONObject(body)
        if (root.optInt("code", -1) != 0) {
            throw IOException(root.optString("message", "相关视频加载失败"))
        }
        val array = root.optJSONArray("data") ?: return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val owner = item.optJSONObject("owner") ?: JSONObject()
                val stat = item.optJSONObject("stat") ?: JSONObject()
                val cid = item.optLong("cid")
                val bvidValue = item.optString("bvid")
                if (item.optLong("aid") <= 0L || bvidValue.isBlank()) continue
                add(
                    VideoItem(
                        aid = item.optLong("aid"),
                        bvid = bvidValue,
                        cid = cid,
                        cover = normalizeUrl(item.optString("pic")),
                        title = item.optString("title"),
                        durationSeconds = item.optInt("duration"),
                        ownerName = owner.optString("name"),
                        ownerMid = owner.optLong("mid"),
                        viewCount = stat.optLong("view"),
                        likeCount = stat.optLong("like"),
                        reason = null,
                    )
                )
            }
        }
    }

    fun loadVideoTags(
        bvid: String,
        cid: Long,
        accountId: String? = null,
    ): List<VideoTag> {
        val response = http.get(
            "/x/web-interface/view/detail/tag",
            accountId,
            mapOf("bvid" to bvid, "cid" to cid.toString()),
        )
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) throw IOException("视频标签请求 HTTP ${response.code}")
        val root = JSONObject(body)
        if (root.optInt("code", -1) != 0) {
            throw IOException(root.optString("message", "视频标签加载失败"))
        }
        val array = root.optJSONArray("data") ?: return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val name = item.optString("tag_name")
                if (name.isBlank()) continue
                add(
                    VideoTag(
                        id = item.optLong("tag_id"),
                        name = name,
                        count = item.optLong("count"),
                    )
                )
            }
        }
    }

    fun loadOwnerStats(mid: Long, accountId: String? = null): VideoOwnerStats {
        val response = http.get("/x/relation/stat", accountId, mapOf("vmid" to mid.toString()))
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) throw IOException("UP 主信息请求 HTTP ${response.code}")
        val root = JSONObject(body)
        if (root.optInt("code", -1) != 0) {
            throw IOException(root.optString("message", "UP 主信息加载失败"))
        }
        val data = root.optJSONObject("data") ?: JSONObject()
        return VideoOwnerStats(
            followerCount = data.optLong("follower"),
            archiveCount = data.optLong("archive_count"),
        )
    }

    fun loadOwnerRelation(mid: Long, accountId: String? = null): VideoOwnerRelation {
        val response = http.get("/x/relation", accountId, mapOf("fid" to mid.toString()))
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) throw IOException("关注状态请求 HTTP ${response.code}")
        val root = JSONObject(body)
        if (root.optInt("code", -1) != 0) {
            throw IOException(root.optString("message", "关注状态加载失败"))
        }
        val data = root.optJSONObject("data") ?: JSONObject()
        return VideoOwnerRelation(
            attribute = data.optInt("attribute"),
            special = data.optInt("special"),
        )
    }

    fun loadPlayStream(
        bvid: String,
        aid: Long,
        cid: Long,
        quality: Int = 16, // PiliPlus fluent 360p default (qn=16)
        accountId: String? = null,
        expectedDurationSeconds: Int = 0,
    ): PlayStream {
        val repositoryStartedAt = SystemClock.elapsedRealtime()
        AppDiagnostics.log(
            "PLAYURL_REPOSITORY",
            "begin bvid=$bvid aid=$aid cid=$cid quality=$quality expectedDuration=$expectedDurationSeconds"
        )
        val signStartedAt = SystemClock.elapsedRealtime()
        val params = sign(
            linkedMapOf(
                "avid" to aid.toString(),
                "bvid" to bvid,
                "cid" to cid.toString(),
                "qn" to quality.toString(),
                "fnval" to "4048",
                "fnver" to "0",
                "fourk" to "1",
                "voice_balance" to "0",
                "gaia_source" to "pre-load",
                "isGaiaAvoided" to "true",
                "web_location" to "1315873",
                "dm_img_list" to "[]",
                "dm_img_str" to randomDmString(16, 64),
                "dm_cover_img_str" to randomDmString(32, 128),
                "dm_img_inter" to """{"ds":[],"wh":[0,0,0],"of":[0,0,0]}""",
            ).apply {
                // Original PiliPlus only enables try_look for anonymous playback.
                if (accountId.isNullOrBlank()) put("try_look", "1")
            },
            accountId,
        )
        AppDiagnostics.log(
            "PLAYURL_REPOSITORY",
            "WBI signing completed elapsedMs=${SystemClock.elapsedRealtime() - signStartedAt}"
        )
        val response = http.get(
            "/x/player/wbi/playurl",
            accountId,
            params,
            headers = mapOf("User-Agent" to "Dart/3.6 (dart:io)"),
        )
        val responseCode = response.code
        val body = response.use { it.body?.string().orEmpty() }
        AppDiagnostics.log(
            "PLAYURL_REPOSITORY",
            "response body received code=$responseCode bytes=${body.length} elapsedMs=${SystemClock.elapsedRealtime() - repositoryStartedAt}"
        )
        if (!response.isSuccessful) throw IOException("Play URL HTTP $responseCode")
        val root = JSONObject(body)
        if (root.optInt("code", -1) != 0) {
            throw IOException(root.optString("message", "播放地址获取失败"))
        }
        val data = root.optJSONObject("data") ?: throw IOException("播放数据为空")
        val dash = data.optJSONObject("dash")
        val videos = parseStreams(dash?.optJSONArray("video"))
        val legacyStreams = parseLegacyStreams(data.optJSONArray("durl"))
        val audioItems = JSONArray()
        dash?.optJSONObject("flac")?.optJSONObject("audio")?.let { audioItems.put(it) }
        dash?.optJSONObject("dolby")?.optJSONArray("audio")?.let { items ->
            for (i in 0 until items.length()) audioItems.put(items.optJSONObject(i))
        }
        dash?.optJSONArray("audio")?.let { items ->
            for (i in 0 until items.length()) audioItems.put(items.optJSONObject(i))
        }
        val audios = parseStreams(audioItems)
        val acceptQualityJson = data.optJSONArray("accept_quality")
        val acceptQualityIds = if (acceptQualityJson == null) emptyList() else
            (0 until acceptQualityJson.length()).map { acceptQualityJson.optInt(it) }.filter { it > 0 }
        val formats = ArrayList<PlayQuality>()
        val formatJson = data.optJSONArray("support_formats")
        if (formatJson != null) {
            for (i in 0 until formatJson.length()) {
                val item = formatJson.optJSONObject(i) ?: continue
                val codecs = item.optJSONArray("codecs")
                formats += PlayQuality(
                    id = item.optInt("quality"),
                    description = item.optString("new_description", item.optString("display_desc")),
                    format = item.optString("format"),
                    codecs = if (codecs == null) emptyList() else
                        (0 until codecs.length()).map { codecs.optString(it) },
                )
            }
        }
        if (videos.isEmpty() && legacyStreams.isEmpty()) {
            throw IOException("接口未返回 DASH 或 DURL 视频流；可能需要登录或当前视频不可播放")
        }
        val durationSeconds = dash?.optInt("duration")?.takeIf { it > 0 }
            ?: (data.optLong("timelength") / 1000L).takeIf { it > 0 }?.toInt()
            ?: expectedDurationSeconds.takeIf { it > 0 }
            ?: 1
        val result = PlayStream(
            quality = data.optInt("quality", quality),
            durationSeconds = durationSeconds,
            videoStreams = videos,
            audioStreams = audios,
            acceptedQualities = formats,
            acceptQualityIds = acceptQualityIds,
            legacyStreams = legacyStreams,
        )
        AppDiagnostics.log(
            "PLAYURL_REPOSITORY",
            "parsed completed totalElapsedMs=${SystemClock.elapsedRealtime() - repositoryStartedAt} quality=${result.quality} videoTracks=${videos.size} audioTracks=${audios.size} legacySegments=${legacyStreams.size} accepted=${acceptQualityIds}"
        )
        return result
    }

    /** Legacy FLV/MP4 durl fallback used by original PiliPlus when dash is absent. */
    private fun parseLegacyStreams(array: JSONArray?): List<MediaStream> {
        if (array == null) return emptyList()
        return buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val backups = item.optJSONArray("backup_url") ?: item.optJSONArray("backupUrl")
                val url = item.optString("url")
                if (url.isBlank()) continue
                add(
                    MediaStream(
                        id = item.optInt("order", i + 1),
                        url = url,
                        backupUrls = if (backups == null) emptyList() else
                            (0 until backups.length()).map { backups.optString(it) },
                        mimeType = "video/mp4",
                        codecs = "avc1",
                        width = 0,
                        height = 0,
                        bandwidth = item.optLong("size"),
                        durationMs = item.optLong("length"),
                    )
                )
            }
        }
    }

    private fun parseStreams(array: org.json.JSONArray?): List<MediaStream> {
        if (array == null) return emptyList()
        val result = ArrayList<MediaStream>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val backups = item.optJSONArray("backupUrl") ?: item.optJSONArray("backup_url")
            // Match PiliPlus BaseItem.fromJson field names.
            val segmentBase = item.optJSONObject("segmentBase")
                ?: item.optJSONObject("segment_base")
                ?: item.optJSONObject("SegmentBase")
                ?: JSONObject()
            result += MediaStream(
                id = item.optInt("id"),
                url = item.optString("baseUrl", item.optString("base_url")),
                backupUrls = if (backups == null) emptyList() else
                    (0 until backups.length()).map { backups.optString(it) },
                mimeType = item.optString("mimeType", item.optString("mime_type")),
                codecs = item.optString("codecs"),
                width = item.optInt("width"),
                height = item.optInt("height"),
                bandwidth = item.optLong("bandwidth", item.optLong("bandWidth")),
                initializationRange = segmentBase.optString(
                    "Initialization", segmentBase.optString("initialization")
                ),
                indexRange = segmentBase.optString(
                    "indexRange", segmentBase.optString("index_range")
                ),
            )
        }
        return result.filter { it.url.isNotBlank() }
    }

    /** Loads one 6-minute danmaku segment, matching PiliPlus DmGrpc/DmUtils. */
    fun loadDanmakuSegment(
        cid: Long,
        segmentIndex: Int,
        accountId: String? = null,
        bvid: String = "",
        aid: Long = 0L,
    ): List<DanmakuItem> {
        require(cid > 0L) { "弹幕 CID 无效" }
        require(segmentIndex > 0) { "弹幕分段编号无效" }
        val params = sign(
            linkedMapOf(
                "type" to "1",
                "oid" to cid.toString(),
                "segment_index" to segmentIndex.toString(),
            ).toMutableMap().apply {
                if (aid > 0L) put("pid", aid.toString())
            },
            accountId,
        )
        val response = http.get(
            "/x/v2/dm/wbi/web/seg.so",
            accountId,
            params,
            headers = mapOf(
                "Referer" to if (bvid.isBlank()) "https://www.bilibili.com/" else "https://www.bilibili.com/video/$bvid",
                "User-Agent" to DANMAKU_USER_AGENT,
            ),
        )
        val bytes = response.use { it.body?.bytes() ?: ByteArray(0) }
        if (!response.isSuccessful) throw IOException("弹幕请求 HTTP ${response.code}")
        return DanmakuProtoParser.parse(bytes)
    }

    /** Loads the first page of UGC comments using Bilibili's public reply endpoint. */
    /**
     * Loads the video reply list using the same pagination_str cursor used by
     * PiliPlus' comment endpoint. An empty offset requests the first page.
     */
    fun loadComments(
        aid: Long,
        accountId: String? = null,
        offset: String = "",
        ownerMid: Long = 0L,
        mode: Int = 3,
    ): VideoCommentPage {
        val pagination = JSONObject().put("offset", offset).toString()
        val response = http.get(
            "/x/v2/reply/main",
            accountId,
            mapOf(
                "oid" to aid.toString(),
                "type" to "1",
                "mode" to mode.toString(),
                "pagination_str" to pagination,
                "plat" to "1",
                "seek_rpid" to "0",
            ),
        )
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) throw IOException("评论请求 HTTP ${response.code}")
        val root = JSONObject(body)
        if (root.optInt("code", -1) != 0) {
            throw IOException(root.optString("message", "评论加载失败"))
        }
        val data = root.optJSONObject("data") ?: JSONObject()
        val replies = data.optJSONArray("replies")
        val comments = buildList {
            if (replies != null) {
                for (index in 0 until replies.length()) {
                    val item = replies.optJSONObject(index) ?: continue
                    val member = item.optJSONObject("member") ?: JSONObject()
                    val content = item.optJSONObject("content") ?: JSONObject()
                    val previewArray = item.optJSONArray("replies")
                    val previewReplies = buildList {
                        if (previewArray != null) {
                            for (previewIndex in 0 until previewArray.length()) {
                                val preview = previewArray.optJSONObject(previewIndex) ?: continue
                                val previewMember = preview.optJSONObject("member") ?: JSONObject()
                                val previewContent = preview.optJSONObject("content") ?: JSONObject()
                                val previewMid = preview.optLong("mid", previewMember.optLong("mid"))
                                val previewMessage = previewContent.optString("message")
                                if (previewMessage.isBlank()) continue
                                add(
                                    VideoCommentPreviewReply(
                                        id = preview.optLong("rpid"),
                                        parentId = preview.optLong("parent", item.optLong("rpid")),
                                        rootId = preview.optLong("root", item.optLong("rpid")),
                                        username = previewMember.optString("uname", "用户"),
                                        message = previewMessage,
                                        mid = previewMid,
                                        isUp = ownerMid > 0L && previewMid == ownerMid,
                                    )
                                )
                            }
                        }
                    }
                    add(
                        VideoComment(
                            id = item.optLong("rpid"),
                            username = member.optString("uname", "用户"),
                            avatar = normalizeUrl(member.optString("avatar")),
                            message = content.optString("message"),
                            likeCount = item.optLong("like"),
                            replyCount = item.optLong("rcount"),
                            publishTime = item.optLong("ctime"),
                            mid = member.optLong("mid"),
                            floor = item.optLong("floor"),
                            isUp = ownerMid > 0L && member.optLong("mid") == ownerMid,
                            previewReplies = previewReplies,
                        )
                    )
                }
            }
        }
        val cursor = data.optJSONObject("cursor") ?: JSONObject()
        val replyCursor = cursor.optJSONObject("pagination_reply") ?: JSONObject()
        val nextOffset = replyCursor.optString("next_offset")
        val isEnd = replyCursor.optBoolean("is_end", nextOffset.isBlank())
        return VideoCommentPage(
            comments = comments,
            nextOffset = nextOffset,
            hasMore = !isEnd && nextOffset.isNotBlank(),
            totalCount = cursor.optLong("all_count", data.optLong("count")),
        )
    }

    private fun randomDmString(minLength: Int, maxLength: Int): String {
        val random = SecureRandom()
        val length = minLength + random.nextInt(maxLength - minLength + 1)
        val bytes = ByteArray(length) {
            (0x26 + random.nextInt(0x59)).toByte()
        }
        return Base64.encodeToString(bytes, Base64.NO_WRAP).dropLast(2)
    }

    private companion object {
        const val DANMAKU_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    }

    private fun sign(params: Map<String, String>, accountId: String?): Map<String, String> {
        val key = accountId ?: "anonymous"
        val mixin = mixinKeys[key] ?: fetchMixinKey(accountId).also { mixinKeys[key] = it }
        return WbiSigner.sign(params, mixin, System.currentTimeMillis() / 1000L)
    }

    private fun fetchMixinKey(accountId: String?): String {
        val response = http.get("/x/web-interface/nav", accountId)
        val body = response.use { it.body?.string().orEmpty() }
        if (!response.isSuccessful) throw IOException("WBI key HTTP ${response.code}")
        val root = JSONObject(body)
        val code = root.optInt("code", -1)
        if (code != 0 && code != -101) {
            throw IOException("WBI key API error ($code): ${root.optString("message")}")
        }
        val images = root.optJSONObject("data")?.optJSONObject("wbi_img")
            ?: throw IOException("WBI image data missing")
        val img = fileName(images.optString("img_url"))
        val sub = fileName(images.optString("sub_url"))
        if (img.length != 32 || sub.length != 32) throw IOException("Invalid WBI key")
        return WbiSigner.mixinKey(img + sub)
    }

    private fun fileName(url: String) =
        url.substringBefore('?').substringAfterLast('/').substringBeforeLast('.')

    private fun normalizeUrl(value: String): String = when {
        value.startsWith("//") -> "https:$value"
        value.startsWith("http://", true) -> "https://" + value.substring(7)
        else -> value
    }
}
