package com.cloudmusic.car.data

import com.paopao.music.nowplaying.LyricWord
import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.SimpleCache
import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import coil.disk.DiskCache
import com.cloudmusic.car.api.LyricLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import com.cloudmusic.car.link.Codecs
import com.paopao.music.link.EngineLink

data class MusicCacheStats(
    val audioBytes: Long = 0,
    val imageBytes: Long = 0,
    val lyricBytes: Long = 0,
) {
    val totalBytes: Long get() = audioBytes + imageBytes + lyricBytes
}

/** Persistent, bounded cache shared by playback, artwork and lyrics. */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
@kotlin.OptIn(ExperimentalCoilApi::class)
object MusicCache {
    private const val GB = 1024L * 1024 * 1024
    /** 音乐缓存上限可选的几档（GB）；默认 2，最大 10。 */
    val audioLimitChoices = listOf(1, 2, 5, 10)
    private const val AUDIO_DEFAULT_GB = 2
    private val evictor = AdjustableLruEvictor(AUDIO_DEFAULT_GB * GB)
    private var limitPrefs: android.content.SharedPreferences? = null
    private val _audioLimitGb = MutableStateFlow(AUDIO_DEFAULT_GB)
    val audioLimitGb: StateFlow<Int> = _audioLimitGb.asStateFlow()

    /** 改上限：调小时马上把最久没听的删到新上限以内。 */
    suspend fun setAudioLimitGb(gb: Int) = withContext(Dispatchers.IO) {
        if (gb !in audioLimitChoices) return@withContext
        _audioLimitGb.value = gb
        limitPrefs?.edit()?.putInt("cache_max_gb", gb)?.apply()
        if (ownsAudio) runCatching { evictor.setMaxBytes(audio, gb * GB) }
        refreshStats()
    }
    private const val IMAGE_MAX_BYTES = 256L * 1024 * 1024
    private const val LOW_SPACE_BYTES = 1L * 1024 * 1024 * 1024
    private const val TARGET_FREE_BYTES = 2L * 1024 * 1024 * 1024

    private lateinit var root: File
    private lateinit var lyricDir: File
    private lateinit var artworkLoader: ImageLoader
    private var initialized = false
    /** 拆进程后：音频缓存、歌词只在引擎（:music）里开，图片缓存只在界面里开，各管各的目录。 */
    private val ownsAudio: Boolean get() = !EngineLink.isUi
    private val ownsImages: Boolean get() = !EngineLink.isEngine

    lateinit var audio: SimpleCache
        private set

    private val _stats = MutableStateFlow(MusicCacheStats())
    val stats: StateFlow<MusicCacheStats> = _stats.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        val appContext = context.applicationContext
        root = File(appContext.cacheDir, "cloudmusic").apply { mkdirs() }
        lyricDir = File(root, "lyrics").apply { mkdirs() }
        limitPrefs = appContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
        _audioLimitGb.value = limitPrefs!!.getInt("cache_max_gb", AUDIO_DEFAULT_GB).takeIf { it in audioLimitChoices } ?: AUDIO_DEFAULT_GB
        evictor.maxBytes = _audioLimitGb.value * GB
        if (ownsAudio) {
            audio = SimpleCache(
                File(root, "audio").apply { mkdirs() },
                evictor,
                StandaloneDatabaseProvider(appContext),
            )
        }
        if (ownsImages) artworkLoader = ImageLoader.Builder(appContext)
            .okHttpClient(com.cloudmusic.car.api.NeteaseClient.http)
            .diskCache {
                DiskCache.Builder()
                    .directory(File(root, "images"))
                    .maxSizeBytes(IMAGE_MAX_BYTES)
                    .build()
            }
            .crossfade(true)
            // 部分车机（日志 1145：高通 msmnile / A12）封面下载 200 却画不出来，硬件位图最可疑，统一用软件位图
            .allowHardware(false)
            .build()
        if (ownsImages) ArtworkProbe.start(appContext)
        initialized = true
        if (ownsAudio) _stats.value = snapshot()
    }

    /**
     * 车机存储快满时的保护，每首歌开始加载前在加载线程调用：剩余空间不到 1GB 就从最久没听的整首删，
     * 删到剩 2GB 为止（正要放的这首不删）。
     */
    @Synchronized
    fun ensureDiskRoom(keepKey: String?) {
        if (!initialized || !ownsAudio) return
        val dir = File(root, "audio")
        if (dir.usableSpace >= LOW_SPACE_BYTES) return
        val oldestFirst = runCatching {
            audio.keys.toList()
                .map { key -> key to (audio.getCachedSpans(key).maxOfOrNull { it.lastTouchTimestamp } ?: 0L) }
                .sortedBy { it.second }
        }.getOrDefault(emptyList())
        for ((key, _) in oldestFirst) {
            if (dir.usableSpace >= TARGET_FREE_BYTES) break
            if (key != keepKey) runCatching { audio.removeResource(key) }
        }
        _stats.value = snapshot()
    }

    /**
     * 功能包卸载/升级时由运行时调用。SimpleCache 的目录锁记在桌面进程共享的类上，
     * 不释放的话同一进程里新装的包再开这个目录会直接失败。
     */
    @Synchronized
    fun close() {
        if (!initialized) return
        if (ownsAudio) runCatching { audio.release() }
        ArtworkProbe.stop()
        initialized = false
    }

    fun imageLoader(context: Context): ImageLoader {
        init(context)
        return artworkLoader
    }

    fun readLyrics(trackId: Long): List<LyricLine>? = runCatching {
        val array = JSONArray(File(lyricDir, "$trackId.v3.json").readText())
        buildList {
            for (index in 0 until array.length()) {
                val item = array.getJSONObject(index)
                add(
                    LyricLine(
                        timeMs = item.getLong("time"),
                        text = item.getString("text"),
                        translation = item.optString("translation").takeIf { it.isNotEmpty() },
                        words = item.optJSONArray("words").toLyricWords(),
                    ),
                )
            }
        }
    }.getOrNull()

    fun writeLyrics(trackId: Long, lines: List<LyricLine>) {
        if (lines.isEmpty()) return
        val target = File(lyricDir, "$trackId.v3.json")
        val temp = File(lyricDir, "$trackId.tmp")
        val array = JSONArray().apply {
            lines.forEach { line ->
                put(
                    JSONObject()
                        .put("time", line.timeMs)
                        .put("text", line.text)
                        .put("translation", line.translation.orEmpty())
                        .apply { if (line.words.isNotEmpty()) put("words", line.words.toJson()) },
                )
            }
        }
        runCatching {
            temp.writeText(array.toString())
            check(temp.renameTo(target)) { "Unable to publish lyric cache" }
        }.onFailure { temp.delete() }
    }

    suspend fun refreshStats() = withContext(Dispatchers.IO) {
        if (EngineLink.isUi) {
            EngineLink.UiSide.fire(REFRESH_STATS)
            return@withContext
        }
        if (!initialized) return@withContext
        _stats.value = snapshot()
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        if (!initialized) return@withContext
        if (ownsImages) {
            artworkLoader.memoryCache?.clear()
            artworkLoader.diskCache?.clear()
        }
        if (EngineLink.isUi) {
            // 图片清完再让引擎清音频、歌词并重算统计（统计里的图片大小是引擎量目录量出来的）。
            runCatching { EngineLink.UiSide.call(CLEAR) }
            return@withContext
        }
        audio.keys.toList().forEach { key -> runCatching { audio.removeResource(key) } }
        lyricDir.listFiles().orEmpty().forEach(File::delete)
        _stats.value = snapshot()
    }

    private const val MIRROR_STATS = "cache.stats"
    private const val REFRESH_STATS = "cache.refreshStats"
    private const val CLEAR = "cache.clear"

    fun mirrorFromEngine() {
        EngineLink.UiSide.mirror(MIRROR_STATS, _stats, Codecs::stats)
    }

    fun serveToUi() {
        EngineLink.EngineSide.mirror(MIRROR_STATS, stats, Codecs::stats)
        EngineLink.EngineSide.command(REFRESH_STATS) { kotlinx.coroutines.runBlocking { refreshStats() }; null }
        EngineLink.EngineSide.command(CLEAR) { kotlinx.coroutines.runBlocking { clear() }; null }
    }

    private fun snapshot() = MusicCacheStats(
        audioBytes = audio.cacheSpace,
        imageBytes = File(root, "images").sizeOnDisk(),
        lyricBytes = lyricDir.sizeOnDisk(),
    )
}

fun formatCacheSize(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> "%.1f GB".format(bytes / (1024.0 * 1024 * 1024))
    bytes >= 1024L * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024))
    bytes >= 1024L -> "%.1f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}

private fun File.sizeOnDisk(): Long = when {
    isFile -> length()
    isDirectory -> listFiles().orEmpty().sumOf(File::sizeOnDisk)
    else -> 0L
}

/** 逐字片段存成 [文本, 起点, 终点] 三元组，省空间。 */
private fun List<LyricWord>.toJson(): JSONArray = JSONArray().apply {
    forEach { put(JSONArray().put(it.text).put(it.startMs).put(it.endMs)) }
}

private fun JSONArray?.toLyricWords(): List<LyricWord> {
    if (this == null) return emptyList()
    return (0 until length()).mapNotNull { i ->
        val w = optJSONArray(i) ?: return@mapNotNull null
        LyricWord(w.optString(0), w.optLong(1), w.optLong(2)).takeIf { it.text.isNotEmpty() }
    }
}

/**
 * 和 media3 自带的「最久没用的先删」一样，只是上限可以在运行中改（自带的那个上限写死在构造里）。
 */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
private class AdjustableLruEvictor(@Volatile var maxBytes: Long) : CacheEvictor {
    private val spans = java.util.TreeSet<CacheSpan> { a, b ->
        val byTime = a.lastTouchTimestamp.compareTo(b.lastTouchTimestamp)
        if (byTime != 0) byTime else a.compareTo(b)
    }
    private var currentSize = 0L

    override fun requiresCacheSpanTouches() = true
    override fun onCacheInitialized() = Unit

    override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
        if (length != androidx.media3.common.C.LENGTH_UNSET.toLong()) evict(cache, length)
    }

    @Synchronized
    override fun onSpanAdded(cache: Cache, span: CacheSpan) {
        spans.add(span)
        currentSize += span.length
        evict(cache, 0)
    }

    @Synchronized
    override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
        if (spans.remove(span)) currentSize -= span.length
    }

    override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {
        onSpanRemoved(cache, oldSpan)
        onSpanAdded(cache, newSpan)
    }

    fun setMaxBytes(cache: Cache, bytes: Long) {
        maxBytes = bytes
        // 缓存回调我们时是先拿缓存的锁再拿我们的锁，这里也按同样的顺序拿，免得互相等死
        synchronized(cache) { evict(cache, 0) }
    }

    @Synchronized
    private fun evict(cache: Cache, required: Long) {
        while (currentSize + required > maxBytes && spans.isNotEmpty()) cache.removeSpan(spans.first())
    }
}
