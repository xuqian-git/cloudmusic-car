package com.cloudmusic.car.data

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
import java.net.Inet6Address
import java.net.InetAddress

/**
 * 切歌时在界面进程（真正加载封面的进程）主动请求一次当前封面，把结果写进 CloudArtwork 日志。
 * Coil 失败不打日志，而它的 EventListener、OkHttp 的 Interceptor 桌面共享库都没保留，只能用已保留的
 * Call / Request / Response 自己探（日志 1139/1144）。只读响应头，不下载整张图。
 * 下载通了还不显示时（日志 1145），再用封面加载器真加载一次，记下结果、位图尺寸和格式；
 * ErrorResult 也没保留，失败原因靠反射从结果里找 Throwable。
 * 车机自带网络加载不出、热点正常（日志 1145 之后用户反馈）：再记当前网络、DNS 结果，把整张图读完，
 * 并拿接口域名做对照，看是不是只有封面 CDN 不通或只通响应头。
 */
internal object ArtworkProbe {
    private const val TAG = "CloudArtwork"
    private const val PX = 160
    private const val CONTROL_URL = "https://music.163.com/favicon.ico"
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
                    Log.i(TAG, "net ${describeNetwork(appContext)}")
                    probe(url)
                    probe(CONTROL_URL)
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
        val url = if (raw == CONTROL_URL) raw else raw.sized(PX) ?: return
        val started = System.currentTimeMillis()
        val request = runCatching {
            Request.Builder().url(url).header("Cache-Control", "no-cache").build()
        }.getOrElse {
            Log.w(TAG, "probe bad_url scheme=${raw.substringBefore("://")} error=${it.javaClass.simpleName}")
            return
        }
        val host = request.url.host
        val scheme = request.url.scheme
        val dns = describeDns(host)
        var headersMs = -1L
        var firstByteMs = -1L
        var read = 0L
        try {
            NeteaseClient.http.newCall(request).execute().use { response ->
                headersMs = System.currentTimeMillis() - started
                val buffer = ByteArray(8 * 1024)
                response.body?.byteStream()?.use { input ->
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        if (firstByteMs < 0) firstByteMs = System.currentTimeMillis() - started
                        read += n
                    }
                }
                Log.i(
                    TAG,
                    "probe host=$host scheme=$scheme dns=$dns code=${response.code} " +
                        "type=${response.header("Content-Type")} len=${response.header("Content-Length")} read=$read " +
                        "headers_ms=$headersMs first_byte_ms=$firstByteMs total_ms=${System.currentTimeMillis() - started}",
                )
            }
        } catch (e: Exception) {
            Log.w(
                TAG,
                "probe host=$host scheme=$scheme dns=$dns failed read=$read headers_ms=$headersMs " +
                    "first_byte_ms=$firstByteMs total_ms=${System.currentTimeMillis() - started} error=${describe(e)}",
            )
        }
    }

    private fun describeDns(host: String): String = runCatching {
        val all = InetAddress.getAllByName(host)
        val v6 = all.count { it is Inet6Address }
        "v4:${all.size - v6},v6:$v6"
    }.getOrElse { "fail(${it.javaClass.simpleName})" }

    private fun describeNetwork(context: Context): String = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val network = cm.activeNetwork ?: return@runCatching "none"
        val caps = cm.getNetworkCapabilities(network)
        val transports = listOf(
            NetworkCapabilities.TRANSPORT_WIFI to "wifi",
            NetworkCapabilities.TRANSPORT_CELLULAR to "cellular",
            NetworkCapabilities.TRANSPORT_ETHERNET to "ethernet",
            NetworkCapabilities.TRANSPORT_VPN to "vpn",
            NetworkCapabilities.TRANSPORT_BLUETOOTH to "bluetooth",
        ).filter { caps?.hasTransport(it.first) == true }.joinToString("+") { it.second }.ifEmpty { "other" }
        val link = cm.getLinkProperties(network)
        "transport=$transports metered=${cm.isActiveNetworkMetered} " +
            "validated=${caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)} " +
            "proxy=${link?.httpProxy != null} private_dns=${link?.isPrivateDnsActive} mtu=${link?.mtu}"
    }.getOrElse { "error(${it.javaClass.simpleName})" }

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
