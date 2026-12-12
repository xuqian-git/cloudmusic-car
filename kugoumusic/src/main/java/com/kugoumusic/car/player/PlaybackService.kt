package com.kugoumusic.car.player

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.media3.common.ForwardingPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.kugoumusic.car.MainActivity
import com.kugoumusic.car.data.AccountStore
import com.kugoumusic.car.api.LyricsParser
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
            .setCallback(likeCallback)
            .build()
        // 桌面首页音乐卡的红心：把「正在放的这首 + 是否已喜欢」挂在会话附加信息上，三样里哪样变了都重算
        scope.launch { PlayerHub.current.collectLatest { publishLike() } }
        scope.launch { AccountStore.likedIds.collectLatest { publishLike() } }
        scope.launch { AccountStore.loggedIn.collectLatest { publishLike() } }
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

    /** 桌面点红心：以自定义指令 [TOGGLE_LIKE] 送过来，带上点的时候那首歌的编号。 */
    private val likeCallback = object : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val base = super.onConnect(session, controller)
            if (!base.isAccepted) return base
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(base.availableSessionCommands.buildUpon().add(SessionCommand(TOGGLE_LIKE, Bundle.EMPTY)).add(SessionCommand(VoicePlay.COMMAND, Bundle.EMPTY)).build())
                .setAvailablePlayerCommands(base.availablePlayerCommands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (customCommand.customAction == VoicePlay.COMMAND) {
                // 跑跑语音点歌：搜完、换好列表再回执（桌面靠回执播报「播放 某某 的 某某」或失败原因）
                val result = SettableFuture.create<SessionResult>()
                scope.launch { result.set(SessionResult(SessionResult.RESULT_SUCCESS, VoicePlay.run(args))) }
                return result
            }
            if (customCommand.customAction != TOGGLE_LIKE) return super.onCustomCommand(session, controller, customCommand, args)
            val id = args.getLong("id")
            // 只认仍在放的那首：点下去的瞬间切了歌就不动，免得喜欢错歌
            if (AccountStore.loggedIn.value) {
                PlayerHub.current.value?.takeIf { it.id == id }?.let { AccountStore.toggleLike(it, PlayerHub::toast) }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    private fun publishLike() {
        val mediaSession = session ?: return
        val track = PlayerHub.current.value?.takeIf { AccountStore.loggedIn.value }
        val liked = track != null && track.id in AccountStore.likedIds.value
        val extras = mediaSession.sessionExtras
        val sameTrack = track != null && extras.containsKey(LIKE_TRACK) && extras.getLong(LIKE_TRACK) == track.id
        if (track == null && !extras.containsKey(LIKE_TRACK)) return
        if (sameTrack && extras.getBoolean(LIKED) == liked) return
        val next = Bundle(extras)
        next.remove(LIKE_TRACK)
        next.remove(LIKED)
        track?.let {
            next.putLong(LIKE_TRACK, it.id)
            next.putBoolean(LIKED, liked)
        }
        mediaSession.setSessionExtras(next)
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
        const val LIKE_TRACK = "com.paopao.music.LIKE_TRACK"
        const val LIKED = "com.paopao.music.LIKED"
        const val TOGGLE_LIKE = "nowplaying.toggleLike"
    }
}
