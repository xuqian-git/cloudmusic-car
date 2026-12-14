package com.cloudmusic.car.player

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.cloudmusic.car.data.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 歌曲之间淡入淡出：上一首的结尾和下一首的开头叠在一起，中间不停顿。
 *
 * 队列、媒体会话、歌词都跟着主播放器走，所以不换主播放器，而是让第二个播放器（副播放器）接手
 * 「上一首剩下的那几秒」：
 *
 * 1. 快到结尾时，副播放器提前把同一首歌准备好，停在交接点前一点；
 * 2. 到点后副播放器开始放，和主播放器用 [HANDOFF_MS] 毫秒把同一段声音从主交到副（两边放的是同一段，
 *    只差几十毫秒，听不出接缝）；
 * 3. 主播放器随即跳到下一首、从 0 音量淡入，副播放器把上一首的结尾淡出。
 *
 * 副播放器没准备好就什么都不做，主播放器照常放完再切，只是没有叠加。
 * 暂停、被电话打断、用户又切了歌时立刻收掉副播放器，把主播放器音量还原。
 */
@OptIn(UnstableApi::class)
internal class Crossfader(
    private val main: ExoPlayer,
    private val scope: CoroutineScope,
    private val buildAux: () -> ExoPlayer,
    /** 自动接到下一首前调一次：这次切歌算「上一首放完了」。 */
    private val onAutoAdvance: () -> Unit,
) {
    private var aux: ExoPlayer? = null
    private var armedId: String? = null
    private var failedId: String? = null
    private var fading = false
    private var expectedId: String? = null
    private var sawTransition = false
    private var watchJob: Job? = null
    private var fadeJob: Job? = null
    private var manualJob: Job? = null

    fun start() {
        main.addListener(mainListener)
        watchJob = scope.launch {
            while (true) delay(watch())
        }
    }

    fun release() {
        watchJob?.cancel()
        fadeJob?.cancel()
        manualJob?.cancel()
        main.removeListener(mainListener)
        runCatching { aux?.release() }
        aux = null
        main.volume = 1f
        fading = false
        armedId = null
    }

    private fun fadeMs(): Long = Settings.crossfadeSeconds.value * 1000L

    /** 看一眼离交接点还有多远；返回多久以后再看。 */
    private suspend fun watch(): Long {
        if (!Settings.crossfade.value) {
            if (fading) abort("disabled") else disarm()
            return IDLE_POLL_MS
        }
        if (fading || manualJob?.isActive == true || !main.isPlaying) return POLL_MS
        val item = main.currentMediaItem ?: return POLL_MS
        val duration = main.duration
        val fade = fadeMs()
        // 太短的歌、单曲循环、后面没有歌：不叠
        if (duration == C.TIME_UNSET || duration < fade * 3 || main.repeatMode == Player.REPEAT_MODE_ONE) return POLL_MS
        val next = main.nextMediaItemIndex
        if (next == C.INDEX_UNSET || next == main.currentMediaItemIndex) return POLL_MS
        // 播客不叠：结尾和开头往往是说话
        if (PlayerHub.isPodcast(item.mediaId) || PlayerHub.isPodcast(main.getMediaItemAt(next).mediaId)) {
            disarm()
            return POLL_MS
        }
        val handoffAt = duration - fade - END_GUARD_MS
        val remain = handoffAt - main.currentPosition
        // 已经拖进结尾那几秒了：这首不叠
        if (remain < -LATE_MS) return POLL_MS
        if (remain <= ARM_AHEAD_MS && armedId != item.mediaId && failedId != item.mediaId) {
            arm(item, handoffAt - HANDOFF_MS)
        }
        if (remain > NEAR_MS) return POLL_MS
        if (remain > HANDOFF_MS) delay(remain - HANDOFF_MS)
        if (main.currentMediaItem?.mediaId == item.mediaId && main.isPlaying && armedId == item.mediaId) {
            begin(next, fade, auto = true)
        }
        return POLL_MS
    }

    private fun aux(): ExoPlayer = aux ?: buildAux().also {
        it.addListener(auxListener)
        aux = it
    }

    private fun arm(item: MediaItem, positionMs: Long) {
        val player = aux()
        player.playWhenReady = false
        player.volume = 0f
        player.setMediaItem(item, positionMs.coerceAtLeast(0))
        player.prepare()
        armedId = item.mediaId
    }

    private fun disarm() {
        if (armedId == null) return
        armedId = null
        aux?.stop()
        aux?.clearMediaItems()
    }

    /**
     * 手动切歌（下一首 / 上一首）也叠一下。
     * @return true 表示已接手，调用方不用再切；false 表示这次不叠，调用方照常立刻切。
     */
    fun manualAdvance(targetIndex: Int): Boolean {
        if (!Settings.crossfade.value || !Settings.crossfadeManual.value) return false
        if (PlayerHub.isPodcast(main.currentMediaItem?.mediaId) || PlayerHub.isPodcast(main.getMediaItemAt(targetIndex).mediaId)) return false
        // 正在叠或正等着叠时又按了一次：别再叠，立刻切
        if (fading || manualJob?.isActive == true) {
            manualJob?.cancel()
            abort("manual_again")
            return false
        }
        val item = main.currentMediaItem ?: return false
        val duration = main.duration
        if (!main.isPlaying || duration == C.TIME_UNSET || targetIndex == main.currentMediaItemIndex) return false
        if (duration - main.currentPosition < MANUAL_MIN_TAIL_MS) return false
        manualJob = scope.launch {
            val deadline = System.currentTimeMillis() + MANUAL_WAIT_MS
            arm(item, main.currentPosition + MANUAL_LEAD_MS)
            var ready = false
            while (System.currentTimeMillis() < deadline) {
                val player = aux ?: break
                if (main.currentMediaItem?.mediaId != item.mediaId || !main.playWhenReady) break
                if (player.playbackState == Player.STATE_READY) {
                    val gap = player.currentPosition - main.currentPosition
                    if (gap in 0..MANUAL_SYNC_MS) {
                        ready = true
                        break
                    }
                    // 副播放器准备得慢，主播放器已经走过去了：往前再挪一点
                    if (gap < 0) player.seekTo(main.currentPosition + MANUAL_LEAD_MS)
                }
                delay(15)
            }
            if (ready) {
                val tail = duration - main.currentPosition - END_GUARD_MS
                begin(targetIndex, minOf(fadeMs(), MANUAL_FADE_MS, tail), auto = false)
            } else {
                // 等不到就不叠了，别让按键没反应
                disarm()
                if (main.currentMediaItem?.mediaId == item.mediaId) main.seekTo(targetIndex, 0)
            }
        }
        return true
    }

    private fun begin(nextIndex: Int, fade: Long, auto: Boolean) {
        val player = aux
        if (player == null || player.playbackState != Player.STATE_READY || fade < 500) {
            disarm()
            return
        }
        fading = true
        sawTransition = false
        expectedId = main.getMediaItemAt(nextIndex).mediaId
        fadeJob = scope.launch {
            // 交接：同一段声音从主播放器交到副播放器
            val tailStart = player.currentPosition
            player.volume = 0f
            player.play()
            val handoffSteps = (HANDOFF_MS / STEP_MS).toInt()
            for (i in 1..handoffSteps) {
                delay(STEP_MS)
                if (interrupted(beforeSwitch = true)) return@launch abort("handoff_interrupted")
                val t = i / handoffSteps.toFloat()
                player.volume = t
                main.volume = 1f - t
            }
            if (auto) onAutoAdvance()
            main.volume = 0f
            main.seekTo(nextIndex, 0)
            Log.i(TAG, "crossfade_start auto=$auto fade=$fade")
            // 上一首结尾淡出（按副播放器走了多远算）、下一首开头淡入（按主播放器真放出来多少算，缓冲慢也不丢开头）
            while (true) {
                delay(FADE_STEP_MS)
                if (interrupted(beforeSwitch = false)) return@launch abort("interrupted")
                val out = if (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING) {
                    ((player.currentPosition - tailStart) / fade.toFloat()).coerceIn(0f, 1f)
                } else {
                    1f
                }
                val into = (main.currentPosition / fade.toFloat()).coerceIn(0f, 1f)
                player.volume = cos(out * PI / 2).toFloat()
                main.volume = sin(into * PI / 2).toFloat()
                if (out >= 1f && into >= 1f) break
            }
            finish()
            Log.i(TAG, "crossfade_done")
        }
    }

    /** 该不该中途收掉：暂停了、被打断了、出错了，或者主播放器不在我们要它去的那首上。 */
    private fun interrupted(beforeSwitch: Boolean): Boolean {
        if (!main.playWhenReady || main.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) return true
        if (main.playerError != null) return true
        return !beforeSwitch && main.currentMediaItem?.mediaId != expectedId
    }

    private fun finish() {
        fading = false
        armedId = null
        expectedId = null
        aux?.stop()
        aux?.clearMediaItems()
        main.volume = 1f
    }

    private fun abort(why: String) {
        if (!fading) return
        Log.i(TAG, "crossfade_abort why=$why")
        fadeJob?.cancel()
        fadeJob = null
        finish()
    }

    private val mainListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (fading) {
                // 第一次切到目标那首是我们自己切的；别的都是用户或播放失败切走的
                if (!sawTransition && main.currentMediaItem?.mediaId == expectedId) sawTransition = true else abort("track_changed")
            } else if (manualJob?.isActive != true) {
                disarm()
            }
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            if (reason != Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) return
            // 队列变动很平常（每次切歌都会给当前这首补歌词信息）；只有正在放的那首真被换掉了才收
            val id = main.currentMediaItem?.mediaId
            if (fading) {
                if (sawTransition && id != expectedId) abort("queue_changed")
            } else if (manualJob?.isActive != true && id != armedId) {
                disarm()
            }
        }
    }

    private val auxListener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            Log.w(TAG, "aux_error code=${error.errorCode}")
            if (!fading) {
                failedId = armedId
                armedId = null
            }
        }
    }

    private companion object {
        const val TAG = "CloudFade"
        const val POLL_MS = 400L
        const val IDLE_POLL_MS = 2_000L
        /** 提前多久让副播放器准备。 */
        const val ARM_AHEAD_MS = 8_000L
        const val NEAR_MS = 900L
        const val LATE_MS = 300L
        /** 同一段声音从主交到副用多久。 */
        const val HANDOFF_MS = 150L
        const val STEP_MS = 15L
        const val FADE_STEP_MS = 40L
        /** 时长不一定准，结尾留一点余量。 */
        const val END_GUARD_MS = 200L
        const val MANUAL_LEAD_MS = 350L
        const val MANUAL_SYNC_MS = 40L
        const val MANUAL_WAIT_MS = 1_500L
        const val MANUAL_FADE_MS = 3_000L
        const val MANUAL_MIN_TAIL_MS = 4_000L
    }
}
