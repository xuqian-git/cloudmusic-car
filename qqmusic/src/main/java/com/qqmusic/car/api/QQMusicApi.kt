package com.qqmusic.car.api

import android.util.Base64
import android.util.Log
import com.paopao.music.link.EngineLink
import com.qqmusic.car.link.Codecs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

object QQMusicApi {
    private const val TAG = "QQSearch"
    private const val SEARCH_TYPE_SONG = 0
    private const val SEARCH_TYPE_SINGER = 1
    private const val SEARCH_TYPE_ALBUM = 2
    private const val SEARCH_TYPE_PLAYLIST = 3

    private val client = QQMusicClient
    private val tracks = ConcurrentHashMap<Long, Track>()
    /** 歌手 / 专辑的数字 id → 字符串编号。主页、专辑页的接口只认编号，界面里传来传去的是数字 id。 */
    private val singerMids = ConcurrentHashMap<Long, String>()
    private val albumMids = ConcurrentHashMap<Long, String>()
    /** 自己建的歌单：歌单 id → 目录号（往歌单里加歌要用目录号）。「我喜欢」固定是 201。 */
    private val playlistDirIds = ConcurrentHashMap<Long, Int>().apply { put(0L, 201) }
    /** 已收藏的别人的歌单 / 专辑（歌单页、专辑页上「已收藏」的状态从这里看）。 */
    @Volatile private var favPlaylistIds: Set<Long> = emptySet()
    @Volatile private var favAlbumIds: Set<Long>? = null

    /**
     * 先通知服务器退出再清本地（同 QQMusicApi 的 LoginServer.Logout）。只清本地的话服务器仍记着这台设备已登录，
     * 装过/重装过的设备越攒越多，最后新登录报 20279「登录设备数已达上限」。网络失败也照样清本地。
     */
    suspend fun logout() {
        if (client.isLoggedIn) runCatching { client.cgiAndroid("music.login.LoginServer", "Logout") }
        client.clearAuthCookies()
    }

    suspend fun userAccount(): Profile? {
        val auth = client.credential ?: return null
        val remote = runCatching {
            client.cgiAndroid(
                "music.UserInfo.userInfoServer", "GetLoginUserInfo",
            ).let { parseProfile(it, auth.musicId) }
        }.getOrNull()
        if (remote != null) {
            client.updateProfile(remote.nickname, remote.avatarUrl.orEmpty())
            return remote
        }
        return Profile(auth.musicId, auth.nickname.ifBlank { "QQ 音乐用户" }, auth.avatarUrl.ifBlank { null }, 0)
    }

    suspend fun userPlaylists(uid: Long): List<Playlist> {
        val auth = client.credential ?: return emptyList()
        val created = client.cgiAndroid(
            "music.musicasset.PlaylistBaseRead", "GetPlaylistByUin", JSONObject().put("uin", uid.toString()),
        )
        val createdItems = findArrays(created, "v_playlist", "playlist", "list").flatMap { it.objects() }
        // 自建列表里的创建者是字符串 uin，按接口语义直接记成自己；dirid 201 是「我喜欢」，已由下面的 liked 代表
        val mine = createdItems.filter { it.optInt("dirid", it.optInt("dirId")) != 201 }
            .map { item ->
                Playlist.parse(item).copy(creatorId = uid).also { p ->
                    item.optInt("dirid", item.optInt("dirId")).takeIf { it > 0 }?.let { playlistDirIds[p.id] = it }
                }
            }
        val favorites = runCatching {
            client.cgiAndroid(
                "music.musicasset.PlaylistFavRead", "CgiGetPlaylistFavInfo",
                JSONObject().put("uin", auth.encryptUin).put("offset", 0).put("size", 1000),
            )
        }
        val favItems = findArrays(favorites.getOrNull() ?: JSONObject(), "v_list", "v_playlist", "playlist", "list")
            .flatMap { it.objects() }
        val saved = favItems.map(Playlist::parse).filter { it.id > 0 && it.name.isNotBlank() }
        favPlaylistIds = saved.mapTo(mutableSetOf(), Playlist::id)
        val liked = Playlist(0, "我喜欢的音乐", null, 0, 0, uid, auth.nickname, 5)
        return (listOf(liked) + mine + saved).distinctBy(Playlist::id)
    }

    suspend fun likedTrackIds(uid: Long): Set<Long> = likedTracks().mapTo(mutableSetOf(), Track::id)

    suspend fun likeTrack(id: Long, like: Boolean) {
        val track = tracks[id] ?: error("歌曲信息已失效，请重新打开列表")
        val method = if (like) "AddSonglist" else "DelSonglist"
        client.cgiAndroid(
            "music.musicasset.PlaylistDetailWrite", method,
            JSONObject()
                .put("dirId", 201)
                .put("tid", 0)
                .put("bFmtUtf8", true)
                .put("v_songInfo", JSONArray().put(JSONObject().put("songId", id).put("songType", track.songType))),
        )
    }

    /** 最近播放记在引擎进程的 SharedPreferences 里（播放器在那边），界面进程读不到最新的，要问引擎。 */
    suspend fun playRecords(uid: Long): List<Track> {
        if (EngineLink.isUi) {
            return withContext(Dispatchers.IO) {
                register(Codecs.tracks(EngineLink.readText(client.engineCall(CMD_RECENT)) ?: "[]"))
            }
        }
        return QQRecentStore.load()
    }

    /** QQ 音乐没有按时间排的云端最近播放，界面会退回本机记录的 [playRecords]。 */
    suspend fun recentSongs(limit: Int = 300): List<Track> = emptyList()

    class PlayRecord(val track: Track, val playCount: Int)

    /** QQ 音乐没有公开的听歌排行接口，界面上不放这个入口。 */
    suspend fun playRanking(uid: Long, week: Boolean): List<PlayRecord> = emptyList()

    /** 收藏的专辑。 */
    suspend fun subscribedAlbums(limit: Int = 500): List<AlbumInfo> {
        val auth = client.credential ?: return emptyList()
        val data = client.cgiAndroid(
            "music.musicasset.AlbumFavRead", "CgiGetAlbumFavInfo",
            JSONObject().put("euin", auth.encryptUin).put("offset", 0).put("size", limit),
        )
        return registerAlbums(data.optJSONArray("v_list").objects().map(AlbumInfo::parse).filter { it.id != 0L })
            .also { list -> favAlbumIds = list.mapTo(mutableSetOf(), AlbumInfo::id) }
    }

    /** 关注的歌手。 */
    suspend fun subscribedArtists(limit: Int = 500): List<ArtistInfo> {
        val auth = client.credential ?: return emptyList()
        val data = client.cgiAndroid(
            "music.concern.RelationList", "GetFollowSingerList",
            JSONObject().put("HostUin", auth.encryptUin).put("From", 0).put("Size", limit),
        )
        return registerArtists(data.optJSONArray("List").objects().map { ArtistInfo.parse(it).copy(followed = true) }.filter { it.mid.isNotBlank() })
    }

    class CloudDrive(val tracks: List<Track>, val usedBytes: Long, val maxBytes: Long)
    /** QQ 音乐没有云盘，这一格放的是「新歌推荐」。 */
    suspend fun cloudDrive(maxTracks: Int = 3000) = CloudDrive(dailySongs().take(maxTracks), 0, 0)

    suspend fun recommendResource(): List<Playlist> = personalizedPlaylists(18)

    suspend fun personalizedPlaylists(limit: Int = 30): List<Playlist> {
        val data = client.cgi(
            "music.playlist.PlaylistSquare", "GetRecommendFeed",
            JSONObject().put("From", 0).put("Size", limit),
        )
        return data.optJSONArray("List").objects().mapNotNull { item ->
            item.optJSONObject("Playlist")?.optJSONObject("basic")?.let(Playlist::parse)
        }
    }

    suspend fun dailySongs(): List<Track> {
        val data = client.cgi("newsong.NewSongServer", "get_new_song_info", JSONObject().put("type", 5))
        return register(data.optJSONArray("songlist").objects().map(Track::parse))
    }

    suspend fun personalFm(): List<Track> {
        val data = client.cgi(
            "music.radioProxy.MbTrackRadioSvr", "get_radio_track",
            JSONObject().put("id", 99).put("num", 20).put("from", 0).put("scene", 0).put("song_ids", JSONArray()),
        )
        return register(data.optJSONArray("tracks").objects().map(Track::parse))
    }

    /** 首页「推荐新歌」：按收藏算出来的雷达推荐；没登录或接口不给就退回新歌榜。 */
    suspend fun personalizedNewSongs(limit: Int = 10): List<Track> {
        val radar = runCatching {
            client.cgi(
                "music.recommend.TrackRelationServer", "GetRadarSong",
                JSONObject().put("Page", 1).put("ReqType", 0).put("FavSongs", JSONArray()).put("EntranceSongs", JSONArray()),
            ).optJSONArray("VecSongs").objects().mapNotNull { it.optJSONObject("Track") }.map(Track::parse)
        }.onFailure { if (it is CancellationException) throw it }.getOrDefault(emptyList())
        return register(radar.ifEmpty { dailySongs() }.take(limit))
    }

    suspend fun fmTrash(id: Long) = Unit

    /** 心动模式：从这首歌延伸出相似的歌；拿不到就退回电台。 */
    suspend fun intelligenceList(songId: Long, playlistId: Long): List<Track> {
        val similar = runCatching {
            client.cgi("music.recommend.TrackRelationServer", "GetSimilarSongs", JSONObject().put("songid", songId))
                .optJSONArray("vecSong").objects().mapNotNull { it.optJSONObject("track") }.map(Track::parse)
        }.onFailure { if (it is CancellationException) throw it }.getOrDefault(emptyList())
        return if (similar.isNotEmpty()) register(similar) else personalFm()
    }

    // ---------- 歌单广场 / 新碟 / 歌手 / 专辑 ----------

    /** 歌单广场的分类：名字 → QQ 音乐的分类编号。 */
    val plazaCategories: List<Pair<String, Int>> = listOf(
        "官方" to 3317, "流行" to 3152, "经典" to 59, "情歌" to 71, "驾驶" to 3901, "摇滚" to 41, "民谣" to 48, "电子" to 45,
        "轻音乐" to 49, "说唱" to 42, "爵士" to 46, "古典" to 47, "影视" to 3201, "ACG" to 3202, "古风" to 61, "治愈" to 7,
        "粤语" to 146, "英语" to 3,
    )

    suspend fun topPlaylists(category: String, limit: Int = 60, offset: Int = 0): List<Playlist> {
        val id = plazaCategories.firstOrNull { it.first == category }?.second ?: plazaCategories.first().second
        val data = client.cgi(
            "playlist.PlayListCategoryServer", "get_category_content",
            JSONObject().put("caller", "0").put("category_id", id).put("size", limit).put("page", offset / limit.coerceAtLeast(1)).put("use_page", 1),
        )
        return data.optJSONObject("content")?.optJSONArray("v_item").objects()
            .mapNotNull { it.optJSONObject("basic") }.map(Playlist::parse).filter { it.id > 0 && it.name.isNotBlank() }
    }

    /** 广场第一格「推荐」。 */
    suspend fun highQualityPlaylists(limit: Int = 60): List<Playlist> = personalizedPlaylists(limit)

    /** 新碟上架。area：1 内地 / 2 港台 / 3 欧美 / 4 韩国 / 5 日本。 */
    suspend fun newAlbums(area: String = "1", limit: Int = 60): List<AlbumInfo> {
        val data = client.cgi(
            "newalbum.NewAlbumServer", "get_new_album_info",
            JSONObject().put("area", area.toIntOrNull() ?: 1).put("num", limit).put("start", 0),
        )
        return registerAlbums(data.optJSONArray("albums").objects().map(AlbumInfo::parse).filter { it.id != 0L })
    }

    class AlbumDetail(val info: AlbumInfo, val tracks: List<Track>)

    suspend fun albumDetail(id: Long): AlbumDetail {
        // 专辑接口数字 id、字符串编号都认
        fun key() = JSONObject().apply { albumMids[id]?.let { put("albumMid", it) } ?: put("albumId", id) }
        val detail = client.cgi("music.musichallAlbum.AlbumInfoServer", "GetAlbumDetail", key())
        val basic = detail.optJSONObject("basicInfo") ?: JSONObject()
        val singer = detail.optJSONObject("singer")?.optJSONArray("singerList").objects().firstOrNull()
        val songs = client.cgi(
            "music.musichallAlbum.AlbumSongList", "GetAlbumSongList",
            key().put("begin", 0).put("num", 300).put("order", 2),
        )
        val tracks = register(songs.optJSONArray("songList").objects().map { it.optJSONObject("songInfo") ?: it }.map(Track::parse))
        val parsed = AlbumInfo.parse(basic)
        val artistMid = singer?.optString("mid").orEmpty()
        val info = parsed.copy(
            id = id,
            artistId = ArtistInfo.artistKey(singer?.optLong("singerID") ?: 0, artistMid).takeIf { it != 0L } ?: parsed.artistId,
            artistName = singer?.optString("name").orEmpty().ifBlank { tracks.firstOrNull()?.artistNames.orEmpty() },
            size = songs.optInt("totalNum", tracks.size),
            artistMid = artistMid,
        )
        registerAlbums(listOf(info))
        if (artistMid.isNotBlank()) singerMids[info.artistId] = artistMid
        return AlbumDetail(info, tracks)
    }

    class ArtistDetail(val info: ArtistInfo, val hotSongs: List<Track>)

    private fun singerMid(id: Long): String = singerMids[id] ?: error("歌手信息已失效，请从歌曲或搜索重新进入")

    suspend fun artistDetail(id: Long): ArtistDetail {
        val mid = singerMid(id)
        val data = client.cgi(
            "musichall.song_list_server", "GetSingerSongList",
            JSONObject().put("singerMid", mid).put("order", 1).put("number", 60).put("begin", 0),
        )
        val songs = register(data.optJSONArray("songList").objects().map { it.optJSONObject("songInfo") ?: it }.map(Track::parse))
        val name = songs.asSequence().flatMap { it.artists.asSequence() }.firstOrNull { it.mid == mid }?.name
            ?: runCatching {
                client.cgiAndroid("music.UnifiedHomepage.UnifiedHomepageSrv", "GetHomepageHeader", JSONObject().put("SingerMid", mid))
                    .optJSONObject("Info")?.optJSONObject("Singer")?.optString("Name")
            }.getOrNull().orEmpty()
        val albumCount = runCatching { artistAlbumsRaw(mid, 1).optInt("total") }.getOrDefault(0)
        return ArtistDetail(ArtistInfo(id, name, singerPic(mid), albumCount, data.optInt("totalNum", songs.size), mid = mid), songs)
    }

    private suspend fun artistAlbumsRaw(mid: String, limit: Int): JSONObject = client.cgi(
        "music.musichallAlbum.AlbumListServer", "GetAlbumList",
        JSONObject().put("singerMid", mid).put("order", 1).put("number", limit).put("begin", 0),
    )

    suspend fun artistAlbums(id: Long, limit: Int = 100): List<AlbumInfo> =
        registerAlbums(artistAlbumsRaw(singerMid(id), limit).optJSONArray("albumList").objects().map(AlbumInfo::parse).filter { it.id != 0L })

    /** 歌手榜（QQ 音乐歌手库的默认排序，按热度）。 */
    suspend fun topArtists(limit: Int = 100): List<ArtistInfo> {
        val data = client.cgi(
            "music.musichallSinger.SingerList", "GetSingerListIndex",
            JSONObject().put("area", -100).put("sex", -100).put("genre", -100).put("index", -100).put("sin", 0).put("cur_page", 1),
        )
        return registerArtists(data.optJSONArray("singerlist").objects().map(ArtistInfo::parse).filter { it.mid.isNotBlank() }.take(limit))
    }

    suspend fun similarArtists(id: Long): List<ArtistInfo> {
        val data = client.cgi("music.SimilarSingerSvr", "GetSimilarSingerList", JSONObject().put("singerMid", singerMid(id)).put("number", 10))
        return registerArtists(data.optJSONArray("singerlist").objects().map(ArtistInfo::parse).filter { it.mid.isNotBlank() })
    }

    // ---------- 收藏 / 加歌 ----------

    /** QQ 音乐关注歌手的写接口没有可靠资料，界面上不放「关注」按钮；已关注的歌手在「我的」里能看。 */
    const val CAN_FOLLOW_ARTIST = false
    const val CAN_SUBSCRIBE_ALBUM = true
    const val HAS_SIMILAR_ARTISTS = true

    suspend fun followArtist(id: Long, on: Boolean) {
        error("QQ 音乐暂不支持在车机上关注歌手")
    }

    suspend fun subscribePlaylist(id: Long, on: Boolean) {
        val auth = client.credential ?: error("请先登录")
        val data = client.cgiAndroid(
            "music.musicasset.PlaylistFavWrite", if (on) "FavPlaylist" else "CancelFavPlaylist",
            JSONObject().put("uin", auth.encryptUin).put("v_playlistId", JSONArray().put(id)),
        )
        if (data.optInt("result") != 0) error("操作没有成功，请稍后再试")
        favPlaylistIds = if (on) favPlaylistIds + id else favPlaylistIds - id
    }

    suspend fun subscribeAlbum(id: Long, on: Boolean) {
        client.cgiAndroid(
            "music.musicasset.AlbumFavWrite", if (on) "FavAlbum" else "CancelFavAlbum",
            JSONObject().put("v_albumId", JSONArray().put(id)),
        )
        favAlbumIds = favAlbumIds?.let { if (on) it + id else it - id }
    }

    /** 这张专辑收藏了没有：QQ 音乐不能单问，看收藏专辑列表里有没有。 */
    suspend fun albumSubscribed(id: Long): Boolean {
        val known = favAlbumIds ?: run {
            subscribedAlbums()
            favAlbumIds.orEmpty()
        }
        return id in known
    }

    /** 把歌加进自己的歌单（[playlistId] 为 0 是「我喜欢」）。 */
    suspend fun addToPlaylist(playlistId: Long, trackId: Long): Boolean {
        val track = tracks[trackId] ?: error("歌曲信息已失效，请重新打开列表")
        val dirId = playlistDirIds[playlistId] ?: error("这个歌单不能加歌，请到「我的」里刷新后再试")
        client.cgiAndroid(
            "music.musicasset.PlaylistDetailWrite", "AddSonglist",
            JSONObject()
                .put("dirId", dirId)
                .put("tid", playlistId)
                .put("bFmtUtf8", true)
                .put("v_songInfo", JSONArray().put(JSONObject().put("songId", trackId).put("songType", track.songType))),
        )
        return true
    }

    suspend fun toplists(): List<Playlist> {
        val data = client.cgi("music.musicToplist.Toplist", "GetAll")
        return data.optJSONArray("group").objects().flatMap { group ->
            group.optJSONArray("toplist").objects().map { top ->
                Playlist(
                    id = top.optLong("topId"),
                    name = top.optString("title"),
                    coverUrl = top.toplistCoverUrl(),
                    trackCount = top.optInt("totalNum"),
                    playCount = top.optLong("listenNum"),
                    creatorId = 0,
                    creatorName = "QQ 音乐",
                    specialType = -1,
                    subtitle = top.optStringOrNull("updateTips"),
                )
            }
        }
    }

    class PlaylistDetail(val playlist: Playlist, val description: String?, val tracks: List<Track>, val subscribed: Boolean = false)

    suspend fun playlistDetail(id: Long, maxTracks: Int = 3000): PlaylistDetail {
        if (id == 0L && EngineLink.isUi) {
            // 「我喜欢」要用凭证里的 encryptUin / musicId，凭证只在引擎里：整份交给引擎取。
            return withContext(Dispatchers.IO) {
                Codecs.playlistDetail(EngineLink.readText(client.engineCall(CMD_LIKED_DETAIL)) ?: error("QQ 音乐返回为空"))
                    .also { register(it.tracks) }
            }
        }
        if (id == 0L) {
            val liked = likedTracks()
            return PlaylistDetail(
                Playlist(0, "我喜欢的音乐", liked.firstOrNull()?.coverUrl, liked.size, 0, client.credential?.musicId ?: 0, "", 5),
                null,
                liked,
            )
        }
        if (id in 1..999) return topDetail(id, maxTracks)
        val data = client.cgi(
            "music.srfDissInfo.DissInfo", "CgiGetDiss",
            JSONObject()
                .put("disstid", id).put("dirid", 0).put("tag", true)
                .put("song_begin", 0).put("song_num", maxTracks).put("userinfo", true)
                .put("orderlist", true).put("onlysonglist", false),
        )
        val info = data.optJSONObject("dirinfo") ?: JSONObject().put("id", id).put("title", "歌单")
        return PlaylistDetail(
            Playlist.parse(info), info.optStringOrNull("desc"), register(data.optJSONArray("songlist").objects().map(Track::parse)),
            subscribed = id in favPlaylistIds,
        )
    }

    private suspend fun topDetail(id: Long, maxTracks: Int): PlaylistDetail {
        val data = client.cgi(
            "music.musicToplist.Toplist", "GetDetail",
            JSONObject().put("topId", id).put("offset", 0).put("num", maxTracks).put("withTags", true),
        )
        val info = data.optJSONObject("data") ?: JSONObject().put("topId", id).put("title", "排行榜")
        val playlist = Playlist(
            id, info.optString("title"), info.toplistCoverUrl(), info.optInt("totalNum"),
            info.optLong("listenNum"), 0, "QQ 音乐", -1, info.optStringOrNull("updateTips"),
        )
        return PlaylistDetail(playlist, info.optStringOrNull("intro"), register(data.optJSONArray("songInfoList").objects().map(Track::parse)))
    }

    suspend fun songDetails(ids: List<Long>): List<Track> = ids.mapNotNull(tracks::get)

    class SongUrl(val url: String?, val isTrial: Boolean)

    fun songUrlBlocking(id: Long, level: String): SongUrl {
        val track = tracks[id] ?: return SongUrl(null, false)
        val (prefix, extension) = qqFileFormat(level)
        val filename = "$prefix${track.mediaMid}$extension"
        val auth = client.credential
        // 登录/续签拿到的是安卓 App 身份的 musickey，取地址也得用 App 身份；网页身份会被当游客，只剩免费歌有地址（日志 833）
        val data = client.cgiAndroidBlocking(
            "music.vkey.GetVkey", "UrlGetVkey",
            JSONObject()
                .put("uin", auth?.musicId?.toString().orEmpty())
                .put("filename", JSONArray().put(filename))
                .put("guid", deviceGuid())
                .put("songmid", JSONArray().put(track.mid))
                .put("songtype", JSONArray().put(track.songType))
                .put("ctx", 0),
        )
        val info = data.optJSONArray("midurlinfo")?.optJSONObject(0)
        val purl = info?.optString("purl").orEmpty()
        if (purl.isBlank()) {
            Log.i("QQPlayer", "vkey_empty id=$id level=$level result=${info?.optInt("result")} errtype=${info?.optString("errtype")} uiAlert=${info?.optInt("uiAlert")} msg=${data.optString("msg")}")
        }
        val base = data.optJSONArray("sip")?.optString(0).orEmpty().ifBlank { "https://isure.stream.qqmusic.qq.com/" }
        return SongUrl(purl.takeIf(String::isNotBlank)?.let { base.replace("http://", "https://") + it }, info?.optString("opi30surl").orEmpty().isNotBlank())
    }

    suspend fun lyric(id: Long): List<LyricLine> {
        val track = tracks[id] ?: return emptyList()
        val mid = URLEncoder.encode(track.mid, "UTF-8")
        val root = client.getJson("https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid=$mid&format=json&nobase64=1")
        return LyricsParser.merge(root.optString("lyric"), root.optString("trans"))
    }

    private const val CMD_RECENT = "api.playRecords"
    private const val CMD_LIKED_DETAIL = "api.likedDetail"

    /** 引擎侧：界面进程里读不到凭证 / 本地记录的那几个接口。 */
    fun serveToUi() {
        val engine = EngineLink.EngineSide
        engine.command(CMD_RECENT) { EngineLink.text(Codecs.tracks(QQRecentStore.load())) }
        engine.command(CMD_LIKED_DETAIL) {
            EngineLink.text(Codecs.playlistDetail(kotlinx.coroutines.runBlocking { playlistDetail(0) }))
        }
    }

    suspend fun scrobble(action: String, trackId: Long, sourceId: Long, seconds: Long = 0) = Unit

    fun remember(track: Track) {
        index(track)
        QQRecentStore.record(track)
    }

    /** Register queued songs for URL lookup without marking them as recently played. */
    fun prepareQueuedTrack(track: Track) {
        index(track)
    }

    /**
     * 搜歌走 App 同款的 DoSearchForQQMusicMobile（与 QQMusicApi 一致）。
     * 老的网页接口 client_search_cp 在车机流量卡这类共享出口 IP 上会被间歇限流，只在新接口出错或没结果时兜底。
     */
    suspend fun searchSongs(keywords: String, limit: Int = 50): List<Track> {
        val mobile = runCatching {
            searchRequest { mobileSearch(keywords, SEARCH_TYPE_SONG, limit) }
        }.onFailure {
            if (it is CancellationException) throw it
            Log.w(TAG, "App 搜索接口失败，退回网页接口", it)
        }.getOrNull()?.let(::parseSongSearch).orEmpty()
        if (mobile.isNotEmpty()) return register(mobile)
        Log.i(TAG, "App 搜索接口没结果，退回网页接口")
        val encoded = URLEncoder.encode(keywords, "UTF-8")
        val data = searchRequest {
            client.getJson("https://c.y.qq.com/soso/fcgi-bin/client_search_cp?format=json&p=1&n=$limit&w=$encoded&cr=1&g_tk=5381&t=0&aggr=1&lossless=1")
        }
        return register(data.optJSONObject("data")?.optJSONObject("song")?.optJSONArray("list").objects().map(Track::parse))
    }

    suspend fun searchPlaylists(keywords: String, limit: Int = 40): List<Playlist> =
        parsePlaylistSearch(searchRequest { mobileSearch(keywords, SEARCH_TYPE_PLAYLIST, limit) })

    private suspend fun mobileSearch(keywords: String, type: Int, limit: Int): JSONObject =
        client.cgiAndroid(
            "music.search.SearchCgiService", "DoSearchForQQMusicMobile",
            JSONObject()
                .put("searchid", searchId())
                .put("query", keywords)
                .put("search_type", type)
                .put("num_per_page", limit)
                .put("page_num", 1)
                .put("highlight", 0)
                .put("grp", 1)
                .put("selectors", JSONObject())
                .put("vec_selectors", JSONArray()),
        )

    internal fun parseSongSearch(root: JSONObject): List<Track> =
        root.optJSONObject("body")?.optJSONArray("item_song").objects()
            .map(Track::parse).filter { it.mid.isNotBlank() && it.name.isNotBlank() }

    /** 搜歌手 / 专辑：先走 App 接口，没结果再退回网页接口（同搜歌）。 */
    suspend fun searchArtists(keywords: String, limit: Int = 30): List<ArtistInfo> {
        val mobile = runCatching { searchRequest { mobileSearch(keywords, SEARCH_TYPE_SINGER, limit) } }
            .onFailure { if (it is CancellationException) throw it }.getOrNull()
            ?.optJSONObject("body")?.optJSONArray("item_singer").objects().map(ArtistInfo::parse).orEmpty()
            .filter { it.mid.isNotBlank() && it.name.isNotBlank() }
        if (mobile.isNotEmpty()) return registerArtists(mobile)
        val data = searchRequest { webSearch(keywords, 9, limit) }
        return registerArtists(
            data.optJSONObject("data")?.optJSONObject("singer")?.optJSONArray("list").objects().map(ArtistInfo::parse)
                .filter { it.mid.isNotBlank() && it.name.isNotBlank() },
        )
    }

    suspend fun searchAlbums(keywords: String, limit: Int = 40): List<AlbumInfo> {
        val mobile = runCatching { searchRequest { mobileSearch(keywords, SEARCH_TYPE_ALBUM, limit) } }
            .onFailure { if (it is CancellationException) throw it }.getOrNull()
            ?.optJSONObject("body")?.optJSONArray("item_album").objects().map(AlbumInfo::parse).orEmpty()
            .filter { it.id != 0L && it.name.isNotBlank() }
        if (mobile.isNotEmpty()) return registerAlbums(mobile)
        val data = searchRequest { webSearch(keywords, 8, limit) }
        return registerAlbums(
            data.optJSONObject("data")?.optJSONObject("album")?.optJSONArray("list").objects().map(AlbumInfo::parse)
                .filter { it.id != 0L && it.name.isNotBlank() },
        )
    }

    private suspend fun webSearch(keywords: String, type: Int, limit: Int): JSONObject {
        val encoded = URLEncoder.encode(keywords, "UTF-8")
        return client.getJson("https://c.y.qq.com/soso/fcgi-bin/client_search_cp?format=json&p=1&n=$limit&w=$encoded&cr=1&g_tk=5381&t=$type")
    }

    /** 搜索联想：边输入边给几个可以直接点的词，失败就当没有。 */
    suspend fun searchSuggest(keywords: String): List<String> = runCatching {
        client.cgi(
            "music.smartboxCgi.SmartBoxCgi", "GetSmartBoxResult",
            JSONObject().put("search_id", searchId()).put("query", keywords).put("num_per_page", 0).put("page_idx", 0),
        ).optJSONArray("items").objects().map { it.optString("hint") }.filter(String::isNotBlank).distinct().take(8)
    }.getOrDefault(emptyList())

    /** 搜索框里的灰字：热搜第一条。 */
    suspend fun searchDefaultKeyword(): String? = runCatching {
        client.cgi("music.musicsearch.HotkeyService", "GetHotkeyForQQMusicMobile", JSONObject().put("search_id", searchId()))
            .optJSONArray("vec_hotkey").objects().firstOrNull()?.optString("query")?.takeIf(String::isNotBlank)
    }.getOrNull()

    private suspend fun likedTracks(): List<Track> {
        val auth = client.credential ?: return emptyList()
        val data = client.cgi(
            "music.srfDissInfo.DissInfo", "CgiGetDiss",
            JSONObject()
                .put("disstid", 0).put("dirid", 201).put("tag", true)
                .put("song_begin", 0).put("song_num", 3000).put("userinfo", true)
                .put("orderlist", true).put("enc_host_uin", auth.encryptUin),
        )
        return register(data.optJSONArray("songlist").objects().map(Track::parse))
    }

    private fun register(items: List<Track>): List<Track> = items.also { list -> list.forEach(::index) }

    private fun index(track: Track) {
        tracks[track.id] = track
        track.artists.forEach { if (it.mid.isNotBlank()) singerMids[it.id] = it.mid }
        if (track.album.mid.isNotBlank()) albumMids[track.album.id] = track.album.mid
    }

    private fun registerArtists(items: List<ArtistInfo>): List<ArtistInfo> =
        items.also { list -> list.forEach { if (it.mid.isNotBlank()) singerMids[it.id] = it.mid } }

    private fun registerAlbums(items: List<AlbumInfo>): List<AlbumInfo> = items.also { list ->
        list.forEach {
            if (it.mid.isNotBlank()) albumMids[it.id] = it.mid
            if (it.artistMid.isNotBlank()) singerMids[it.artistId] = it.artistMid
        }
    }

    private fun findArrays(root: JSONObject, vararg keys: String): List<JSONArray> {
        val found = mutableListOf<JSONArray>()
        fun walk(value: Any?) {
            when (value) {
                is JSONObject -> value.keys().forEach { key ->
                    val child = value.opt(key)
                    if (key in keys && child is JSONArray) found += child else walk(child)
                }
                is JSONArray -> (0 until value.length()).forEach { walk(value.opt(it)) }
            }
        }
        walk(root)
        return found
    }

    internal fun parsePlaylistSearch(root: JSONObject): List<Playlist> =
        findArrays(root, "item_songlist", "songlist").flatMap { it.objects() }
            .map(Playlist::parse).filter { it.id > 0 && it.name.isNotBlank() }.distinctBy(Playlist::id)

    internal fun parseProfile(root: JSONObject, userId: Long): Profile? {
        fun firstString(value: Any?, keys: Set<String>): String? {
            when (value) {
                is JSONObject -> {
                    for (key in keys) {
                        value.optString(key).takeIf(String::isNotBlank)?.let { return it }
                    }
                    value.keys().forEach { key -> firstString(value.opt(key), keys)?.let { return it } }
                }
                is JSONArray -> (0 until value.length()).forEach { index ->
                    firstString(value.opt(index), keys)?.let { return it }
                }
            }
            return null
        }
        val nickname = firstString(root, setOf("nick", "nickname", "nickName")) ?: return null
        val avatar = firstString(root, setOf("avatar", "avatarUrl", "headPic", "pic", "logo"))
        val vip = root.optInt("vipType", root.optInt("vip_type", 0))
        return Profile(userId, nickname, avatar, vip)
    }

    private fun deviceGuid(): String = Random.nextLong(100_000_000L, 999_999_999L).toString()

    private fun searchId(): String {
        val multiplier = Random.nextInt(1, 21).toLong() * 18_014_398_509_481_984L
        val randomPart = Random.nextLong(0, 4_194_305L) * 4_294_967_296L
        return (multiplier + randomPart + System.currentTimeMillis() % 86_400_000L).toString()
    }

    private suspend fun <T> searchRequest(block: suspend () -> T): T {
        var lastFailure: Exception? = null
        repeat(3) { attempt ->
            try {
                return block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (!isTransientSearchFailure(error)) throw error
                lastFailure = error
                if (attempt < 2) delay(if (attempt == 0) 250 else 700)
            }
        }
        throw ApiException(-2, "QQ 音乐搜索服务暂时不稳定，请点击重试").also {
            it.initCause(lastFailure)
        }
    }

    internal fun isTransientSearchFailure(error: Exception): Boolean = when (error) {
        is ApiException -> error.code == -1 || error.code == 408 || error.code == 429 || error.code in 500..599
        is IOException, is JSONException -> true
        else -> false
    }

    private fun JSONObject.toplistCoverUrl(): String? =
        optStringOrNull("frontPicUrl")
            ?: optStringOrNull("mbFrontPicUrl")
            ?: optStringOrNull("musichallPicUrl")
            ?: optStringOrNull("headPicUrl")
}

internal fun qqFileFormat(level: String): Pair<String, String> = when (level) {
    "master" -> "AI00" to ".flac"
    "lossless" -> "F000" to ".flac"
    "exhigh" -> "M800" to ".mp3"
    else -> "M500" to ".mp3"
}
