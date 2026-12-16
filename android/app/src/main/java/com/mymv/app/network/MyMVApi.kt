package com.mymv.app.network

import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

interface MyMVApi {
    @GET("api/media/hls/{id}/{quality}/{start}/index.m3u8")
    suspend fun openHls(@Path("id") id: Int, @Path("quality") quality: String,
                        @Path("start") start: Int, @Query("lease") lease: String): okhttp3.ResponseBody

    @DELETE("api/media/hls/{id}/{quality}/{start}")
    suspend fun stopHls(@Path("id") id: Int, @Path("quality") quality: String,
                        @Path("start") start: Int, @Query("lease") lease: String): OkResponse

    @GET("api/health")
    suspend fun health(): HealthResponse

    @GET("api/auth/status")
    suspend fun authStatus(): AuthStatusResponse

    @POST("api/auth/login")
    suspend fun login(@Body req: LoginRequest): TokenResponse

    @GET("api/videos")
    suspend fun listVideos(
        @Query("q") q: String = "",
        @Query("tag_ids") tagIds: String? = null,
        @Query("match_mode") matchMode: String = "and",
        @Query("untagged") untagged: Boolean = false,
        @Query("sort") sort: String = "recent",
        @Query("direction") direction: String = "desc",
        @Query("sort_tier") sortTier: String = "initials",
        @Query("seed") seed: Int = 0,
        @Query("limit") limit: Int? = null,
        @Query("offset") offset: Int = 0
    ): VideoListResponse

    @GET("api/videos/ids")
    suspend fun videoIds(
        @Query("q") q: String, @Query("tag_ids") tagIds: String?,
        @Query("match_mode") mode: String, @Query("untagged") untagged: Boolean
    ): List<Int>

    @GET("api/videos/random")
    suspend fun randomVideo(
        @Query("q") q: String = "",
        @Query("tag_ids") tagIds: String? = null,
        @Query("match_mode") matchMode: String = "and",
        @Query("untagged") untagged: Boolean = false
    ): VideoItem

    @GET("api/videos/{id}")
    suspend fun getVideo(@Path("id") id: Int): VideoItem

    @GET("api/media/thumb-info/{id}")
    suspend fun getThumbInfo(@Path("id") id: Int, @Query("schedule") schedule: Boolean = true): ThumbInfo

    @POST("api/videos/scan")
    suspend fun triggerScan(): Map<String, Any>

    @PUT("api/videos/{id}/progress")
    suspend fun updateProgress(
        @Path("id") id: Int,
        @Body req: ProgressUpdateRequest
    ): OkResponse

    @PUT("api/videos/{id}/release-date")
    suspend fun updateReleaseDate(
        @Path("id") id: Int,
        @Body req: ReleaseDateUpdateRequest
    ): ReleaseDateResponse

    @POST("api/videos/{videoId}/tags/{tagId}")
    suspend fun attachTag(
        @Path("videoId") videoId: Int,
        @Path("tagId") tagId: Int
    ): OkResponse

    @DELETE("api/videos/{videoId}/tags/{tagId}")
    suspend fun detachTag(
        @Path("videoId") videoId: Int,
        @Path("tagId") tagId: Int
    ): OkResponse

    @POST("api/videos/batch-tags")
    suspend fun batchTags(@Body req: BatchTagRequest): OkResponse

    @GET("api/series")
    suspend fun listSeries(
        @Query("q") q: String, @Query("tag_ids") tagIds: String?,
        @Query("match_mode") mode: String, @Query("untagged") untagged: Boolean,
        @Query("limit") limit: Int, @Query("offset") offset: Int
    ): SeriesListResponse

    @GET("api/series?compact=true")
    suspend fun seriesOptions(): SeriesOptionsResponse

    @GET("api/series/{id}")
    suspend fun getSeries(@Path("id") id: Int): SeriesDetail

    @PUT("api/series/{id}")
    suspend fun updateSeries(@Path("id") id: Int, @Body req: SeriesUpdateRequest): SeriesItem

    @DELETE("api/series/{id}")
    suspend fun deleteSeries(@Path("id") id: Int): SeriesDeleteResponse

    @POST("api/series/assign")
    suspend fun assignSeries(@Body req: SeriesAssignRequest): SeriesAssignResponse

    @POST("api/tags")
    suspend fun createTag(@Body req: TagCreateRequest): TagItem

    @POST("api/videos/{videoId}/hotspots")
    suspend fun createHotspot(
        @Path("videoId") videoId: Int,
        @Body req: HotspotCreateRequest
    ): HotspotItem

    @PUT("api/hotspots/{id}")
    suspend fun updateHotspot(
        @Path("id") id: Int,
        @Body req: HotspotUpdateRequest
    ): HotspotItem

    @DELETE("api/hotspots/{id}")
    suspend fun deleteHotspot(@Path("id") id: Int): OkResponse

    @GET("api/tags")
    suspend fun listTags(): TagListResponse

    @DELETE("api/tags/{id}")
    suspend fun deleteTag(@Path("id") id: Int): OkResponse
}
