package com.mymv.app.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.UUID
import android.util.Log
import retrofit2.HttpException

/** One foreground player or preview owns the NAS transcode. Called on the UI thread. */
class HlsSessions(private val client: ApiClient) {
    class Request internal constructor(
        internal val api: MyMVApi, internal val id: Int, internal val quality: String,
        internal val start: Int, internal val url: String, internal val lease: String,
        internal val completed: (Result<String>) -> Unit
    )
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val transitions = Mutex()
    private var desired: Request? = null
    private var active: Request? = null

    fun open(id: Int, quality: String, start: Int, completed: (Result<String>) -> Unit): Request {
        val lease = UUID.randomUUID().toString().replace("-", "")
        val request = Request(client.getApi(), id, quality, start, client.hlsUrl(id, quality, start, lease), lease, completed)
        desired = request
        reconcile()
        return request
    }

    fun release(request: Request?) {
        if (request != null && desired === request) {
            desired = null
            reconcile()
        }
    }

    private fun reconcile() {
        scope.launch {
            transitions.withLock {
                if (active === desired) return@withLock
                val previous = active
                if (previous != null) {
                    try {
                        previous.api.stopHls(previous.id, previous.quality, previous.start, previous.lease)
                    } catch (e: IOException) {
                        Log.w("MyMV", "HLS cleanup unavailable")
                    } catch (e: HttpException) {
                        Log.w("MyMV", "HLS cleanup HTTP ${e.code()}")
                    }
                    active = null
                }
                val next = desired ?: return@withLock
                // Await creation before allowing DELETE, even if the card was closed during startup.
                val result = runCatching {
                    next.api.openHls(next.id, next.quality, next.start, next.lease).close()
                    active = next
                    next.url
                }
                if (desired === next) {
                    if (result.isFailure) desired = null
                    next.completed(result)
                }
            }
        }
    }
}
