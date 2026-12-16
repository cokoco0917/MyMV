package com.mymv.app

import android.app.Application
import android.content.ComponentCallbacks2
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.mymv.app.data.ServerConfigStore
import com.mymv.app.network.ApiClient

/** Bound the poster cache on large heaps as well as low-memory phones. */
class MyMVApp : Application(), ImageLoaderFactory {
    val store by lazy { ServerConfigStore(this) }
    val apiClient by lazy { ApiClient(store) }
    private var loader: ImageLoader? = null

    override fun newImageLoader(): ImageLoader {
        val created = ImageLoader.Builder(this)
            .okHttpClient(apiClient.okHttpClient)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizeBytes(minOf(24 * 1024 * 1024, (Runtime.getRuntime().maxMemory() * 0.12).toInt()))
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(128L * 1024 * 1024)
                    .build()
            }
            .crossfade(true)
            .build()
        loader = created
        return created
    }

    override fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            loader?.memoryCache?.clear()
        }
        super.onTrimMemory(level)
    }
}
