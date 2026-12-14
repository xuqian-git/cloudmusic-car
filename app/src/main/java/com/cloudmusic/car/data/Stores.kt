package com.cloudmusic.car.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.cloudmusic.car.api.NeteaseApi
import com.cloudmusic.car.api.NeteaseClient
import com.cloudmusic.car.api.Playlist
import com.cloudmusic.car.api.Profile
import com.cloudmusic.car.api.Track
import com.cloudmusic.car.player.PlayerHub
import com.cloudmusic.car.api.retryContentRead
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

enum class AudioQuality(val level: String, val label: String, val detail: String) {
    STANDARD("standard", "标准", "128k，最省流量"),
    EXHIGH("exhigh", "极高", "320k，推荐"),
    LOSSLESS("lossless", "无损", "FLAC，需 VIP"),
    HIRES("hires", "Hi-Res", "高解析，需 SVIP"),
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
        prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        _crossfade.value = prefs.getBoolean("crossfade", false)
        _crossfadeSeconds.value = prefs.getInt("crossfade_seconds", 5).takeIf { it in crossfadeChoices } ?: 5
        _crossfadeManual.value = prefs.getBoolean("crossfade_manual", false)
        _quality.value = AudioQuality.entries.firstOrNull { it.level == prefs.getString("quality", null) }
            ?: AudioQuality.EXHIGH
    }

    fun setQuality(q: AudioQuality) {
        if (_quality.value == q) return
        _quality.value = q
        prefs.edit().putString("quality", q.level).apply()
        PlayerHub.onQualityChanged()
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
        _loggedIn.value = NeteaseClient.isLoggedIn
        NeteaseClient.onSessionExpired = {
            scope.launch {
                clearAccount()
                PlayerHub.toast("网易云登录已过期，请重新扫码登录")
            }
        }
        if (_loggedIn.value) {
            requestRefresh()
        }
        // 进程常驻多日：每 10 分钟看一眼是否满 12 小时（休眠时 delay 不走，所以取地址前还会再查一次）
        scope.launch {
            while (true) {
                delay(10 * 60 * 1000L)
                NeteaseClient.refreshIfDue()
            }
        }
    }

    fun onLoginSucceeded() {
        NeteaseClient.markLoginFresh()
        _loggedIn.value = NeteaseClient.isLoggedIn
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
        if (refreshJob?.isActive == true || !_loggedIn.value) return
        refreshJob = scope.launch {
            _loadState.value = "loading"
            Log.i("CloudAccount", "load_start")
            try {
                NeteaseClient.refreshIfDue()
                val profile = retryContentRead { NeteaseApi.userAccount() }
                    ?: error("账号信息暂不可用")
                _profile.value = profile
                _playlists.value = retryContentRead(onFailure = { attempt, error ->
                    Log.w("CloudAccount", "playlists_failed attempt=$attempt type=${error.javaClass.simpleName}")
                }) { NeteaseApi.userPlaylists(profile.userId) }
                _loadState.value = "ready"
                Log.i("CloudAccount", "load_ready playlists=${_playlists.value.size}")
                try {
                    _likedIds.value = retryContentRead { NeteaseApi.likedTrackIds(profile.userId) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("CloudAccount", "liked_ids_failed type=${e.javaClass.simpleName}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _loadState.value = "error"
                Log.w("CloudAccount", "load_failed type=${e.javaClass.simpleName}")
            }
        }
    }

    fun logout() {
        scope.launch {
            NeteaseApi.logout()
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
                NeteaseApi.likeTrack(track.id, like)
            }.onFailure {
                _likedIds.update { ids -> if (like) ids - track.id else ids + track.id }
                onError(it.message ?: "操作失败")
            }
        }
    }

}
