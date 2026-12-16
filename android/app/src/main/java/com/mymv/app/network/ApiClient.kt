package com.mymv.app.network

import com.mymv.app.data.ServerConfigStore
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import java.util.concurrent.TimeUnit

class ApiClient(private val store: ServerConfigStore) {
    val hlsSessions = HlsSessions(this)

    @Volatile
    private var cachedBaseUrl: String = ""

    @Volatile
    private var cachedApi: MyMVApi? = null

    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .addNetworkInterceptor(Interceptor { chain ->
            val reqBuilder = chain.request().newBuilder().removeHeader("Authorization")
            val token = store.jwtToken
            val active = store.serverUrl.toHttpUrlOrNull()
            val target = chain.request().url
            if (token.isNotEmpty() && active != null && target.scheme == active.scheme &&
                target.host == active.host && target.port == active.port &&
                target.encodedPath.startsWith(active.encodedPath.trimEnd('/') + "/api/")) {
                reqBuilder.addHeader("Authorization", "Bearer $token")
            }
            chain.proceed(reqBuilder.build())
        })
        .build()

    @Synchronized
    fun getApi(overrideBaseUrl: String? = null): MyMVApi {
        val base = ServerConfigStore.normalizeUrl(overrideBaseUrl ?: store.serverUrl)
        require(base.isNotEmpty()) { "DDNS server URL is not configured" }
        val retrofitBase = "$base/"
        if (cachedApi != null && cachedBaseUrl == retrofitBase) {
            return cachedApi!!
        }
        val retrofit = Retrofit.Builder()
            .baseUrl(retrofitBase)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
        val api = retrofit.create(MyMVApi::class.java)
        cachedBaseUrl = retrofitBase
        cachedApi = api
        return api
    }

    fun mediaSourceFactory(traffic: PlaybackTraffic? = null): DefaultMediaSourceFactory {
        val factory = OkHttpDataSource.Factory(okHttpClient)
        if (traffic != null) factory.setTransferListener(traffic)
        return DefaultMediaSourceFactory(factory)
    }

    private fun mediaUrl(path: String) = ServerConfigStore.normalizeUrl(store.serverUrl) + path

    fun coverUrl(videoId: Int) = mediaUrl("/api/media/cover/$videoId")
    fun seriesCoverUrl(seriesId: Int) = mediaUrl("/api/media/series-cover/$seriesId")
    fun thumbSpriteUrl(videoId: Int) = mediaUrl("/api/media/thumb-sprite/$videoId")
    fun streamUrl(videoId: Int) = mediaUrl("/api/media/stream/$videoId")
    fun hlsUrl(videoId: Int, quality: String, startSec: Int, lease: String) =
        mediaUrl("/api/media/hls/$videoId/$quality/${maxOf(0, startSec)}/index.m3u8?lease=$lease")
}
