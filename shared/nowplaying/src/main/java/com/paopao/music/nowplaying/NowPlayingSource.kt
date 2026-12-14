package com.paopao.music.nowplaying

import android.content.Context
import coil.ImageLoader
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * 三个音乐 App 共用的播放页。源码目录被网易云 / QQ 音乐 / 酷狗三个模块分别编进各自的 APK，
 * 各模块只需实现 [NowPlayingSource]，把自己的播放器、歌词与红心状态接进来。
 */
data class NowPlayingTrack(
    val id: Long,
    val title: String,
    val artists: String,
    val album: String,
    val coverUrl: String?,
    val durationMs: Long,
    /** 播客节目：没有歌词，歌词位置改放 [description]；不显示喜欢 / 加歌单 / 歌手 / 专辑。 */
    val podcast: Boolean = false,
    val description: String? = null,
)

/** 一个逐字片段，时间为歌曲内的绝对毫秒。 */
data class LyricWord(val text: String, val startMs: Long, val endMs: Long)

data class NowPlayingLyric(
    val timeMs: Long,
    val text: String,
    val translation: String?,
    /** 为空表示该源没有逐字数据，整句一次点亮。 */
    val words: List<LyricWord> = emptyList(),
)

data class NowPlayingQueueItem(val index: Int, val track: NowPlayingTrack)

/** 播放器按当前播放模式（顺序 / 单曲循环 / 随机）给出的上一首、下一首在队列中的索引；没有时为 null。 */
data class NowPlayingNeighbors(
    val previousIndex: Int?,
    val nextIndex: Int?,
)

/** 播放模式：顺序播放（列表循环）→ 单曲循环 → 随机播放。私人 FM 等电台队列不受它影响。 */
object PlayModes {
    const val SEQUENTIAL = 0
    const val REPEAT_ONE = 1
    const val SHUFFLE = 2
}

/**
 * 播放页封面下面那排歌曲操作（加歌单 / 歌手 / 专辑）交给各模块做：选歌单、跳页面都是模块自己的界面。
 * 参数是歌曲 id。不传这个对象时播放页不显示这排按钮。
 */
class NowPlayingActions(
    val addToPlaylist: (Long) -> Unit,
    val openArtist: (Long) -> Unit,
    val openAlbum: (Long) -> Unit,
    /** 播客节目封面下只放一个「播客主页」；不传就什么都不放。 */
    val openPodcast: ((Long) -> Unit)? = null,
)

interface NowPlayingSource {
    val current: StateFlow<NowPlayingTrack?>
    val isPlaying: StateFlow<Boolean>
    /** 按歌单原顺序排好的整条队列（随机模式下也不打乱）。 */
    val queue: StateFlow<List<NowPlayingQueueItem>>
    val isFm: StateFlow<Boolean>
    val sourceName: StateFlow<String?>
    /** [PlayModes] 中的值。 */
    val playMode: StateFlow<Int>
    /** 滑动切歌预览的上一首 / 下一首，与上一首 / 下一首按键实际切到的歌一致。 */
    val neighbors: StateFlow<NowPlayingNeighbors>
    val lyrics: StateFlow<List<NowPlayingLyric>>
    val likedIds: StateFlow<Set<Long>>

    fun positionMs(): Long
    fun durationMs(): Long

    fun togglePlay()
    fun next()
    /** 按钮语义：播放超过几秒时回到开头。 */
    fun previous()
    fun seekTo(ms: Long)
    fun jumpTo(index: Int)
    fun cyclePlayMode()
    fun fmTrash()
    fun toggleLike(trackId: Long)

    /** 按源的 CDN 规则取指定边长的封面地址。 */
    fun artworkUrl(url: String?, px: Int): String?
    fun imageLoader(context: Context): ImageLoader
}

/** 不需要协程作用域的派生 StateFlow：值按需计算，收集时去重。 */
fun <T, R> StateFlow<T>.mapState(transform: (T) -> R): StateFlow<R> = MappedStateFlow(this, transform)

private class MappedStateFlow<T, R>(
    private val upstream: StateFlow<T>,
    private val transform: (T) -> R,
) : StateFlow<R> {
    private var cachedIn: Any? = NONE
    private var cachedOut: Any? = null

    @Suppress("UNCHECKED_CAST")
    override val value: R
        get() {
            val input = upstream.value
            synchronized(this) {
                if (cachedIn !== input) {
                    cachedOut = transform(input)
                    cachedIn = input
                }
                return cachedOut as R
            }
        }

    override val replayCache: List<R> get() = listOf(value)

    override suspend fun collect(collector: FlowCollector<R>): Nothing {
        upstream.map { value }.distinctUntilChanged().collect(collector)
        awaitCancellation()
    }

    private companion object {
        val NONE = Any()
    }
}
