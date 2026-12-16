package com.mymv.app.network

import com.google.gson.annotations.SerializedName

data class HealthResponse(
    val status: String
)

data class AuthStatusResponse(
    @SerializedName("auth_enabled") val authEnabled: Boolean,
    @SerializedName("has_password") val hasPassword: Boolean,
    @SerializedName("has_pin") val hasPin: Boolean,
    val authenticated: Boolean
)

data class LoginRequest(
    val password: String? = null,
    val pin: String? = null
)

data class TokenResponse(
    @SerializedName("access_token") val accessToken: String,
    @SerializedName("token_type") val tokenType: String
)

data class TagItem(
    val id: Int,
    val name: String,
    val color: String,
    @SerializedName("sort_order") val sortOrder: Int = 0,
    @SerializedName("video_count") val videoCount: Int = 0
)

data class TagListResponse(
    val items: List<TagItem>
)

data class TagCreateRequest(
    val name: String,
    val color: String = "#3b82f6",
    @SerializedName("sort_order") val sortOrder: Int = 0
)

data class BatchTagRequest(
    @SerializedName("video_ids") val videoIds: List<Int>,
    @SerializedName("tag_ids") val tagIds: List<Int>,
    val action: String
)

data class HotspotItem(
    val id: Int,
    @SerializedName("timestamp_sec") val timestampSec: Double,
    val label: String = ""
)

data class HotspotCreateRequest(
    @SerializedName("timestamp_sec") val timestampSec: Double,
    val label: String = ""
)

data class HotspotUpdateRequest(
    @SerializedName("timestamp_sec") val timestampSec: Double,
    val label: String? = null
)

data class VideoItem(
    val id: Int,
    val fingerprint: String,
    val title: String,
    @SerializedName("file_size") val fileSize: Long = 0L,
    val duration: Double = 0.0,
    val width: Int = 0,
    val height: Int = 0,
    @SerializedName("video_codec") val videoCodec: String = "",
    @SerializedName("audio_codec") val audioCodec: String = "",
    @SerializedName("watch_progress") val watchProgress: Double = 0.0,
    @SerializedName("has_cover") val hasCover: Boolean = false,
    @SerializedName("needs_remux") val needsRemux: Boolean = false,
    @SerializedName("release_date") val releaseDate: String? = null,
    @SerializedName("release_date_source") val releaseDateSource: String = "unverified",
    @SerializedName("release_date_locked") val releaseDateLocked: Int = 0,
    @SerializedName("qsv_available") val qsvAvailable: Boolean = false,
    // 系列单属：seriesId 非空即属于某个系列，集号可空（特别篇）。
    @SerializedName("series_id") val seriesId: Int? = null,
    @SerializedName("season_number") val seasonNumber: Int? = null,
    @SerializedName("episode_number") val episodeNumber: Int? = null,
    val tags: List<TagItem> = emptyList(),
    val hotspots: List<HotspotItem> = emptyList(),
    @SerializedName("video_path") val videoPath: String? = null
)

data class VideoListResponse(
    val items: List<VideoItem>,
    val total: Int
)

data class ProgressUpdateRequest(
    @SerializedName("watch_progress") val watchProgress: Double
)

data class ReleaseDateUpdateRequest(
    @SerializedName("release_date") val releaseDate: String?,
    @SerializedName("expected_release_date") val expectedReleaseDate: String?,
    val source: String = "manual",
    val locked: Boolean? = null
)

data class ReleaseDateResponse(
    val id: Int,
    @SerializedName("release_date") val releaseDate: String?,
    @SerializedName("release_date_source") val releaseDateSource: String,
    @SerializedName("release_date_locked") val releaseDateLocked: Boolean
)

data class OkResponse(
    val ok: Boolean
)

// 系列（虚拟文件夹）：后端只改归属关系，不动 NAS 文件。
data class SeriesItem(
    val id: Int,
    val name: String,
    val note: String = "",
    @SerializedName("episode_count") val episodeCount: Int = 0,
    @SerializedName("watched_count") val watchedCount: Int = 0,
    @SerializedName("has_cover") val hasCover: Boolean = false,
    @SerializedName("cover_video_id") val coverVideoId: Int? = null,
    @SerializedName("sort_name") val sortName: String = "",
    @SerializedName("latest_release_date") val latestReleaseDate: String? = null,
    val tags: List<TagItem> = emptyList()
)

data class SeriesOption(val id: Int, val name: String, @SerializedName("episode_count") val episodeCount: Int)
data class SeriesOptionsResponse(val items: List<SeriesOption>)

data class SeriesListResponse(
    val items: List<SeriesItem>,
    @SerializedName("played_series_count") val playedSeriesCount: Int? = null,
    val total: Int = 0
)

data class SeriesEpisode(
    val id: Int,
    val played: Boolean? = null,
    val title: String,
    @SerializedName("season_number") val seasonNumber: Int? = null,
    @SerializedName("episode_number") val episodeNumber: Int? = null,
    @SerializedName("episode_order") val episodeOrder: Int? = null,
    @SerializedName("watch_progress") val watchProgress: Double = 0.0,
    val duration: Double = 0.0,
    val width: Int = 0,
    val height: Int = 0,
    @SerializedName("has_cover") val hasCover: Boolean = false,
    @SerializedName("last_watched_at") val lastWatchedAt: String? = null,
    @SerializedName("release_date") val releaseDate: String? = null,
    @SerializedName("sort_initials") val sortInitials: String? = null,
    @SerializedName("sort_pinyin") val sortPinyin: String? = null,
    val tags: List<TagItem> = emptyList()
)

data class SeriesDetail(
    val id: Int,
    val name: String,
    val note: String = "",
    @SerializedName("cover_video_id") val coverVideoId: Int? = null,
    @SerializedName("episode_count") val episodeCount: Int = 0,
    @SerializedName("watched_count") val watchedCount: Int = 0,
    val tags: List<TagItem> = emptyList(),
    val episodes: List<SeriesEpisode> = emptyList(),
    @SerializedName("continue_episode_id") val continueEpisodeId: Int? = null
)

data class SeriesAssignRequest(
    @SerializedName("video_ids") val videoIds: List<Int>,
    @SerializedName("series_id") val seriesId: Int? = null,
    val name: String? = null,
    val action: String = "add"
)

data class SeriesAssignResponse(
    val ok: Boolean = true,
    @SerializedName("series_id") val seriesId: Int? = null,
    @SerializedName("series_name") val seriesName: String? = null,
    val affected: Int = 0
)

data class SeriesUpdateRequest(val name: String)

data class SeriesDeleteResponse(
    val ok: Boolean = true,
    val detached: Int = 0
)

data class ThumbInfo(
    val interval: Int = 30,
    val cols: Int = 10,
    val rows: Int = 1,
    @SerializedName("thumb_width") val thumbWidth: Int = 160,
    @SerializedName("thumb_height") val thumbHeight: Int = 90,
    val count: Int = 0
)
