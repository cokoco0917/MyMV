package com.mymv.app.data

import android.content.Context
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class ConnectionMode { LAN, DDNS }

class ServerConfigStore(context: Context) {
    private val prefs = context.getSharedPreferences("mymv_prefs", Context.MODE_PRIVATE)
    val serverUrl: String get() = prefs.getString("server_url", "").orEmpty()
    val jwtToken: String get() = prefs.getString("jwt_token", "").orEmpty()
    val mode: ConnectionMode get() = when (prefs.getString("mode", null)) {
        "LAN" -> ConnectionMode.LAN
        "DDNS" -> ConnectionMode.DDNS
        else -> if (serverUrl.startsWith("https://")) ConnectionMode.DDNS else ConnectionMode.LAN
    }
    fun lastAddress(mode: ConnectionMode): String =
        prefs.getString("url_$mode", if (mode == this.mode) serverUrl else "").orEmpty()

    fun connect(mode: ConnectionMode, url: String, token: String) {
        prefs.edit().putString("mode", mode.name).putString("url_$mode", url)
            .putString("server_url", url).putString("jwt_token", token).apply()
    }
    var playbackSpeed: Float
        get() = if (rememberParameters) prefs.getFloat("playback_speed", defaultSpeed) else defaultSpeed
        set(value) { if (rememberParameters) prefs.edit().putFloat("playback_speed", value).apply() }

    // 播放器设置（MVP）：全部本机保存，不上传服务端。
    var defaultQuality: String
        get() = prefs.getString("default_quality", "direct")?.takeIf { it in defaultQualities } ?: "direct"
        set(value) {
            prefs.edit().remove("last_quality").putString("default_quality", value.takeIf { it in defaultQualities } ?: "direct").apply()
        }

    var defaultSpeed: Float
        get() = prefs.getFloat("default_speed", 1f).coerceIn(0.5f, 3f)
        set(value) { prefs.edit().remove("playback_speed").putFloat("default_speed", value.coerceIn(0.5f, 3f)).apply() }

    var longPressSpeed: Float
        get() = prefs.getFloat("long_press_speed", 2.5f).coerceIn(1f, 4f)
        set(value) { prefs.edit().putFloat("long_press_speed", value.coerceIn(1f, 4f)).apply() }

    var backgroundPlayback: Boolean
        get() = prefs.getBoolean("background_playback", false)
        set(value) { prefs.edit().putBoolean("background_playback", value).apply() }

    var rememberParameters: Boolean
        get() = prefs.getBoolean("remember_parameters", false)
        set(value) {
            prefs.edit().putBoolean("remember_parameters", value).apply()
            if (!value) clearLastParameters()
        }

    var swipeControls: Boolean
        get() = prefs.getBoolean("swipe_controls", true)
        set(value) { prefs.edit().putBoolean("swipe_controls", value).apply() }

    private fun clearLastParameters() {
        prefs.edit().remove("last_quality").remove("last_aspect").remove("playback_speed").apply()
    }

    var lastQuality: String
        get() = if (rememberParameters) prefs.getString("last_quality", null) ?: defaultQuality else defaultQuality
        set(value) { if (rememberParameters) prefs.edit().putString("last_quality", value).apply() }

    var lastAspect: String
        get() = if (rememberParameters) prefs.getString("last_aspect", null) ?: "contain" else "contain"
        set(value) { if (rememberParameters) prefs.edit().putString("last_aspect", value).apply() }

    var rememberPosition: Boolean
        get() = prefs.getBoolean("remember_position", true)
        set(value) { prefs.edit().putBoolean("remember_position", value).apply() }

    var autoPlayNext: Boolean
        get() = prefs.getBoolean("auto_play_next", false)
        set(value) { prefs.edit().putBoolean("auto_play_next", value).apply() }

    var showPauseIndicator: Boolean
        get() = prefs.getBoolean("show_pause_indicator", true)
        set(value) { prefs.edit().putBoolean("show_pause_indicator", value).apply() }

    var showPlaybackStats: Boolean
        get() = prefs.getBoolean("show_playback_stats", false)
        set(value) { prefs.edit().putBoolean("show_playback_stats", value).apply() }

    var showBuffering: Boolean
        get() = prefs.getBoolean("show_buffering", true)
        set(value) { prefs.edit().putBoolean("show_buffering", value).apply() }

    var previewCount: Int
        get() = prefs.getInt("preview_count", 3).coerceIn(1, 6)
        set(value) { prefs.edit().putInt("preview_count", value.coerceIn(1, 6)).apply() }

    var previewSeconds: Int
        get() = prefs.getInt("preview_seconds", 4).coerceIn(2, 10)
        set(value) { prefs.edit().putInt("preview_seconds", value.coerceIn(2, 10)).apply() }

    var cardPreviewEnabled: Boolean
        get() = prefs.getBoolean("card_preview_enabled", true)
        set(value) { prefs.edit().putBoolean("card_preview_enabled", value).apply() }

    var preferHotspots: Boolean
        get() = prefs.getBoolean("prefer_hotspots", true)
        set(value) { prefs.edit().putBoolean("prefer_hotspots", value).apply() }

    var showThumbnails: Boolean
        get() = prefs.getBoolean("show_thumbnails", true)
        set(value) { prefs.edit().putBoolean("show_thumbnails", value).apply() }

    var showCardBadges: Boolean
        get() = prefs.getBoolean("show_card_badges", true)
        set(value) { prefs.edit().putBoolean("show_card_badges", value).apply() }

    var controlsHideSeconds: Int
        get() = prefs.getInt("controls_hide_seconds", 6).coerceIn(3, 15)
        set(value) { prefs.edit().putInt("controls_hide_seconds", value.coerceIn(3, 15)).apply() }

    fun resetPlayerSettings() {
        clearLastParameters()
        prefs.edit()
            .remove("remember_parameters")
            .remove("background_playback")
            .remove("swipe_controls")
            .remove("default_quality")
            .remove("default_speed")
            .remove("long_press_speed")
            .remove("remember_position")
            .remove("auto_play_next")
            .remove("show_pause_indicator")
            .remove("show_playback_stats")
            .remove("show_buffering")
            .remove("preview_count")
            .remove("preview_seconds")
            .remove("card_preview_enabled")
            .remove("prefer_hotspots")
            .remove("show_thumbnails")
            .remove("show_card_badges")
            .remove("controls_hide_seconds")
            .apply()
    }

    // Poster grid: 2 columns by default on phones, matching the Web default.
    var gridColumns: Int
        get() = prefs.getInt("grid_columns", 2).coerceIn(1, 2)
        set(value) { prefs.edit().putInt("grid_columns", value.coerceIn(1, 2)).apply() }

    // 海报墙分页：每页 20/30/40/50 部/篇。
    var pageSize: Int
        get() = prefs.getInt("page_size", 30).let { if (it in listOf(20, 30, 40, 50)) it else 30 }
        set(value) { prefs.edit().putInt("page_size", if (value in listOf(20, 30, 40, 50)) value else 30).apply() }

    var sortKey: String
        get() = prefs.getString("sort_key", "recent").orEmpty().ifEmpty { "recent" }
        set(value) { prefs.edit().putString("sort_key", value).apply() }

    var sortDirection: String
        get() = prefs.getString("sort_direction", "desc").orEmpty().ifEmpty { "desc" }
        set(value) { prefs.edit().putString("sort_direction", value).apply() }

    // 海报墙视图：单集 / 系列，与 Web 的 mv_view_mode 对齐。
    var viewMode: String
        get() = prefs.getString("view_mode", "videos").orEmpty().ifEmpty { "videos" }
        set(value) { prefs.edit().putString("view_mode", value).apply() }

    // 进入系列虚拟文件夹时带过去的筛选/排序状态。
    var seriesTagIds: String
        get() = prefs.getString("series_tag_ids", "").orEmpty()
        set(value) { prefs.edit().putString("series_tag_ids", value).apply() }

    var seriesMatchMode: String
        get() = prefs.getString("series_match_mode", "and").orEmpty().ifEmpty { "and" }
        set(value) { prefs.edit().putString("series_match_mode", value).apply() }

    var seriesUntagged: Boolean
        get() = prefs.getBoolean("series_untagged", false)
        set(value) { prefs.edit().putBoolean("series_untagged", value).apply() }

    var seriesSortKey: String
        get() = prefs.getString("series_sort_key", "recent").orEmpty().ifEmpty { "recent" }
        set(value) { prefs.edit().putString("series_sort_key", value).apply() }

    var seriesSortDirection: String
        get() = prefs.getString("series_sort_direction", "desc").orEmpty().ifEmpty { "desc" }
        set(value) { prefs.edit().putString("series_sort_direction", value).apply() }

    var seriesSortSeed: Int
        get() = prefs.getInt("series_sort_seed", 1)
        set(value) { prefs.edit().putInt("series_sort_seed", value).apply() }

    fun clearAuth() { prefs.edit().remove("jwt_token").apply() }

    companion object {
        val defaultQualities = listOf("direct", "2160p", "1080p", "720p", "480p")

        fun normalizeUrl(raw: String, mode: ConnectionMode = ConnectionMode.DDNS): String {
            val value = raw.trim().trimEnd('/')
            require(value.isNotEmpty()) { "请输入服务器地址" }
            val explicit = value.contains("://")
            val scheme = if (mode == ConnectionMode.LAN) "http" else "https"
            val url = (if (explicit) value else "$scheme://$value").toHttpUrlOrNull()
                ?: throw IllegalArgumentException("地址或端口无效")
            require(url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null) { "请输入服务器地址，不含账户、查询参数或片段" }
            val authority = value.substringBefore('/')
            val hasPort = if (authority.startsWith("[")) authority.contains("]:") else authority.contains(':')
            val result = if (!explicit && mode == ConnectionMode.LAN && !hasPort) url.newBuilder().port(8100).build() else url
            return result.toString().trimEnd('/')
        }
    }
}
