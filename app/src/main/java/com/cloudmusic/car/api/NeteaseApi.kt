package com.cloudmusic.car.api

import com.paopao.music.nowplaying.WordLyricsParser
import com.cloudmusic.car.api.NeteaseClient.checked
import org.json.JSONArray
import org.json.JSONObject

/** 网易云音乐接口，对应 Kumone 的 NeteaseAPI.swift（只保留车机版用到的部分）。 */
object NeteaseApi {
    private val client = NeteaseClient

    private fun json(vararg pairs: Pair<String, Any?>) = JSONObject().apply {
        pairs.forEach { (k, v) -> put(k, v) }
    }

    // ---------- 登录 ----------

    // 网易云已不再认 weapi + type 1 的扫码结果，这里与 NeteaseCloudMusicApi 当前实现一致：eapi + type 3。
    suspend fun qrKey(): String =
        client.eapi("/login/qrcode/unikey", json("type" to 3)).checked().getString("unikey")

    fun qrLoginUrl(unikey: String) = "https://music.163.com/login?codekey=$unikey"

    /** 800 过期 · 801 等待扫码 · 802 已扫码待确认 · 803 成功（Cookie 通过 Set-Cookie 下发）。 */
    suspend fun qrCheck(unikey: String): Pair<Int, String> {
        val resp = client.eapi("/login/qrcode/client/login", json("key" to unikey, "type" to 3))
        return resp.optInt("code") to resp.optString("message")
    }

    /** 发登录验证码。走网页接口，带上「这是给登录用的」标记。 */
    suspend fun sendSmsCode(phone: String) {
        client.api("/sms/captcha/sent", mapOf("ctcode" to "86", "cellphone" to phone, "secrete" to "music_middleuser_pclogin")).checked()
    }

    /** 手机号 + 验证码登录；凭据随 Set-Cookie 下发。 */
    suspend fun loginCellphone(phone: String, captcha: String) {
        client.api(
            "/w/login/cellphone",
            mapOf("type" to "1", "https" to "true", "phone" to phone, "countrycode" to "86", "captcha" to captcha, "remember" to "true"),
        ).checked()
        if (!client.isLoggedIn) throw ApiException(-1, "登录失败，请重试")
    }

    suspend fun logout() {
        runCatching { client.weapi("/logout") }
        client.clearAuthCookies()
    }

    suspend fun userAccount(): Profile? {
        val p = client.weapi("/w/nuser/account/get").checked().optJSONObject("profile") ?: return null
        return Profile(p.optLong("userId"), p.optString("nickname"), p.optStringOrNull("avatarUrl"), p.optInt("vipType"))
    }

    // ---------- 资料库 ----------

    suspend fun userPlaylists(uid: Long): List<Playlist> =
        client.weapi("/user/playlist", json("uid" to uid, "limit" to 1000, "offset" to 0, "includeVideo" to true))
            .checked().optJSONArray("playlist").objects().map(Playlist::parse)

    suspend fun likedTrackIds(uid: Long): Set<Long> {
        val ids = client.weapi("/song/like/get", json("uid" to uid)).checked().optJSONArray("ids") ?: JSONArray()
        return (0 until ids.length()).map { ids.optLong(it) }.toSet()
    }

    suspend fun likeTrack(id: Long, like: Boolean) {
        client.weapi("/radio/like?alg=itembased&trackId=$id&time=3", json("trackId" to id, "like" to like)).checked()
    }

    suspend fun playRecords(uid: Long): List<Track> =
        client.weapi("/v1/play/record", json("uid" to uid, "type" to 0)).checked()
            .optJSONArray("allData").objects().mapNotNull { it.optJSONObject("song")?.let(Track::parse) }

    /**
     * 真正的「最近播放」：按最后一次播放的时间排，账号下所有设备都算。
     * （/v1/play/record 其实是按次数排的听歌排行，见 [playRanking]。）
     */
    suspend fun recentSongs(limit: Int = 300): List<Track> =
        client.eapi("/play-record/song/list", json("limit" to limit)).checked()
            .optJSONObject("data")?.optJSONArray("list").objects()
            .mapNotNull { it.optJSONObject("data")?.let(Track::parse) }
            .filter { it.id > 0 }.distinctBy { it.id }

    class PlayRecord(val track: Track, val playCount: Int)

    /** 听歌排行：本周 / 所有时间，按播放次数排。 */
    suspend fun playRanking(uid: Long, week: Boolean): List<PlayRecord> =
        client.eapi("/v1/play/record", json("uid" to uid, "type" to if (week) 1 else 0)).checked()
            .optJSONArray(if (week) "weekData" else "allData").objects()
            .mapNotNull { item -> item.optJSONObject("song")?.let { PlayRecord(Track.parse(it), item.optInt("playCount")) } }

    /** 收藏的专辑。 */
    suspend fun subscribedAlbums(limit: Int = 500): List<AlbumInfo> =
        client.eapi("/album/sublist", json("limit" to limit, "offset" to 0, "total" to true))
            .checked().optJSONArray("data").objects().map(AlbumInfo::parse)

    /** 关注的歌手。 */
    suspend fun subscribedArtists(limit: Int = 500): List<ArtistInfo> =
        client.eapi("/artist/sublist", json("limit" to limit, "offset" to 0, "total" to true))
            .checked().optJSONArray("data").objects().map(ArtistInfo::parse)

    class CloudDrive(val tracks: List<Track>, val usedBytes: Long, val maxBytes: Long)

    /** 我的音乐云盘（用户上传的歌曲）。分页拉取，最多 [maxTracks] 首。 */
    suspend fun cloudDrive(maxTracks: Int = 3000): CloudDrive {
        val tracks = mutableListOf<Track>()
        var used = 0L
        var max = 0L
        var offset = 0
        while (offset < maxTracks) {
            val resp = client.weapi("/v1/cloud/get", json("limit" to 500, "offset" to offset)).checked()
            // size / maxSize 有时是数字、有时是字符串
            used = resp.optString("size").toLongOrNull() ?: used
            max = resp.optString("maxSize").toLongOrNull() ?: max
            val page = resp.optJSONArray("data").objects()
            for (item in page) {
                val song = item.optJSONObject("simpleSong") ?: continue
                // 云盘歌曲属于用户自己，始终可播放
                tracks += Track.parse(song, Privilege(song.optLong("id"), fee = 0, pl = 1, st = 0, cs = true))
            }
            if (page.isEmpty() || !resp.optBoolean("hasMore")) break
            offset += page.size
        }
        return CloudDrive(tracks, used, max)
    }

    // ---------- 推荐 ----------

    suspend fun recommendResource(): List<Playlist> =
        client.weapi("/v1/discovery/recommend/resource").checked().optJSONArray("recommend").objects().map(Playlist::parse)

    suspend fun personalizedPlaylists(limit: Int = 30): List<Playlist> =
        client.weapi("/personalized/playlist", json("limit" to limit, "total" to true, "n" to 1000))
            .checked().optJSONArray("result").objects().map(Playlist::parse)

    /** 首页「推荐新歌」。 */
    suspend fun personalizedNewSongs(limit: Int = 10): List<Track> =
        client.weapi("/personalized/newsong", json("type" to "recommend", "limit" to limit, "areaId" to 0))
            .checked().optJSONArray("result").objects().mapNotNull { it.optJSONObject("song")?.let { song -> Track.parse(song) } }

    suspend fun dailySongs(): List<Track> {
        val data = client.weapi("/v3/discovery/recommend/songs").checked().optJSONObject("data") ?: return emptyList()
        return Track.parseList(data.optJSONArray("dailySongs"), data.optJSONArray("privileges"))
    }

    suspend fun personalFm(): List<Track> =
        Track.parseList(client.weapi("/v1/radio/get").checked().optJSONArray("data"), null)

    suspend fun fmTrash(id: Long) {
        client.weapi("/radio/trash/add?alg=RT&songId=$id&time=25", json("songId" to id)).checked()
    }

    /** 心动模式：以一首歌为种子生成队列。 */
    suspend fun intelligenceList(songId: Long, playlistId: Long): List<Track> =
        client.weapi(
            "/playmode/intelligence/list",
            json(
                "songId" to songId, "type" to "fromPlayOne", "playlistId" to playlistId,
                "startMusicId" to songId, "count" to 1,
            ),
        ).checked().optJSONArray("data").objects().mapNotNull { it.optJSONObject("songInfo")?.let(Track::parse) }

    suspend fun toplists(): List<Playlist> =
        client.eapi("/toplist").checked().optJSONArray("list").objects().map(Playlist::parse)

    // ---------- 发现：歌单广场 / 新碟 / 歌手 / 专辑（接口与 Kumone 一致，都走 eapi） ----------

    /** 歌单广场里某个分类的热门歌单。 */
    suspend fun topPlaylists(category: String, limit: Int = 60, offset: Int = 0): List<Playlist> =
        client.eapi("/playlist/list", json("cat" to category, "order" to "hot", "limit" to limit, "offset" to offset, "total" to true))
            .checked().optJSONArray("playlists").objects().map(Playlist::parse)

    /** 精品歌单。 */
    suspend fun highQualityPlaylists(limit: Int = 60): List<Playlist> =
        client.eapi("/playlist/highquality/list", json("cat" to "全部", "limit" to limit, "lasttime" to 0, "total" to true))
            .checked().optJSONArray("playlists").objects().map(Playlist::parse)

    /** 新碟上架。area：ALL 全部 / ZH 华语 / EA 欧美 / KR 韩国 / JP 日本。 */
    suspend fun newAlbums(area: String = "ALL", limit: Int = 60): List<AlbumInfo> =
        client.eapi("/album/new", json("area" to area, "limit" to limit, "offset" to 0, "total" to true))
            .checked().optJSONArray("albums").objects().map(AlbumInfo::parse)

    class AlbumDetail(val info: AlbumInfo, val tracks: List<Track>)

    suspend fun albumDetail(id: Long): AlbumDetail {
        val resp = client.eapi("/v1/album/$id").checked()
        val info = AlbumInfo.parse(resp.getJSONObject("album"))
        // 专辑接口里每首歌的专辑信息常常不带封面，用专辑自己的补上
        val tracks = Track.parseList(resp.optJSONArray("songs"), null).map {
            if (it.album.picUrl != null) it else it.copy(album = Album(info.id, info.name, info.picUrl))
        }
        return AlbumDetail(info, tracks)
    }

    class ArtistDetail(val info: ArtistInfo, val hotSongs: List<Track>)

    suspend fun artistDetail(id: Long): ArtistDetail {
        val resp = client.eapi("/v1/artist/$id").checked()
        return ArtistDetail(ArtistInfo.parse(resp.getJSONObject("artist")), Track.parseList(resp.optJSONArray("hotSongs"), null))
    }

    suspend fun artistAlbums(id: Long, limit: Int = 100): List<AlbumInfo> =
        client.eapi("/artist/albums/$id", json("limit" to limit, "offset" to 0, "total" to true))
            .checked().optJSONArray("hotAlbums").objects().map(AlbumInfo::parse)

    /** 歌手榜。 */
    suspend fun topArtists(limit: Int = 100): List<ArtistInfo> =
        client.eapi("/toplist/artist", json("type" to 1, "limit" to limit, "offset" to 0, "total" to true))
            .checked().optJSONObject("list")?.optJSONArray("artists").objects().map(ArtistInfo::parse)

    /** 相似歌手（要登录）。 */
    suspend fun similarArtists(id: Long): List<ArtistInfo> =
        client.eapi("/discovery/simiArtist", json("artistid" to id)).checked().optJSONArray("artists").objects().map(ArtistInfo::parse)

    // ---------- 歌单 ----------

    class PlaylistDetail(val playlist: Playlist, val description: String?, val tracks: List<Track>, val subscribed: Boolean = false)

    // ---------- 收藏 / 关注 / 加歌 ----------

    suspend fun subscribePlaylist(id: Long, on: Boolean) {
        client.eapi("/playlist/${if (on) "subscribe" else "unsubscribe"}", json("id" to id)).checked()
    }

    suspend fun subscribeAlbum(id: Long, on: Boolean) {
        client.eapi("/album/${if (on) "sub" else "unsub"}", json("id" to id)).checked()
    }

    /** 这张专辑收藏了没有（专辑详情里不带，要另问）。 */
    suspend fun albumSubscribed(id: Long): Boolean =
        client.eapi("/album/detail/dynamic", json("id" to id)).checked().optBoolean("isSub")

    /** 关注走网页接口：走加密接口关注会被拒（-460）。 */
    suspend fun followArtist(id: Long, on: Boolean) {
        client.api("/artist/${if (on) "sub" else "unsub"}", mapOf("artistId" to id.toString(), "artistIds" to "[$id]")).checked()
    }

    /** 把歌加进自己的歌单。@return false 表示歌单里已经有了。 */
    suspend fun addToPlaylist(playlistId: Long, trackId: Long): Boolean {
        val resp = client.eapi(
            "/playlist/manipulate/tracks",
            json("op" to "add", "pid" to playlistId, "trackIds" to "[$trackId]", "imme" to "true"),
        )
        // 502：歌单里已有这首
        if (resp.optInt("code", 200) == 502) return false
        resp.checked()
        return true
    }

    /** 歌单详情。/v6/playlist/detail 只带第一页歌曲，其余按 trackIds 分批补全（最多 [maxTracks] 首）。 */
    suspend fun playlistDetail(id: Long, maxTracks: Int = 3000): PlaylistDetail {
        val resp = client.weapi("/v6/playlist/detail", json("id" to id, "n" to 100_000, "s" to 8)).checked()
        val p = resp.getJSONObject("playlist")
        val tracks = Track.parseList(p.optJSONArray("tracks"), resp.optJSONArray("privileges")).toMutableList()
        val allIds = p.optJSONArray("trackIds").objects().map { it.optLong("id") }
        val remaining = allIds.drop(tracks.size).take((maxTracks - tracks.size).coerceAtLeast(0))
        for (chunk in remaining.chunked(500)) {
            tracks += runCatching { songDetails(chunk) }.getOrNull() ?: break
        }
        return PlaylistDetail(Playlist.parse(p), p.optStringOrNull("description"), tracks, p.optBoolean("subscribed"))
    }

    suspend fun songDetails(ids: List<Long>): List<Track> {
        if (ids.isEmpty()) return emptyList()
        val c = ids.joinToString(",", "[", "]") { "{\"id\":$it}" }
        val resp = client.weapi("/v3/song/detail", json("c" to c)).checked()
        return Track.parseList(resp.optJSONArray("songs"), resp.optJSONArray("privileges"))
    }

    // ---------- 播放 ----------

    class SongUrl(val url: String?, val isTrial: Boolean, val level: String?, val type: String?, val bitrate: Int)

    /** 阻塞调用，供播放器的 DataSource 在加载线程里解析真实地址。 */
    fun songUrlBlocking(id: Long, level: String): SongUrl {
        val payload = json("ids" to "[$id]", "level" to level, "encodeType" to "flac")
        if (level == "sky") payload.put("immerseType", "c51")
        val item = client.eapiBlocking("/song/enhance/player/url/v1", payload).checked()
            .optJSONArray("data").objects().firstOrNull()
        return SongUrl(
            url = item?.optStringOrNull("url")?.replace("http://", "https://"),
            isTrial = item?.has("freeTrialInfo") == true && !item.isNull("freeTrialInfo"),
            level = item?.optStringOrNull("level"),
            type = item?.optStringOrNull("type"),
            bitrate = item?.optInt("br", -1) ?: -1,
        )
    }

    suspend fun lyric(id: Long): List<LyricLine> {
        // 新版接口带 YRC 逐字歌词；失败时退回老接口的逐行歌词
        val v1 = runCatching {
            client.eapi("/song/lyric/v1", json("id" to id, "cp" to false, "lv" to 0, "tv" to 0, "rv" to 0, "kv" to 0, "yv" to 0, "ytv" to 0, "yrv" to 0))
        }.getOrNull()?.takeIf { it.optJSONObject("lrc") != null || it.optJSONObject("yrc") != null }
        val resp = v1 ?: client.weapi("/song/lyric", json("id" to id, "lv" to -1, "kv" to -1, "tv" to -1, "rv" to -1))
        val lrc = resp.optJSONObject("lrc")?.optString("lyric").orEmpty()
        val tlyric = resp.optJSONObject("tlyric")?.optString("lyric").orEmpty()
        val lines = LyricsParser.merge(lrc, tlyric)
        val yrc = WordLyricsParser.parseYrc(resp.optJSONObject("yrc")?.optString("lyric").orEmpty())
        return WordLyricsParser.attach(
            lines, yrc,
            timeOf = { it.timeMs },
            textOf = { it.text },
            withWords = { line, w -> line.copy(timeMs = w.timeMs, text = w.text, words = w.words) },
            create = { LyricLine(it.timeMs, it.text, null, it.words) },
        ) ?: lines
    }

    /** 写入"最近播放"（startplay）与听歌排行（play）。 */
    suspend fun scrobble(action: String, trackId: Long, sourceId: Long, seconds: Long = 0) {
        val body = if (action == "startplay") {
            json("id" to trackId, "type" to "song", "mainsite" to "1", "mainsiteWeb" to "1", "content" to "id=$sourceId")
        } else {
            json(
                "download" to 0, "end" to "playend", "id" to trackId, "sourceId" to sourceId.toString(),
                "time" to seconds, "type" to "song", "wifi" to 0, "source" to "list",
                "mainsite" to "1", "mainsiteWeb" to "1", "content" to "id=$sourceId",
            )
        }
        val logs = JSONArray().put(json("action" to action, "json" to body)).toString()
        runCatching { client.eapi("/feedback/weblog", json("logs" to logs), mapOf("os" to "osx")) }
    }

    // ---------- 搜索 ----------

    suspend fun searchSongs(keywords: String, limit: Int = 50): List<Track> {
        val result = client.eapi(
            "/cloudsearch/pc",
            json("s" to keywords, "type" to 1, "limit" to limit, "offset" to 0, "total" to true),
        ).checked().optJSONObject("result")
        return Track.parseList(result?.optJSONArray("songs"), null)
    }

    suspend fun searchPlaylists(keywords: String, limit: Int = 40): List<Playlist> {
        val result = client.eapi(
            "/cloudsearch/pc",
            json("s" to keywords, "type" to 1000, "limit" to limit, "offset" to 0, "total" to true),
        ).checked().optJSONObject("result")
        return result?.optJSONArray("playlists").objects().map(Playlist::parse)
    }

    suspend fun searchArtists(keywords: String, limit: Int = 30): List<ArtistInfo> {
        val result = client.eapi(
            "/cloudsearch/pc",
            json("s" to keywords, "type" to 100, "limit" to limit, "offset" to 0, "total" to true),
        ).checked().optJSONObject("result")
        return result?.optJSONArray("artists").objects().map(ArtistInfo::parse)
    }

    suspend fun searchAlbums(keywords: String, limit: Int = 40): List<AlbumInfo> {
        val result = client.eapi(
            "/cloudsearch/pc",
            json("s" to keywords, "type" to 10, "limit" to limit, "offset" to 0, "total" to true),
        ).checked().optJSONObject("result")
        return result?.optJSONArray("albums").objects().map(AlbumInfo::parse)
    }

    /** 搜索联想：边输入边给几个可以直接点的词（歌手名、歌名、专辑名），失败就当没有。 */
    suspend fun searchSuggest(keywords: String): List<String> = runCatching {
        val result = client.eapi("/search/suggest/web", json("s" to keywords)).optJSONObject("result") ?: return@runCatching emptyList()
        val artists = result.optJSONArray("artists").objects().map { it.optString("name") }
        val songs = result.optJSONArray("songs").objects().map { song ->
            val artist = (song.optJSONArray("artists") ?: song.optJSONArray("ar")).objects().firstOrNull()?.optString("name").orEmpty()
            (song.optString("name") + " " + artist).trim()
        }
        val albums = result.optJSONArray("albums").objects().map { it.optString("name") }
        (artists + songs + albums).filter { it.isNotBlank() }.distinct().take(8)
    }.getOrDefault(emptyList())

    suspend fun searchDefaultKeyword(): String? =
        runCatching { client.eapi("/search/defaultkeyword/get").optJSONObject("data")?.optStringOrNull("showKeyword") }
            .getOrNull()

    // ---------- 播客 ----------

    class Page<T>(val items: List<T>, val hasMore: Boolean, val total: Int? = null)

    /** 精选播客（登没登录都给）。 */
    suspend fun recommendedRadios(): List<PodcastRadio> =
        client.eapi("/djradio/recommend/v1", json()).checked().optJSONArray("djRadios").objects().map(PodcastRadio::parse)

    /** 热门播客，分页。 */
    suspend fun hotRadios(limit: Int = 30, offset: Int = 0): Page<PodcastRadio> {
        val r = client.eapi("/djradio/hot/v1", json("limit" to limit, "offset" to offset)).checked()
        return Page(r.optJSONArray("djRadios").objects().map(PodcastRadio::parse), r.optBoolean("hasMore"), r.optIntOrNull("count"))
    }

    /** 我订阅的播客（要登录）。 */
    suspend fun subscribedRadios(limit: Int = 300, offset: Int = 0): List<PodcastRadio> =
        client.eapi("/djradio/get/subed", json("limit" to limit, "offset" to offset, "total" to true))
            .checked().optJSONArray("djRadios").objects().map { PodcastRadio.parse(it).copy(subscribed = true) }

    suspend fun radioDetail(id: Long): PodcastRadio =
        PodcastRadio.parse(client.eapi("/djradio/v2/get", json("id" to id)).checked().getJSONObject("data"))

    /** 一档播客的节目，默认新的在前。 */
    suspend fun radioPrograms(radio: PodcastRadio?, radioId: Long, ascending: Boolean, limit: Int = 50, offset: Int = 0): Page<Track> {
        val r = client.eapi(
            "/dj/program/byradio",
            json("radioId" to radioId, "limit" to limit, "offset" to offset, "asc" to ascending),
        ).checked()
        return Page(r.optJSONArray("programs").objects().mapNotNull { parseProgram(it, radio) }, r.optBoolean("more"), r.optIntOrNull("count"))
    }

    suspend fun subscribeRadio(id: Long, on: Boolean) {
        client.eapi(if (on) "/djradio/sub" else "/djradio/unsub", json("id" to id)).checked()
    }

    suspend fun searchRadios(keywords: String, limit: Int = 30): List<PodcastRadio> =
        client.eapi(
            "/cloudsearch/pc",
            json("s" to keywords, "type" to 1009, "limit" to limit, "offset" to 0, "total" to true),
        ).checked().optJSONObject("result")?.optJSONArray("djRadios").objects().map(PodcastRadio::parse)
}
