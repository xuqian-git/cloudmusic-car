package com.cloudmusic.car.data

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.util.Log
import coil.request.ImageRequest
import com.cloudmusic.car.api.NeteaseClient
import com.cloudmusic.car.api.sized
import com.cloudmusic.car.player.PlayerHub
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.Request

/**
 * 切歌时在界面进程（真正加载封面的进程）主动请求一次当前封面，把结果写进 CloudArtwork 日志。
 * Coil 失败不打日志，而它的 EventListener、OkHttp 的 Interceptor 桌面共享库都没保留，只能用已保留的
 * Call / Request / Response 自己探（日志 1139/1144）。只读响应头，不下载整张图。
 * 下载通了还不显示时（日志 1145），再用封面加载器真加载一次，记下结果、位图尺寸和格式；
 * ErrorResult 也没保留，失败原因靠反射从结果里找 Throwable。
 */
internal object ArtworkProbe {
    private const val TAG = "CloudArtwork"
    private const val PX = 160
    private var scope: CoroutineScope? = null

    @Synchronized
    fun start(context: Context) {
        if (scope != null) return
        val appContext = context.applicationContext
        val s = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = s
        s.launch {
            PlayerHub.current
                .map { it?.album?.picUrl }
                .filterNotNull()
                .distinctUntilChanged()
                .collect { url ->
                    probe(url)
                    probeDecode(appContext, url)
                }
        }
    }

    @Synchronized
    fun stop() {
        scope?.cancel()
        scope = null
    }

    private fun probe(raw: String) {
        val url = raw.sized(PX) ?: return
        val started = System.currentTimeMillis()
        val request = runCatching { Request.Builder().url(url).build() }.getOrElse {
            Log.w(TAG, "probe bad_url scheme=${raw.substringBefore("://")} error=${it.javaClass.simpleName}")
            return
        }
        val host = request.url.host
        val scheme = request.url.scheme
        try {
            NeteaseClient.http.newCall(request).execute().use { response ->
                Log.i(
                    TAG,
                    "probe host=$host scheme=$scheme code=${response.code} " +
                        "type=${response.header("Content-Type")} len=${response.header("Content-Length")} " +
                        "ms=${System.currentTimeMillis() - started}",
                )
            }
        } catch (e: Exception) {
            val causes = generateSequence<Throwable>(e) { it.cause }.take(4)
                .joinToString(" <- ") { "${it.javaClass.simpleName}: ${it.message?.take(120)}" }
            Log.w(TAG, "probe host=$host scheme=$scheme failed ms=${System.currentTimeMillis() - started} error=$causes")
        }
    }

    private suspend fun probeDecode(context: Context, raw: String) {
        val url = raw.sized(PX) ?: return
        val started = System.currentTimeMillis()
        try {
            val result = MusicCache.imageLoader(context).execute(ImageRequest.Builder(context).data(url).build())
            val drawable = result.drawable
            val bitmap = (drawable as? BitmapDrawable)?.bitmap
            Log.i(
                TAG,
                "decode result=${result.javaClass.name} drawable=${drawable?.javaClass?.name} " +
                    "size=${drawable?.intrinsicWidth}x${drawable?.intrinsicHeight} " +
                    "bitmap=${bitmap?.width}x${bitmap?.height} config=${bitmap?.config} recycled=${bitmap?.isRecycled} " +
                    "ms=${System.currentTimeMillis() - started}" +
                    (if (drawable == null) " error=${describe(findThrowable(result))}" else ""),
            )
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.w(TAG, "decode crashed ms=${System.currentTimeMillis() - started} error=${describe(e)}")
        }
    }

    private fun findThrowable(result: Any): Throwable? = runCatching {
        result.javaClass.methods.firstOrNull { it.parameterCount == 0 && Throwable::class.java.isAssignableFrom(it.returnType) }
            ?.invoke(result) as? Throwable
    }.getOrNull()

    private fun describe(t: Throwable?): String = if (t == null) "null" else
        generateSequence(t) { it.cause }.take(4)
            .joinToString(" <- ") { "${it.javaClass.simpleName}: ${it.message?.take(120)}" }
}
