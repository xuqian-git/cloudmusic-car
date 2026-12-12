package com.kugoumusic.car.player

import android.os.Bundle
import com.kugoumusic.car.api.KuGouMusicApi
import com.kugoumusic.car.api.Track
import com.kugoumusic.car.data.AccountStore

/**
 * 跑跑语音点歌：桌面经媒体会话发来自定义命令 [COMMAND]（带回执），这里搜歌、换播放列表、开始放。
 * 三家青春版共用同一套协议（桌面 `com.carhome.voice.MusicVoice` 照这个发），改字段要三家一起改。
 *
 * 参数：[KIND] = song（[SONG] 必填、[ARTIST] 可选）/ artist（[ARTIST]）/ liked（我喜欢的音乐）/ daily（每日推荐）。
 * 回执：成功 [TITLE]、[ARTIST_OUT]；失败 [ERROR]（一句能直接播报的话）。
 */
internal object VoicePlay {
    const val COMMAND = "com.paopao.music.VOICE_PLAY"
    const val KIND = "kind"
    const val SONG = "song"
    const val ARTIST = "artist"
    const val TITLE = "title"
    const val ARTIST_OUT = "artist_out"
    const val ERROR = "error"

    private const val APP = "酷狗音乐"

    suspend fun run(args: Bundle): Bundle = runCatching { play(args) }.getOrElse {
        fail("${APP}没连上网络，稍后再试")
    }

    private suspend fun play(args: Bundle): Bundle {
        val song = args.getString(SONG).orEmpty().trim()
        val artist = args.getString(ARTIST).orEmpty().trim()
        return when (args.getString(KIND)) {
            "song" -> {
                if (song.isEmpty()) return fail("没听清要放哪首歌")
                val found = playable(KuGouMusicApi.searchSongs(listOf(song, artist).filter(String::isNotEmpty).joinToString(" "), 30))
                if (found.isEmpty()) return fail("${APP}里没找到${if (artist.isEmpty()) "" else "${artist}的"}《$song》")
                // 2026-12-12 用户定：歌名（带了歌手就连歌手）对不上就说没找到，不拿翻唱或别的歌凑数
                fun fits(t: Track) = artist.isEmpty() || byArtist(t, artist)
                val pick = found.firstOrNull { sameExact(it.name, song) && fits(it) }
                    ?: found.firstOrNull { same(it.name, song) && fits(it) }
                    ?: return fail("${APP}里没找到${if (artist.isEmpty()) "" else "${artist}的"}《$song》")
                start(found, pick, source = "搜索：$song")
            }
            "artist" -> {
                if (artist.isEmpty()) return fail("没听清要放谁的歌")
                val found = playable(KuGouMusicApi.searchSongs(artist, 50))
                val list = found.filter { byArtist(it, artist) }
                if (list.isEmpty()) return fail("${APP}里没找到${artist}的歌")
                start(list, list.first(), source = artist)
            }
            "liked" -> {
                needLogin()?.let { return it }
                val uid = AccountStore.profile.value?.userId ?: return fail("${APP}还没登录，先在${APP}里扫码登录")
                val liked = (AccountStore.playlists.value.takeIf { it.isNotEmpty() } ?: KuGouMusicApi.userPlaylists(uid))
                    .firstOrNull { it.isLikedSongs } ?: return fail("没找到「我喜欢的音乐」")
                val list = playable(KuGouMusicApi.playlistDetail(liked.id).tracks)
                if (list.isEmpty()) return fail("「我喜欢的音乐」里还没有能放的歌")
                start(list, list.first(), source = "我喜欢的音乐", sourceId = liked.id)
            }
            "daily" -> {
                needLogin()?.let { return it }
                val list = playable(KuGouMusicApi.dailySongs())
                if (list.isEmpty()) return fail("今天的每日推荐还没拿到")
                start(list, list.first(), source = "每日推荐")
            }
            else -> fail("${APP}不支持这个点歌方式")
        }
    }

    private fun needLogin(): Bundle? =
        if (AccountStore.loggedIn.value) null else fail("${APP}还没登录，先在${APP}里扫码登录")

    private fun playable(list: List<Track>) = list.filter { AccountStore.unplayableReason(it) == null }

    private fun start(list: List<Track>, pick: Track, source: String, sourceId: Long = 0): Bundle {
        PlayerHub.play(list, start = pick, source = source, sourceId = sourceId)
        return Bundle().apply {
            putString(TITLE, pick.name)
            putString(ARTIST_OUT, pick.artistNames)
        }
    }

    private fun norm(s: String) = s.replace(Regex("[（(].*?[）)]"), "").replace(Regex("[\\s·・.。，,!！?？'\"“”‘’]+"), "").lowercase()

    /** 歌名完全一致（去掉空格、标点、括号里的版本说明，大小写不敏感）。 */
    private fun sameExact(name: String, wanted: String) = norm(name) == norm(wanted)

    /** 歌名包含要找的（「晴天 - 现场版」这类），排在完全一致后面。 */
    private fun same(name: String, wanted: String): Boolean {
        val a = norm(name)
        val b = norm(wanted)
        return a == b || (b.length >= 2 && a.contains(b))
    }

    /** 歌手要有一位完全同名：「周杰伦♚」这类翻唱号不算周杰伦。 */
    private fun byArtist(t: Track, artist: String): Boolean {
        val wanted = norm(artist)
        return wanted.isNotEmpty() && t.artists.any { norm(it.name) == wanted }
    }

    private fun fail(message: String) = Bundle().apply { putString(ERROR, message) }
}
