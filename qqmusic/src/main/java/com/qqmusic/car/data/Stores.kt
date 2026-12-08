package com.qqmusic.car.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.util.Log
import com.qqmusic.car.link.Codecs
import com.paopao.music.link.EngineLink
import com.qqmusic.car.api.QQMusicApi
import com.qqmusic.car.api.QQMusicClient
import com.qqmusic.car.api.Playlist
import com.qqmusic.car.api.Profile
import com.qqmusic.car.api.Track
import com.qqmusic.car.player.PlayerHub
import com.qqmusic.car.api.retryContentRead
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

enum class AudioQuality(val level: String, val label: String, val detail: String) {
    STANDARD("standard", "标准", "128k，最省流量"),
    EXHIGH("exhigh", "HQ", "MP3 320k，推荐"),
    LOSSLESS("lossless", "SQ 无损", "FLAC，视歌曲与权益"),
    MASTER("master", "臻品母带", "24Bit/192kHz，视歌曲与权益"),
}

object Settings {
    private lateinit var prefs: SharedPreferences
    private val _quality = MutableStateFlow(AudioQuality.EXHIGH)
    val quality: StateFlow<AudioQuality> = _quality.asStateFlow()

    /** 歌曲之间淡入淡出：开关、叠几秒、手动切歌时要不要也叠。 */
    private val _crossfade = MutableStateFlow(false)
    val crossfade: StateFlow<Boolean> = _crossfade.asStateFlow()
    private val _crossfadeSeconds = MutableStateFlow(5)
    val crossfadeSeconds: StateFlow<Int> = _crossfadeSeconds.asStateFlow()
    private val _crossfadeManual = MutableStateFlow(false)
    val crossfadeManual: StateFlow<Boolean> = _crossfadeManual.asStateFlow()
    val crossfadeChoices = listOf(3, 5, 8, 12)

    fun setCrossfade(on: Boolean) {
        _crossfade.value = on
        prefs.edit().putBoolean("crossfade", on).apply()
    }

    fun setCrossfadeSeconds(seconds: Int) {
        _crossfadeSeconds.value = seconds
        prefs.edit().putInt("crossfade_seconds", seconds).apply()
    }

    fun setCrossfadeManual(on: Boolean) {
        _crossfadeManual.value = on
        prefs.edit().putBoolean("crossfade_manual", on).apply()
    }

    fun init(context: Context) {
        prefs = context.getSharedPreferences("qqmusic_settings", Context.MODE_PRIVATE)
        _crossfade.value = prefs.getBoolean("crossfade", false)
        _crossfadeSeconds.value = prefs.getInt("crossfade_seconds", 5).takeIf { it in crossfadeChoices } ?: 5
        _crossfadeManual.value = prefs.getBoolean("crossfade_manual", false)
        _quality.value = AudioQuality.entries.firstOrNull { it.level == prefs.getString("quality", null) }
            ?: AudioQuality.EXHIGH
    }

    fun setQuality(q: AudioQuality) {
        if (_quality.value == q) return
        Log.i("QQPlayer", "quality_change level=${q.level} side=${if (EngineLink.isUi) "ui" else "engine"}")
        _quality.value = q
        if (EngineLink.isUi) {
            EngineLink.UiSide.fire(SET_QUALITY, Bundle().apply { putString("level", q.level) })
            return
        }
        prefs.edit().putString("quality", q.level).apply()
        PlayerHub.onQualityChanged()
    }

    private const val MIRROR_QUALITY = "settings.quality"
    private const val SET_QUALITY = "settings.setQuality"

    /** 界面进程：音质由引擎持有，这里只收镜像。 */
    fun mirrorFromEngine() {
        EngineLink.UiSide.mirror(MIRROR_QUALITY, _quality) { level ->
            AudioQuality.entries.firstOrNull { it.level == level } ?: AudioQuality.EXHIGH
        }
    }

    fun serveToUi() {
        EngineLink.EngineSide.mirror(MIRROR_QUALITY, quality) { it.level }
        EngineLink.EngineSide.command(SET_QUALITY) { args ->
            val level = args.getString("level")
            AudioQuality.entries.firstOrNull { it.level == level }?.let { q -> EngineLink.EngineSide.onMain { setQuality(q) } }
            null
        }
    }
}

/** 登录状态、用户信息、红心列表与歌单。 */
object AccountStore {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _loggedIn = MutableStateFlow(false)
    val loggedIn: StateFlow<Boolean> = _loggedIn.asStateFlow()

    private val _profile = MutableStateFlow<Profile?>(null)
    val profile: StateFlow<Profile?> = _profile.asStateFlow()

    private val _likedIds = MutableStateFlow<Set<Long>>(emptySet())
    val likedIds: StateFlow<Set<Long>> = _likedIds.asStateFlow()

    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    // Mirrored separately from data so an empty result cannot mean loading forever.
    private val _loadState = MutableStateFlow("idle")
    val loadState: StateFlow<String> = _loadState.asStateFlow()
    private var refreshJob: Job? = null

    val likedPlaylist: Playlist? get() = _playlists.value.firstOrNull { it.isLikedSongs }
    val vipType: Int get() = _profile.value?.vipType ?: 0

    fun init() {
        _loggedIn.value = QQMusicClient.isLoggedIn
        QQMusicClient.onSessionExpired = {
            scope.launch {
                clearAccount()
                PlayerHub.toast("QQ 音乐登录已过期，请重新扫码登录")
            }
        }
        if (_loggedIn.value) {
            requestRefresh()
        }
        // 进程常驻多日：每 10 分钟看一眼是否到期（休眠时 delay 不走，所以取地址前还会再查一次）
        scope.launch {
            while (true) {
                delay(10 * 60 * 1000L)
                QQMusicClient.refreshIfDue()
            }
        }
    }

    fun onLoginSucceeded() {
        if (EngineLink.isUi) {
            EngineLink.UiSide.fire(LOGIN_SUCCEEDED)
            return
        }
        QQMusicClient.markLoginFresh()
        _loggedIn.value = QQMusicClient.isLoggedIn
        requestRefresh()
    }

    private fun clearAccount() {
        refreshJob?.cancel()
        refreshJob = null
        _loadState.value = "idle"
        _profile.value = null
        _playlists.value = emptyList()
        _likedIds.value = emptySet()
        _loggedIn.value = false
    }

    fun requestRefresh() {
        if (EngineLink.isUi) {
            EngineLink.UiSide.fire(REFRESH)
            return
        }
        if (refreshJob?.isActive == true || !_loggedIn.value) return
        refreshJob = scope.launch {
            _loadState.value = "loading"
            Log.i("QQAccount", "load_start")
            try {
                QQMusicClient.refreshIfDue()
                val profile = retryContentRead { QQMusicApi.userAccount() }
                    ?: error("账号信息暂不可用")
                _profile.value = profile
                _playlists.value = retryContentRead(onFailure = { attempt, error ->
                    Log.w("QQAccount", "playlists_failed attempt=$attempt type=${error.javaClass.simpleName}")
                }) { QQMusicApi.userPlaylists(profile.userId) }
                _loadState.value = "ready"
                Log.i("QQAccount", "load_ready playlists=${_playlists.value.size}")
                try {
                    _likedIds.value = retryContentRead { QQMusicApi.likedTrackIds(profile.userId) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("QQAccount", "liked_ids_failed type=${e.javaClass.simpleName}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _loadState.value = "error"
                Log.w("QQAccount", "load_failed type=${e.javaClass.simpleName}")
            }
        }
    }

    fun logout() {
        if (EngineLink.isUi) {
            EngineLink.UiSide.fire(LOGOUT)
            return
        }
        scope.launch {
            QQMusicApi.logout()
            clearAccount()
        }
    }

    fun unplayableReason(track: Track): String? = track.unplayableReason(_loggedIn.value, vipType)

    /** 切换红心；先乐观更新，失败回滚。 */
    fun toggleLike(track: Track, onError: (String) -> Unit) {
        val like = track.id !in _likedIds.value
        _likedIds.update { if (like) it + track.id else it - track.id }
        scope.launch {
            runCatching {
                if (EngineLink.isUi) {
                    // 带上整首歌：红心接口要 songType，引擎的歌曲表里不一定有这首（例如列表里直接点的）。
                    EngineLink.UiSide.callAsync(SET_LIKE, Bundle().apply {
                        EngineLink.putText(this, Codecs.track(track).toString())
                        putBoolean("like", like)
                    })
                } else {
                    QQMusicApi.likeTrack(track.id, like)
                }
            }.onFailure {
                _likedIds.update { ids -> if (like) ids - track.id else ids + track.id }
                onError(it.message ?: "操作失败")
            }
        }
    }

    private const val LOGIN_SUCCEEDED = "account.loginSucceeded"
    private const val REFRESH = "account.refresh"
    private const val LOGOUT = "account.logout"
    private const val SET_LIKE = "account.setLike"

    /** 界面进程：登录态、资料、红心、歌单都由引擎持有，这里只收镜像。 */
    fun mirrorFromEngine() {
        EngineLink.UiSide.mirror("account.loadState", _loadState) { it }
        EngineLink.UiSide.mirror("account.loggedIn", _loggedIn) { it.toBoolean() }
        EngineLink.UiSide.mirror("account.profile", _profile, Codecs::profile)
        EngineLink.UiSide.mirror("account.likedIds", _likedIds, Codecs::ids)
        EngineLink.UiSide.mirror("account.playlists", _playlists, Codecs::playlists)
    }

    fun serveToUi() {
        EngineLink.EngineSide.mirror("account.loadState", loadState) { it }
        EngineLink.EngineSide.command(REFRESH) { EngineLink.EngineSide.onMain(::requestRefresh); null }
        EngineLink.EngineSide.mirror("account.loggedIn", loggedIn) { it.toString() }
        EngineLink.EngineSide.mirror("account.profile", profile, Codecs::profile)
        EngineLink.EngineSide.mirror("account.likedIds", likedIds, Codecs::ids)
        EngineLink.EngineSide.mirror("account.playlists", playlists, Codecs::playlists)
        EngineLink.EngineSide.command(LOGIN_SUCCEEDED) { EngineLink.EngineSide.onMain(::onLoginSucceeded); null }
        EngineLink.EngineSide.command(LOGOUT) { EngineLink.EngineSide.onMain(::logout); null }
        EngineLink.EngineSide.command(SET_LIKE) { args ->
            val track = Codecs.track(org.json.JSONObject(requireNotNull(EngineLink.readText(args))))
            val like = args.getBoolean("like")
            QQMusicApi.prepareQueuedTrack(track)
            _likedIds.update { if (like) it + track.id else it - track.id }
            runBlocking {
                runCatching { QQMusicApi.likeTrack(track.id, like) }.onFailure {
                    _likedIds.update { ids -> if (like) ids - track.id else ids + track.id }
                    throw it
                }
            }
            null
        }
    }
}
