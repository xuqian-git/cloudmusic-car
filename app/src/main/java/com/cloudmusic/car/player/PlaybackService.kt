package com.cloudmusic.car.player

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.media3.common.ForwardingPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.cloudmusic.car.MainActivity
import com.cloudmusic.car.api.LyricsParser
import com.paopao.music.nowplaying.KrcSource
import com.paopao.music.nowplaying.METADATA_KEY_KRC_LYRIC
import com.paopao.music.nowplaying.WordLyricsParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
/** 媒体会话服务：提供系统通知栏 / 锁屏 / 车机媒体中心的播放控制。 */
class PlaybackService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // 方向盘 / 通知栏的上一首、下一首也走 PlayerHub：单曲循环时照样能切，开了「手动切歌也淡入淡出」时一样叠
        val sessionPlayer = object : ForwardingPlayer(PlayerHub.player) {
            override fun seekToNext() = PlayerHub.next()
            override fun seekToNextMediaItem() = PlayerHub.next()
            override fun seekToPrevious() = PlayerHub.previous()
            override fun seekToPreviousMediaItem() = PlayerHub.previous()
        }
        session = MediaSession.Builder(this, sessionPlayer)
            .setSessionActivity(openApp)
            .build()
        scope.launch {
            PlayerHub.lyrics.collectLatest { lines ->
                val mediaSession = session ?: return@collectLatest
                val extras = Bundle(mediaSession.sessionExtras)
                extras.remove(METADATA_KEY_LYRIC)
                LyricsParser.toLrc(lines).takeIf(String::isNotEmpty)?.let {
                    extras.putString(METADATA_KEY_LYRIC, it)
                }
                extras.remove(METADATA_KEY_KRC_LYRIC)
                WordLyricsParser.toKrc(lines.map { KrcSource(it.timeMs, it.text, it.words) })
                    .takeIf(String::isNotEmpty)?.let { extras.putString(METADATA_KEY_KRC_LYRIC, it) }
                mediaSession.setSessionExtras(extras)
            }
        }
        scope.launch {
            PlayerHub.status.collectLatest { notice ->
                val mediaSession = session ?: return@collectLatest
                val extras = Bundle(mediaSession.sessionExtras)
                extras.remove(STATUS_TEXT)
                extras.remove(STATUS_KIND)
                notice?.let {
                    extras.putString(STATUS_TEXT, it.text)
                    extras.putString(STATUS_KIND, it.kind)
                }
                mediaSession.setSessionExtras(extras)
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = PlayerHub.player
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        // 播放器是进程级单例，这里只释放会话。
        scope.cancel()
        session?.release()
        session = null
        super.onDestroy()
    }

    private companion object {
        const val METADATA_KEY_LYRIC = "android.media.metadata.LYRIC"
        const val STATUS_TEXT = "com.paopao.music.STATUS_TEXT"
        const val STATUS_KIND = "com.paopao.music.STATUS_KIND"
    }
}
