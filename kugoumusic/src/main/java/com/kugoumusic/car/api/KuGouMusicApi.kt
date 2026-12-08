package com.kugoumusic.car.api

import com.paopao.music.nowplaying.WordLyricsParser
import android.os.Bundle
import android.util.Base64
import android.util.Log
import com.kugoumusic.car.link.Codecs
import com.paopao.music.link.EngineLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.InflaterInputStream

object KuGouMusicApi {
    private data class RemotePlaylist(
        val key: String,
        val kind: Kind,
        val rankCid: Long = 0,
        val name: String = "歌单",
        val coverUrl: String? = null,
    )
    private enum class Kind { PUBLIC, USER, RANK }

    private val tracks = ConcurrentHashMap<Long, Track>()
    private val playlists = ConcurrentHashMap<Long, RemotePlaylist>()
    /** 歌手：界面里的键（名字算出来的）→ 名字 / 酷狗歌手编号。歌曲里只有名字，编号要靠专辑、搜索这些接口补。 */
    private val artistNames = ConcurrentHashMap<Long, String>()
    private val authorIds = ConcurrentHashMap<Long, Long>()
    /** 已收藏的别人的歌单（按原歌单的全局编号记）、已关注的歌手编号。 */
    @Volatile private var collectedKeys: Set<String> = emptySet()
    @Volatile private var followedAuthors: Set<Long>? = null

    suspend fun logout() = KuGouMusicClient.clearAuthCookies()

    suspend fun userAccount(): Profile? {
        val auth = KuGouMusicClient.credential ?: return null
        if (auth.nickname.isNotBlank()) return Profile(auth.userId, auth.nickname, auth.avatarUrl.ifBlank { null }, auth.vipType)
        return runCatching {
            val root = KuGouMusicClient.request(
                "/v1/get_user_info", "POST",
                baseUrl = "https://relation.user.kugou.com",
                body = JSONObject().put("userid", auth.userId).put("token", auth.token).toString(),
            )
            val data = root.optJSONObject("data") ?: root
            Profile(auth.userId, data.stringAny("nickname", "username", "nick_name").ifBlank { "酷狗用户" }, data.stringAny("pic", "avatar", "user_img").ifBlank { null }, auth.vipType)
        }.getOrElse { Profile(auth.userId, "酷狗用户", null, auth.vipType) }
    }

    suspend fun userPlaylists(uid: Long): List<Playlist> {
        val auth = KuGouMusicClient.credential ?: return emptyList()
        val body = JSONObject().put("userid", uid).put("token", auth.token).put("total_ver", 979)
            .put("type", 2).put("page", 1).put("pagesize", 500).toString()
        val root = KuGouMusicClient.request(
            "/v7/get_all_list", "POST", mapOf("plat" to 1, "userid" to uid, "token" to auth.token), body,
            headers = mapOf("x-router" to "cloudlist.service.kugou.com"),
        )
        val data = root.optJSONObject("data") ?: root
        val source = data.arrayAny("info", "list", "lists")?.objects().orEmpty()
        val likedIndex = findLikedPlaylistIndex(source)
        val collected_ = mutableSetOf<String>()
        return source.mapIndexed { index, item ->
            val remote = item.stringAny("listid", "id", "global_collection_id")
            val id = item.longAny("listid", "id").takeIf { it > 0 } ?: stableId(remote)
            val name = item.stringAny("name", "listname", "specialname").ifBlank { "歌单" }
            val coverUrl = item.stringAny("pic", "img", "imgurl", "cover", "cover_url").ifBlank { null }
            val collected = isCollectedPlaylist(item, uid, index == likedIndex)
            // 收藏的歌单/专辑在云列表里只是一个引用，歌曲要按原歌单的 gid 走公开歌单接口拉
            val collectedKey = item.stringAny("list_create_gid", "global_collection_id")
            if (collected && collectedKey.isNotBlank()) collected_ += collectedKey
            playlists[id] = if (collected && collectedKey.isNotBlank()) {
                RemotePlaylist(collectedKey, Kind.PUBLIC, name = name, coverUrl = coverUrl)
            } else {
                RemotePlaylist(remote.ifBlank { id.toString() }, Kind.USER, name = name, coverUrl = coverUrl)
            }
            Playlist(
                id, name, coverUrl,
                item.longAny("count", "song_count", "total").toInt(), item.longAny("play_count"),
                if (collected) item.longAny("list_create_userid") else uid,
                if (collected) item.stringAny("list_create_username") else auth.nickname,
                if (index == likedIndex) 5 else 0,
            )
        }.also { collectedKeys = collected_ }
    }

    /** 云列表里自建和收藏混在一起，按原创建者区分；「我喜欢」始终算自己的。 */
    internal fun isCollectedPlaylist(item: JSONObject, uid: Long, liked: Boolean): Boolean {
        if (liked) return false
        val creator = item.longAny("list_create_userid")
        return creator > 0 && creator != uid
    }

    suspend fun likedTrackIds(uid: Long): Set<Long> = userPlaylists(uid).firstOrNull(Playlist::isLikedSongs)
        ?.let { runCatching { playlistDetail(it.id).tracks.mapTo(mutableSetOf(), Track::id) }.getOrDefault(emptySet()) }
        ?: emptySet()

    suspend fun likeTrack(id: Long, like: Boolean) {
        val auth = KuGouMusicClient.credential ?: error("请先登录")
        val liked = userPlaylists(auth.userId).firstOrNull(Playlist::isLikedSongs) ?: error("没有找到我喜欢的音乐")
        val remote = playlists[liked.id]?.key ?: liked.id.toString()
        val track = tracks[id] ?: error("歌曲信息已失效")
        if (like) {
            addSong(auth, remote, track)
        } else {
            throw ApiException(-1, "酷狗删除红心需要歌单文件编号，请在酷狗 App 中操作")
        }
    }

    private suspend fun addSong(auth: KuGouCredential, listId: String, track: Track) {
        val resource = JSONObject().put("number", 1).put("name", "${track.artistNames} - ${track.name}")
            .put("hash", track.mid).put("size", 0).put("sort", 0).put("timelen", track.durationMs)
            .put("bitrate", 0).put("album_id", track.album.id).put("mixsongid", track.mediaMid.toLongOrNull() ?: 0)
        val body = JSONObject().put("userid", auth.userId).put("token", auth.token).put("listid", listId)
            .put("list_ver", 0).put("type", 0).put("slow_upload", 1).put("scene", "false;null")
            .put("data", JSONArray().put(resource)).toString()
        KuGouMusicClient.request("/cloudlist.service/v6/add_song", "POST", body = body)
    }

    /** 把歌加进自己的歌单。 */
    suspend fun addToPlaylist(playlistId: Long, trackId: Long): Boolean {
        val auth = KuGouMusicClient.credential ?: error("请先登录")
        val track = tracks[trackId] ?: error("歌曲信息已失效，请重新打开列表")
        val remote = playlists[playlistId]?.takeIf { it.kind == Kind.USER } ?: error("这个歌单不能加歌，请到「我的」里刷新后再试")
        addSong(auth, remote.key, track)
        return true
    }

    /** 酷狗没有按时间排的云端最近播放，界面会退回本机记录的 [playRecords]。 */
    suspend fun recentSongs(limit: Int = 300): List<Track> = emptyList()

    class PlayRecord(val track: Track, val playCount: Int)

    /** 登录后的 p 参数：时间 + 令牌，不补位直接做 RSA（同登录续签）。 */
    private fun tokenProof(auth: KuGouCredential, time: Long): String =
        KuGouMusicClient.rsaRawEncrypt(JSONObject().put("clienttime", time).put("token", auth.token).toString()).uppercase()

    /** 听歌排行：本周 / 累计，各前 120 首。 */
    suspend fun playRanking(uid: Long, week: Boolean): List<PlayRecord> {
        val auth = KuGouMusicClient.credential ?: return emptyList()
        val time = System.currentTimeMillis() / 1000
        val body = JSONObject().put("t_userid", auth.userId).put("userid", auth.userId).put("list_type", if (week) 0 else 1)
            .put("area_code", 1).put("cover", 2).put("p", tokenProof(auth, time)).toString()
        val root = KuGouMusicClient.request(
            "/v2/get_list", "POST", mapOf("clienttime" to time, "plat" to 0), body, baseUrl = "https://listenservice.kugou.com",
        )
        val data = root.optJSONObject("data") ?: root
        val items = data.arrayAny("songs", "lists", "list", "info").objects()
        Log.i("KuGouContent", "listen_rank week=$week count=${items.size} keys=${items.firstOrNull()?.keys()?.asSequence()?.take(24)?.toList()}")
        return items.mapNotNull { item ->
            val song = item.objectAny("song", "audio_info", "songinfo") ?: item
            val track = runCatching { Track.parse(flattenSong(song)) }.getOrNull()?.takeIf { it.mid.isNotBlank() } ?: return@mapNotNull null
            PlayRecord(track, item.longAny("listen_count", "count", "play_count", "pc").toInt())
        }.also { list -> register(list.map(PlayRecord::track)) }
    }

    /** 酷狗收藏的专辑和收藏的歌单混在「歌单」里，不单列。 */
    suspend fun subscribedAlbums(limit: Int = 500): List<AlbumInfo> = emptyList()

    /** 关注的歌手。 */
    suspend fun subscribedArtists(limit: Int = 500): List<ArtistInfo> {
        val auth = KuGouMusicClient.credential ?: return emptyList()
        val time = System.currentTimeMillis() / 1000
        val body = JSONObject().put("merge", 2).put("need_iden_type", 1).put("ext_params", "k_pic,jumptype,singerid,score")
            .put("userid", auth.userId).put("type", 0).put("id_type", 0).put("p", tokenProof(auth, time)).toString()
        val root = KuGouMusicClient.request(
            "/v4/follow_list", "POST", mapOf("plat" to 1, "clienttime" to time), body, headers = mapOf("x-router" to "relationuser.kugou.com"),
        )
        val data = root.optJSONObject("data") ?: root
        val items = data.arrayAny("lists", "list", "info").objects()
        Log.i("KuGouContent", "follow_list count=${items.size} keys=${items.firstOrNull()?.keys()?.asSequence()?.take(24)?.toList()}")
        val singers = items.filter { it.longAny("singerid") > 0 }.map { item ->
            val name = item.stringAny("nickname", "singername", "name")
            ArtistInfo(stableId(name), name, item.stringAny("pic", "k_pic", "imgurl").ifBlank { null }, 0, 0, followed = true, authorId = item.longAny("singerid"))
        }
        followedAuthors = singers.mapTo(mutableSetOf(), ArtistInfo::authorId)
        return registerArtists(singers)
    }

    /** 最近播放记在引擎进程的 SharedPreferences 里；界面进程读自己的那份会是旧缓存，所以也要去引擎拿。 */
    suspend fun playRecords(uid: Long): List<Track> {
        if (EngineLink.isUi) return viaEngine("playRecords", JSONObject().put("uid", uid), Codecs::tracks)
        return KuGouRecentStore.load()
    }

    class CloudDrive(val tracks: List<Track>, val usedBytes: Long, val maxBytes: Long)

    suspend fun cloudDrive(maxTracks: Int = 3000): CloudDrive {
        if (EngineLink.isUi) return viaEngine("cloudDrive", JSONObject().put("maxTracks", maxTracks), Codecs::cloudDrive)
        val all = mutableListOf<Track>()
        var page = 1
        var used = 0L
        var max = 0L
        while (all.size < maxTracks) {
            val root = cloudPage(page, minOf(100, maxTracks - all.size))
            val data = root.optJSONObject("data") ?: root
            val list = data.arrayAny("info", "list", "files", "songs")?.objects().orEmpty()
            if (list.isEmpty()) break
            all += register(list.map { Track.parse(it, cloud = true) })
            used = data.longAny("used_size", "use_space", "used")
            max = data.longAny("total_size", "max_space", "total")
            if (list.size < 100) break
            page++
        }
        return CloudDrive(all.distinctBy(Track::id), used, max)
    }

    suspend fun recommendResource(): List<Playlist> {
        if (EngineLink.isUi) return viaEngine("recommendResource", decode = Codecs::playlists)
        return personalizedPlaylists(18)
    }

    suspend fun personalizedPlaylists(limit: Int = 30): List<Playlist> {
        if (EngineLink.isUi) return viaEngine("personalizedPlaylists", JSONObject().put("limit", limit), Codecs::playlists)
        return specialRecommend(0, limit)
    }

    private suspend fun specialRecommend(categoryId: Int, limit: Int, page: Int = 1): List<Playlist> {
        val now = System.currentTimeMillis() / 1000
        val special = JSONObject().put("withtag", 1).put("withsong", 1).put("sort", 1).put("ugc", 1)
            .put("is_selected", 0).put("withrecommend", 1).put("area_code", 1).put("categoryid", categoryId)
        val body = JSONObject().put("appid", KuGouMusicClient.APP_ID).put("mid", KuGouMusicClient.mid)
            .put("clientver", KuGouMusicClient.CLIENT_VERSION).put("platform", "android").put("clienttime", now)
            .put("userid", KuGouMusicClient.credential?.userId ?: 0).put("module_id", 1).put("page", page)
            .put("pagesize", limit).put("key", KuGouMusicClient.signParamsKey(now.toString()))
            .put("special_recommend", special).put("req_multi", 1).put("retrun_min", 5).put("return_special_falg", 1).toString()
        val root = KuGouMusicClient.request("/v2/special_recommend", "POST", body = body, headers = mapOf("x-router" to "specialrec.service.kugou.com"))
        val data = root.optJSONObject("data") ?: root
        return parsePlaylists(data.arrayAny("special_list", "info", "list").objects(), Kind.PUBLIC)
    }

    // ---------- 歌单广场 / 新碟 / 歌手 / 专辑 ----------

    /** 歌单广场的分类：名字 → 酷狗的分类编号。 */
    val plazaCategories: List<Pair<String, Int>> = listOf(
        "精选" to 1084, "流行" to 9, "经典" to 12, "车载" to 63, "DJ" to 17, "网络" to 35, "怀旧" to 1107, "摇滚" to 27, "民谣" to 83,
        "电子" to 33, "轻音乐" to 34, "说唱" to 31, "古风" to 574, "影视" to 79, "ACG" to 77, "治愈" to 780, "粤语" to 19, "英语" to 20,
    )

    suspend fun topPlaylists(category: String, limit: Int = 60, offset: Int = 0): List<Playlist> {
        val id = plazaCategories.firstOrNull { it.first == category }?.second ?: plazaCategories.first().second
        // 一页给不满就多翻两页凑
        val all = LinkedHashMap<Long, Playlist>()
        for (page in 1..3) {
            val list = specialRecommend(id, 30, page)
            list.forEach { all.putIfAbsent(it.id, it) }
            if (list.isEmpty() || all.size >= limit) break
        }
        return all.values.take(limit)
    }

    /** 广场第一格「推荐」。 */
    suspend fun highQualityPlaylists(limit: Int = 60): List<Playlist> = topPlaylistsRecommended(limit)

    private suspend fun topPlaylistsRecommended(limit: Int): List<Playlist> {
        val all = LinkedHashMap<Long, Playlist>()
        for (page in 1..3) {
            val list = specialRecommend(0, 30, page)
            list.forEach { all.putIfAbsent(it.id, it) }
            if (list.isEmpty() || all.size >= limit) break
        }
        return all.values.take(limit)
    }

    private val openApi = mapOf("x-router" to "openapi.kugou.com")

    /** 新碟上架。area：chn 华语 / eur 欧美 / kor 韩国 / jpn 日本。 */
    /** 新碟：老的专辑列表接口，按地区分页；推荐专辑那个新接口每个地区只给 3 张。 */
    suspend fun newAlbums(area: String = "chn", limit: Int = 60): List<AlbumInfo> {
        val type = when (area) { "eur" -> 2; "kor" -> 4; "jpn" -> 5; else -> 1 }
        val root = KuGouMusicClient.request(
            "/api/v3/album/list", "GET", mapOf("page" to 1, "pagesize" to limit, "type" to type, "plat" to 0),
            headers = mapOf("x-router" to "mobilecdnbj.kugou.com"),
        )
        return registerAlbums((root.optJSONObject("data") ?: root).optJSONArray("info").objects().map(AlbumInfo::parse).filter { it.id > 0 })
    }

    class AlbumDetail(val info: AlbumInfo, val tracks: List<Track>)

    suspend fun albumDetail(id: Long): AlbumDetail {
        val detailBody = JSONObject().put("data", JSONArray().put(JSONObject().put("album_id", id))).put("is_buy", 0)
            .put("fields", "album_id,album_name,publish_date,sizable_cover,intro,language,is_publish,heat,type,quality,authors,exclusive,author_name,trans_param")
            .toString()
        val detail = KuGouMusicClient.request("/kmr/v2/albums", "POST", body = detailBody, headers = openApi + ("kg-tid" to "255"))
        val basic = detail.optJSONArray("data").objects().firstOrNull() ?: JSONObject().put("album_id", id)
        // 这个接口一页最多 50 首，再大就报参数错；专辑一般一页就完，合集最多翻 4 页
        var songData = JSONObject()
        val raw = ArrayList<JSONObject>()
        for (page in 1..4) {
            val songsBody = JSONObject().put("album_id", id).put("is_buy", "").put("page", page).put("pagesize", 50).toString()
            val songs = KuGouMusicClient.request("/v1/album_audio/lite", "POST", body = songsBody, headers = openApi + ("kg-tid" to "255"))
            songData = songs.optJSONObject("data") ?: songs
            val part = songData.arrayAny("songs", "list", "info").objects()
            raw += part
            if (part.size < 50 || raw.size >= songData.longAny("total")) break
        }
        raw.forEach { rememberAuthors(it.optJSONArray("authors")) }
        val info = AlbumInfo.parse(basic).let { it.copy(id = id, size = songData.longAny("total").toInt().takeIf { n -> n > 0 } ?: raw.size) }
        val tracks = register(raw.map { Track.parse(flattenSong(it)) }.filter { it.mid.isNotBlank() }.map {
            if (it.album.picUrl != null) it else it.copy(album = Album(id, info.name, info.picUrl))
        })
        registerAlbums(listOf(info))
        return AlbumDetail(info, tracks)
    }

    /** 专辑歌曲、听歌排行这类接口把一首歌拆成 base / audio_info / album_info 几层，这里压平成 [Track.parse] 认的样子。 */
    private fun flattenSong(o: JSONObject): JSONObject {
        val base = o.optJSONObject("base") ?: return o
        val audio = o.optJSONObject("audio_info") ?: JSONObject()
        val album = o.optJSONObject("album_info") ?: JSONObject()
        return JSONObject()
            .put("hash", audio.stringAny("hash_128", "hash"))
            .put("album_audio_id", base.longAny("album_audio_id"))
            .put("audio_name", base.stringAny("audio_name"))
            .put("author_name", base.stringAny("author_name"))
            .put("album_id", base.longAny("album_id"))
            .put("album_name", album.stringAny("album_name"))
            .put("cover", album.stringAny("cover", "sizable_cover"))
            .put("duration", audio.longAny("duration", "duration_128"))
            .put("trans_param", o.optJSONObject("trans_param") ?: JSONObject())
    }

    class ArtistDetail(val info: ArtistInfo, val hotSongs: List<Track>)

    /** 界面里的歌手键 → 酷狗歌手编号。没记过就按名字搜一次，取名字完全相同的那个。 */
    private suspend fun authorId(key: Long): Long {
        authorIds[key]?.let { return it }
        val name = artistNames[key] ?: error("歌手信息已失效，请从歌曲或搜索重新进入")
        val found = searchArtists(name, 10).firstOrNull { it.name == name } ?: error("没有找到歌手「$name」")
        return found.authorId
    }

    suspend fun artistDetail(id: Long): ArtistDetail {
        val author = authorId(id)
        val root = KuGouMusicClient.request(
            "/kmr/v3/author", "POST", body = JSONObject().put("author_id", author).toString(), headers = openApi + ("kg-tid" to "36"),
        )
        val data = root.optJSONObject("data") ?: JSONObject()
        val name = data.stringAny("author_name").ifBlank { artistNames[id].orEmpty() }
        val now = System.currentTimeMillis() / 1000
        val songsBody = JSONObject().put("appid", KuGouMusicClient.APP_ID).put("clientver", KuGouMusicClient.CLIENT_VERSION)
            .put("mid", KuGouMusicClient.mid).put("clienttime", now).put("key", KuGouMusicClient.signParamsKey(now.toString()))
            .put("author_id", author).put("pagesize", 60).put("page", 1).put("sort", 1).put("area_code", "all").toString()
        val songs = KuGouMusicClient.request(
            "/kmr/v1/audio_group/author", "POST", body = songsBody, baseUrl = "https://openapi.kugou.com", headers = openApi + ("kg-tid" to "220"),
        )
        val hot = register(songs.optJSONArray("data").objects().map(Track::parse).filter { it.mid.isNotBlank() })
        val followed = KuGouMusicClient.credential?.let {
            (followedAuthors ?: runCatching { subscribedArtists(); followedAuthors }.getOrNull())?.contains(author)
        } ?: false
        val info = ArtistInfo(
            id, name, data.stringAny("sizable_avatar").ifBlank { null },
            data.longAny("album_count").toInt(), data.longAny("song_count").toInt(), followed, author,
        )
        return ArtistDetail(info, hot)
    }

    suspend fun artistAlbums(id: Long, limit: Int = 100): List<AlbumInfo> {
        val body = JSONObject().put("author_id", authorId(id)).put("pagesize", limit).put("page", 1).put("sort", 1)
            .put("category", 1).put("area_code", "all").toString()
        val root = KuGouMusicClient.request("/kmr/v1/author/albums", "POST", body = body, headers = openApi + ("kg-tid" to "36"))
        return registerAlbums(root.optJSONArray("data").objects().map(AlbumInfo::parse).filter { it.id > 0 })
    }

    /** 歌手榜：酷狗歌手库的「热门」。 */
    suspend fun topArtists(limit: Int = 100): List<ArtistInfo> {
        val root = KuGouMusicClient.request(
            "/ocean/v6/singer/list", params = mapOf("hotsize" to limit, "musician" to 0, "sextype" to 0, "showtype" to 2, "type" to 0),
        )
        val groups = (root.optJSONObject("data") ?: root).optJSONArray("info").objects()
        val hot = groups.firstOrNull { it.optString("title") == "热门" } ?: groups.firstOrNull()
        return registerArtists(hot?.optJSONArray("singer").objects().map(ArtistInfo::parse).filter { it.authorId > 0 && it.name.isNotBlank() }.take(limit))
    }

    /** 酷狗没有相似歌手的接口，歌手主页不放这一格。 */
    const val HAS_SIMILAR_ARTISTS = false
    suspend fun similarArtists(id: Long): List<ArtistInfo> = emptyList()

    // ---------- 收藏 / 关注 ----------

    const val CAN_FOLLOW_ARTIST = true
    /** 酷狗收藏专辑的写法没有可靠资料，专辑页不放「收藏」。 */
    const val CAN_SUBSCRIBE_ALBUM = false

    suspend fun followArtist(id: Long, on: Boolean) {
        val auth = KuGouMusicClient.credential ?: error("请先登录")
        val author = authorId(id)
        val time = System.currentTimeMillis() / 1000
        val cipher = KuGouMusicClient.encryptToken(JSONObject().put("singerid", author).put("token", auth.token).toString())
        val body = JSONObject().put("plat", 0).put("userid", auth.userId).put("singerid", author).put("source", 7)
            .put("p", KuGouMusicClient.rsaEncrypt(JSONObject().put("clienttime", time).put("key", cipher.key).toString()))
            .put("params", cipher.hex).toString()
        KuGouMusicClient.request(
            "/followservice/v3/${if (on) "follow_singer" else "unfollow_singer"}", "POST", mapOf("clienttime" to time), body,
        )
        followedAuthors = followedAuthors?.let { if (on) it + author else it - author }
    }

    /** 收藏别人的歌单。取消收藏要用云列表里的条目编号，车机上不做，提示到手机上取消。 */
    suspend fun subscribePlaylist(id: Long, on: Boolean) {
        val auth = KuGouMusicClient.credential ?: error("请先登录")
        if (!on) throw ApiException(-1, "取消收藏请在酷狗 App 里操作")
        val remote = playlists[id]?.takeIf { it.kind == Kind.PUBLIC } ?: error("这个歌单不能收藏")
        // 全局编号形如 collection_3_<创建者>_<歌单号>_0
        val parts = remote.key.split("_")
        val creator = parts.getOrNull(2)?.toLongOrNull() ?: error("这个歌单不能收藏")
        val listId = parts.getOrNull(3)?.toLongOrNull() ?: error("这个歌单不能收藏")
        val body = JSONObject().put("userid", auth.userId).put("token", auth.token).put("total_ver", 0)
            .put("name", remote.name).put("type", 1).put("source", 1).put("is_pri", 0)
            .put("list_create_userid", creator).put("list_create_listid", listId).put("list_create_gid", remote.key)
            .put("from_shupinmv", 0).toString()
        KuGouMusicClient.request("/cloudlist.service/v5/add_list", "POST", body = body)
        collectedKeys = collectedKeys + remote.key
    }

    suspend fun subscribeAlbum(id: Long, on: Boolean) {
        error("酷狗暂不支持在车机上收藏专辑")
    }

    suspend fun albumSubscribed(id: Long): Boolean = false

    suspend fun dailySongs(): List<Track> {
        if (EngineLink.isUi) return viaEngine("dailySongs", decode = Codecs::tracks)
        val body = JSONObject().put("platform", "android").put("userid", KuGouMusicClient.credential?.userId ?: 0).toString()
        val root = KuGouMusicClient.request("/everyday_song_recommend", "POST", body = body, headers = mapOf("x-router" to "everydayrec.service.kugou.com"))
        val data = root.optJSONObject("data") ?: root
        return register(data.arrayAny("song_list", "songs", "info", "list").objects().map(Track::parse))
    }

    suspend fun personalFm(): List<Track> = dailySongs()
    suspend fun fmTrash(id: Long) = Unit

    /**
     * 酷狗没有网易云同名的心动模式；这里使用官方“猜你喜欢 / 私人 FM”，
     * 并把红心歌曲作为本次推荐的种子，避免退化成每日推荐的重复入口。
     */
    suspend fun intelligenceList(songId: Long, playlistId: Long): List<Track> {
        val seed = tracks[songId] ?: error("红心歌曲信息已失效")
        val now = System.currentTimeMillis()
        val body = JSONObject()
            .put("appid", KuGouMusicClient.APP_ID)
            .put("clienttime", now)
            .put("mid", KuGouMusicClient.mid)
            .put("action", "play")
            .put("recommend_source_locked", 0)
            .put("song_pool_id", 0)
            .put("callerid", 0)
            .put("m_type", 1)
            .put("platform", "android")
            .put("area_code", 1)
            .put("remain_songcnt", 0)
            .put("clientver", KuGouMusicClient.CLIENT_VERSION)
            .put("is_overplay", 0)
            .put("mode", "normal")
            .put("fakem", "ca981cfc583a4c37f28d2d49000013c16a0a")
            .put("key", KuGouMusicClient.signParamsKey(now.toString()))
            .put("hash", seed.mid)
            .put("songid", seed.mediaMid.toLongOrNull() ?: seed.id)
        KuGouMusicClient.credential?.let { auth ->
            body.put("userid", auth.userId)
                .put("kguid", auth.userId)
                .put("token", auth.token)
            if (auth.vipType > 0) body.put("vip_type", auth.vipType)
        }
        val root = KuGouMusicClient.request(
            "/v2/personal_recommend",
            "POST",
            body = body.toString(),
            headers = mapOf("x-router" to "persnfm.service.kugou.com"),
        )
        val data = root.optJSONObject("data") ?: root
        return register(data.arrayAny("song_list", "songs", "info", "list").objects().map(Track::parse))
    }

    suspend fun toplists(): List<Playlist> {
        if (EngineLink.isUi) return viaEngine("toplists", decode = Codecs::playlists)
        val root = KuGouMusicClient.request("/ocean/v6/rank/list", params = mapOf("plat" to 2, "withsong" to 1, "parentid" to 0))
        val data = root.optJSONObject("data") ?: root
        return data.arrayAny("info", "list").objects().map { item ->
            val id = item.longAny("rankid", "id")
            playlists[id] = RemotePlaylist(id.toString(), Kind.RANK, item.longAny("rank_cid"))
            Playlist(id, item.stringAny("rankname", "name"), item.stringAny("imgurl", "bannerurl", "img_cover").ifBlank { null },
                item.longAny("total", "count").toInt(), item.longAny("play_times"), 0, "酷狗音乐", -1,
                item.stringAny("update_frequency", "intro").ifBlank { null })
        }
    }

    class PlaylistDetail(val playlist: Playlist, val description: String?, val tracks: List<Track>, val subscribed: Boolean = false)

    suspend fun playlistDetail(id: Long, maxTracks: Int = 3000): PlaylistDetail {
        if (EngineLink.isUi) {
            return viaEngine("playlistDetail", JSONObject().put("id", id).put("maxTracks", maxTracks), Codecs::playlistDetail)
        }
        val remote = playlists[id] ?: RemotePlaylist(id.toString(), Kind.USER)
        return if (remote.kind == Kind.RANK) rankDetail(id, remote, maxTracks) else {
            if (remote.kind == Kind.USER) {
                val list = loadUserPlaylistTracks(remote, maxTracks)
                return PlaylistDetail(
                    // 自己的歌单：创建者记成自己，界面上就不出「收藏」按钮
                    Playlist(id, remote.name, remote.coverUrl ?: list.firstOrNull()?.coverUrl, list.size, 0, KuGouMusicClient.credential?.userId ?: 0, "", 0),
                    null,
                    list,
                )
            }
            val params = mapOf("area_code" to 1, "begin_idx" to 0, "plat" to 1, "type" to 1, "mode" to 1,
                "personal_switch" to 1, "extend_fields" to "abtags,hot_cmt,popularization", "pagesize" to maxTracks,
                "global_collection_id" to remote.key)
            val root = KuGouMusicClient.request("/pubsongs/v2/get_other_list_file_nofilt", params = params)
            val data = root.optJSONObject("data") ?: root
            val list = register(data.arrayAny("songs", "songlist", "info", "list").objects().map(Track::parse))
            PlaylistDetail(
                Playlist(id, remote.name, remote.coverUrl ?: list.firstOrNull()?.coverUrl, list.size, 0, 0, "", if (id == -1L) 5 else 0),
                null,
                list,
                subscribed = remote.key in collectedKeys,
            )
        }
    }

    // 接口按添加时间从旧到新分页返回，而界面要新歌在前：必须翻到最后一页，只留最新的 maxTracks 首再倒序，
    // 否则超长歌单只会拿到最老的一段。USER_PLAYLIST_SCAN_LIMIT 防止接口异常时无限翻页。
    private suspend fun loadUserPlaylistTracks(remote: RemotePlaylist, maxTracks: Int): List<Track> {
        val auth = KuGouMusicClient.credential ?: error("请先登录")
        val pageSize = 300
        val result = ArrayList<Track>()
        var page = 1
        var scanned = 0
        while (scanned < USER_PLAYLIST_SCAN_LIMIT) {
            val body = JSONObject().put("listid", remote.key).put("userid", auth.userId).put("token", auth.token)
                .put("type", 0).put("page", page).put("pagesize", pageSize).put("area_code", 1)
                .put("allplatform", 1).put("show_cover", 1).toString()
            val root = KuGouMusicClient.request(
                "/v4/get_list_all_file_v3",
                "POST",
                body = body,
                headers = mapOf("x-router" to "cloudlist.service.kugou.com"),
            )
            val data = root.optJSONObject("data") ?: root
            val chunk = data.arrayAny("songs", "songlist", "info", "list").objects()
            if (chunk.isEmpty()) break
            chunk.mapTo(result, Track::parse)
            if (result.size > maxTracks) result.subList(0, result.size - maxTracks).clear()
            scanned += chunk.size
            if (chunk.size < pageSize) break
            page++
        }
        return register(result.distinctBy(Track::id).asReversed())
    }

    private suspend fun rankDetail(id: Long, remote: RemotePlaylist, maxTracks: Int): PlaylistDetail {
        val body = JSONObject().put("show_portrait_mv", 1).put("show_type_total", 1).put("filter_original_remarks", 1)
            .put("area_code", 1).put("pagesize", maxTracks).put("rank_cid", remote.rankCid).put("type", 1)
            .put("page", 1).put("rank_id", id).toString()
        val root = KuGouMusicClient.request("/openapi/kmr/v2/rank/audio", "POST", body = body, headers = mapOf("kg-tid" to "369"))
        val data = root.optJSONObject("data") ?: root
        val list = register(data.arrayAny("songlist", "songs", "info", "list").objects().map(Track::parse))
        return PlaylistDetail(Playlist(id, "排行榜", list.firstOrNull()?.coverUrl, list.size, 0, 0, "酷狗音乐", -1), null, list)
    }

    suspend fun songDetails(ids: List<Long>): List<Track> = ids.mapNotNull(tracks::get)

    class SongUrl(val url: String?, val isTrial: Boolean, val quality: String?, val bitrate: Int)

    fun songUrlBlocking(id: Long, level: String): SongUrl {
        val track = tracks[id] ?: return SongUrl(null, false, null, -1)
        if (track.songType == 1) return cloudSongUrl(track)
        KuGouMusicClient.ensureDeviceRegisteredBlocking()
        val params = linkedMapOf<String, Any?>(
            "album_id" to track.album.id, "area_code" to 1, "hash" to track.mid.lowercase(),
            "ssa_flag" to "is_fromtrack", "version" to 11430, "page_id" to 151369488,
            "quality" to level, "album_audio_id" to (track.mediaMid.toLongOrNull() ?: 0), "behavior" to "play",
            "pid" to 2, "cmd" to 26, "pidversion" to 3001, "IsFreePart" to 1,
            "ppage_id" to "463467626,350369493,788954147", "cdnBackup" to 1, "module" to "", "clientver" to 11430,
        )
        params["key"] = KuGouMusicClient.signKey(track.mid)
        val root = KuGouMusicClient.requestBlocking("/v5/url", params = params, headers = mapOf("x-router" to "trackercdn.kugou.com"))
        val data = root.optJSONObject("data") ?: root
        val urls = data.optJSONArray("url") ?: root.optJSONArray("url")
        val url = urls?.optString(0)?.takeIf(String::isNotBlank) ?: data.stringAny("play_url", "url").takeIf(String::isNotBlank)
        return SongUrl(
            url?.replace("http://", "https://"),
            data.optInt("is_free_part") == 1 || data.optInt("status") == 2,
            data.optString("quality").ifBlank { null },
            data.optInt("bitrate", data.optInt("bit_rate", -1)),
        )
    }

    private fun cloudSongUrl(track: Track): SongUrl {
        val params = mapOf(
            "hash" to track.mid.lowercase(), "ssa_flag" to "is_fromtrack", "version" to 20102, "ssl" to 1,
            "album_audio_id" to (track.mediaMid.toLongOrNull() ?: 0), "pid" to 20026, "audio_id" to 0,
            "kv_id" to 2, "key" to KuGouMusicClient.signCloudKey(track.mid), "bucket" to "musicclound",
            "name" to track.name, "with_res_tag" to 0,
        )
        val root = KuGouMusicClient.requestBlocking("/bsstrackercdngz/v2/query_musicclound_url", params = params)
        val data = root.optJSONObject("data") ?: root
        val url = data.stringAny("url", "play_url").takeIf(String::isNotBlank)
            ?: data.optJSONArray("url")?.optString(0)?.takeIf(String::isNotBlank)
        return SongUrl(url?.replace("http://", "https://"), false, data.optString("quality").ifBlank { null }, data.optInt("bitrate", data.optInt("bit_rate", -1)))
    }

    suspend fun lyric(id: Long): List<LyricLine> {
        val track = tracks[id] ?: return emptyList()
        val common = mapOf(
            "appid" to KuGouMusicClient.APP_ID,
            "clientver" to KuGouMusicClient.CLIENT_VERSION,
            "lrctxt" to 1,
            "man" to "no",
        )
        suspend fun search(params: Map<String, Any?>): JSONObject? = runCatching {
            KuGouMusicClient.request(
                "/v1/search",
                params = common + mapOf(
                    "album_audio_id" to 0,
                    "duration" to 0,
                    "hash" to "",
                    "keyword" to "",
                ) + params,
                baseUrl = "https://lyrics.kugou.com",
                signType = SignType.ANDROID,
                clearDefaults = true,
            )
        }.getOrNull()

        val candidate = search(mapOf("hash" to track.mid))
            ?.arrayAny("candidates", "data")?.optJSONObject(0)
            ?: search(mapOf("keyword" to "${track.artistNames} - ${track.name}", "duration" to track.durationMs / 1000))
                ?.arrayAny("candidates", "data")?.optJSONObject(0)
            ?: return emptyList()
        suspend fun download(fmt: String): JSONObject = KuGouMusicClient.request(
            "/download", params = mapOf("ver" to 1, "client" to "android", "id" to candidate.stringAny("id"),
                "accesskey" to candidate.stringAny("accesskey"), "fmt" to fmt, "charset" to "utf8"),
            baseUrl = "https://lyrics.kugou.com", signType = SignType.ANDROID, clearDefaults = true,
        )
        // 优先 KRC 逐字歌词；拿不到或解析不出再退回逐行 LRC
        val krc = runCatching { WordLyricsParser.parseKrc(decodeLyricContent(download("krc"))) }
            .onFailure { Log.w("KuGouMusic", "KRC lyrics unavailable", it) }
            .getOrDefault(emptyList())
        if (krc.isNotEmpty()) {
            Log.i("KuGouMusic", "Lyrics decoded: krc lines=${krc.size}")
            return krc.map { LyricLine(it.timeMs, it.text, null, it.words) }
        }
        val downloaded = download("lrc")
        val lrc = decodeLyricContent(downloaded)
        Log.i(
            "KuGouMusic",
            "Lyrics decoded: type=${downloaded.optInt("contenttype", -1)}, encoded=${downloaded.optString("content").length}, text=${lrc.length}",
        )
        return LyricsParser.merge(lrc, "")
    }

    suspend fun scrobble(action: String, trackId: Long, sourceId: Long, seconds: Long = 0) = Unit

    fun remember(track: Track) {
        index(track)
        KuGouRecentStore.record(track)
    }

    suspend fun searchSongs(keywords: String, limit: Int = 50): List<Track> {
        if (EngineLink.isUi) return viaEngine("searchSongs", JSONObject().put("keywords", keywords).put("limit", limit), Codecs::tracks)
        val root = KuGouMusicClient.request(
            "/v2/search/song", params = mapOf("keyword" to keywords, "page" to 1, "pagesize" to limit,
                "platform" to "AndroidFilter", "iscorrection" to 1, "privilegefilter" to 0, "area_code" to 1, "dopicfull" to 1),
            headers = mapOf("x-router" to "complexsearch.kugou.com"),
        )
        val data = root.optJSONObject("data") ?: root
        return register(data.arrayAny("lists", "info", "list").objects().map(Track::parse))
    }

    suspend fun searchPlaylists(keywords: String, limit: Int = 40): List<Playlist> {
        if (EngineLink.isUi) {
            return viaEngine("searchPlaylists", JSONObject().put("keywords", keywords).put("limit", limit), Codecs::playlists)
        }
        val root = KuGouMusicClient.request(
            "/v1/search/special", params = mapOf("keyword" to keywords, "page" to 1, "pagesize" to limit,
                "platform" to "AndroidFilter", "iscorrection" to 1), headers = mapOf("x-router" to "complexsearch.kugou.com"),
        )
        val data = root.optJSONObject("data") ?: root
        return parsePlaylists(data.arrayAny("lists", "info", "list").objects(), Kind.PUBLIC)
    }

    private val complexSearch = mapOf("x-router" to "complexsearch.kugou.com")

    suspend fun searchArtists(keywords: String, limit: Int = 30): List<ArtistInfo> {
        val root = KuGouMusicClient.request(
            "/v1/search/author", params = mapOf("albumhide" to 0, "iscorrection" to 1, "keyword" to keywords, "nocollect" to 0,
                "page" to 1, "pagesize" to limit, "platform" to "AndroidFilter"), headers = complexSearch,
        )
        val data = root.optJSONObject("data") ?: root
        return registerArtists(data.arrayAny("lists", "info", "list").objects().map(ArtistInfo::parse).filter { it.authorId > 0 && it.name.isNotBlank() })
    }

    suspend fun searchAlbums(keywords: String, limit: Int = 40): List<AlbumInfo> {
        val root = KuGouMusicClient.request(
            "/v1/search/album", params = mapOf("keyword" to keywords, "page" to 1, "pagesize" to limit, "platform" to "AndroidFilter",
                "iscorrection" to 1, "category" to "1", "sorttype" to 0, "searchsong" to 0), headers = complexSearch,
        )
        val data = root.optJSONObject("data") ?: root
        return registerAlbums(data.arrayAny("lists", "info", "list").objects().map { item ->
            val parsed = AlbumInfo.parse(item)
            // 搜索结果里歌手编号单独放在 singerids
            parsed.copy(authorId = item.optJSONArray("singerids")?.optLong(0)?.takeIf { it > 0 } ?: parsed.authorId)
        }.filter { it.id > 0 && it.name.isNotBlank() })
    }

    /** 搜索联想：边输入边给几个可以直接点的词，失败就当没有。 */
    suspend fun searchSuggest(keywords: String): List<String> = runCatching {
        val root = KuGouMusicClient.request(
            "/v2/getSearchTip", params = mapOf("keyword" to keywords, "AlbumTipCount" to 10, "CorrectTipCount" to 10, "MVTipCount" to 10,
                "MusicTipCount" to 10, "radiotip" to 1), headers = mapOf("x-router" to "searchtip.kugou.com"),
        )
        root.optJSONArray("data").objects().flatMap { it.optJSONArray("RecordDatas").objects() }
            .map { it.optString("HintInfo").stripHighlight() }.filter(String::isNotBlank).distinct().take(8)
    }.getOrDefault(emptyList())

    /** 搜索框里的灰字：热搜第一条。 */
    suspend fun searchDefaultKeyword(): String? = runCatching {
        val root = KuGouMusicClient.request(
            "/api/v3/search/hot_tab", params = mapOf("navid" to 1, "plat" to 2), headers = mapOf("x-router" to "msearch.kugou.com"),
        )
        (root.optJSONObject("data") ?: root).optJSONArray("list").objects().firstOrNull()
            ?.optJSONArray("keywords").objects().firstOrNull()?.optString("keyword")?.takeIf(String::isNotBlank)
    }.getOrNull()

    /** 首页「猜你喜欢」：酷狗的每日推荐本来就是按口味算的，取前几首。 */
    suspend fun personalizedNewSongs(limit: Int = 10): List<Track> = dailySongs().take(limit)

    private fun parsePlaylists(items: List<JSONObject>, kind: Kind): List<Playlist> = items.map { item ->
        val key = playlistRemoteKey(item)
        val id = item.longAny("listid", "specialid", "id").takeIf { it > 0 && kind == Kind.USER } ?: stableId(key)
        val name = item.stringAny("specialname", "name", "listname", "title").ifBlank { "歌单" }
        val coverUrl = item.stringAny("flexible_cover", "img", "imgurl", "pic", "cover").ifBlank { null }
        playlists[id] = RemotePlaylist(key, kind, name = name, coverUrl = coverUrl)
        Playlist(id, name, coverUrl,
            item.longAny("song_count", "count", "total").toInt(), item.longAny("play_count", "playcount"),
            item.longAny("suid", "userid"), item.stringAny("nickname", "username"), 0, item.stringAny("intro").ifBlank { null })
    }

    internal fun playlistRemoteKey(item: JSONObject): String =
        item.stringAny("global_collection_id", "gid", "listid", "specialid", "id")

    private suspend fun cloudPage(page: Int, pageSize: Int): JSONObject = withContext(Dispatchers.IO) {
        val auth = KuGouMusicClient.credential ?: error("请先登录")
        val cipher = KuGouMusicClient.encryptCloud(JSONObject().put("page", page).put("pagesize", pageSize).put("getkmr", 1).toString())
        val time = System.currentTimeMillis() / 1000
        val p = KuGouMusicClient.rsaEncrypt(JSONObject().put("aes", cipher.key).put("uid", auth.userId).put("token", auth.token).toString()).uppercase()
        val url = "https://mcloudservice.kugou.com/v1/get_list".toHttpUrl().newBuilder()
            .addQueryParameter("clienttime", time.toString()).addQueryParameter("mid", KuGouMusicClient.mid)
            .addQueryParameter("key", KuGouMusicClient.signParamsKey(time.toString()))
            .addQueryParameter("clientver", KuGouMusicClient.CLIENT_VERSION.toString()).addQueryParameter("appid", KuGouMusicClient.APP_ID.toString())
            .addQueryParameter("p", p).build()
        val request = Request.Builder().url(url)
            .header("User-Agent", KuGouMusicClient.USER_AGENT)
            .header("dfid", KuGouMusicClient.dfid)
            .header("mid", KuGouMusicClient.mid)
            .header("clienttime", time.toString())
            .header("kg-rc", "1")
            .header("kg-thash", "5d816a0")
            .header("kg-rec", "1")
            .header("kg-rf", "B9EDA08A64250DEFFBCADDEE00F8F25F")
            .post(cipher.bytes.toRequestBody("application/octet-stream".toMediaType()))
            .build()
        KuGouMusicClient.http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw ApiException(response.code, "云盘加载失败 (${response.code})")
            JSONObject(KuGouMusicClient.decryptCloud(response.body?.bytes() ?: byteArrayOf(), cipher.key))
        }
    }

    private const val USER_PLAYLIST_SCAN_LIMIT = 30_000

    /** 引擎侧：界面转来的整首歌单可能是别处拿的，取地址、红心都按 id 查这里，先登记上。 */
    internal fun registerAll(items: List<Track>) {
        register(items)
    }

    // ---------- 拆进程：界面 → 引擎 ----------
    //
    // 酷狗的请求体里直接带 token / userid / mid，取地址、红心还要查本对象里的歌曲、歌单登记表，
    // 所以不在 KuGouMusicClient.request 那层转发，而是界面用到的这几个接口整个交给 :music 里的引擎跑：
    // 凭证、续签、登记表都只在引擎里。引擎报的业务码原样还原成 [ApiException]。

    const val NET_COMMAND = "api.call"
    private const val NET_METHOD = "method"

    private suspend fun <T> viaEngine(method: String, args: JSONObject = JSONObject(), decode: (String) -> T): T =
        withContext(Dispatchers.IO) {
            val bundle = Bundle().apply {
                putString(NET_METHOD, method)
                EngineLink.putText(this, args.toString())
            }
            val reply = try {
                EngineLink.UiSide.call(NET_COMMAND, bundle)
            } catch (e: EngineLink.EngineCallException) {
                throw ApiException(e.code, e.message.orEmpty())
            } catch (e: EngineLink.EngineUnavailable) {
                throw IOException(e.message, e)
            }
            decode(EngineLink.readText(reply).orEmpty())
        }

    /** 引擎侧：接住界面转来的接口调用（Binder 线程，阻塞等结果）。 */
    fun serveRemote(args: Bundle): Bundle {
        val method = args.getString(NET_METHOD)
        val a = JSONObject(EngineLink.readText(args) ?: "{}")
        val text = runBlocking {
            when (method) {
                "toplists" -> Codecs.playlists(toplists())
                "recommendResource" -> Codecs.playlists(recommendResource())
                "personalizedPlaylists" -> Codecs.playlists(personalizedPlaylists(a.getInt("limit")))
                "dailySongs" -> Codecs.tracks(dailySongs())
                "playlistDetail" -> Codecs.playlistDetail(playlistDetail(a.getLong("id"), a.getInt("maxTracks")))
                "playRecords" -> Codecs.tracks(playRecords(a.getLong("uid")))
                "cloudDrive" -> Codecs.cloudDrive(cloudDrive(a.getInt("maxTracks")))
                "searchSongs" -> Codecs.tracks(searchSongs(a.getString("keywords"), a.getInt("limit")))
                "searchPlaylists" -> Codecs.playlists(searchPlaylists(a.getString("keywords"), a.getInt("limit")))
                else -> throw ApiException(-1, "未知接口：$method")
            }
        }
        return EngineLink.text(text)
    }

    private fun register(items: List<Track>): List<Track> = items.also { list -> list.forEach(::index) }

    private fun index(track: Track) {
        tracks[track.id] = track
        track.artists.forEach { if (it.id != 0L) artistNames[it.id] = it.name }
    }

    private fun rememberAuthors(authors: JSONArray?) {
        authors.objects().forEach { a ->
            val name = a.stringAny("author_name", "name")
            val id = a.longAny("author_id", "id")
            if (name.isNotBlank() && id > 0) {
                artistNames[stableId(name)] = name
                authorIds[stableId(name)] = id
            }
        }
    }

    private fun registerArtists(items: List<ArtistInfo>?): List<ArtistInfo> = items.orEmpty().also { list ->
        list.forEach {
            artistNames[it.id] = it.name
            if (it.authorId > 0) authorIds[it.id] = it.authorId
        }
    }

    private fun registerAlbums(items: List<AlbumInfo>): List<AlbumInfo> = items.also { list ->
        list.forEach {
            if (it.artistName.isNotBlank()) artistNames[it.artistId] = it.artistName
            // 合唱专辑的歌手名是拼起来的，编号只对第一个人，别记错
            if (it.authorId > 0 && !it.artistName.contains("、")) authorIds[it.artistId] = it.authorId
        }
    }

    internal fun findLikedPlaylistIndex(items: List<JSONObject>): Int {
        fun nameAt(index: Int) = items[index].stringAny("name", "listname", "specialname")
        return items.indices.firstOrNull { items[it].optInt("is_def") == 2 }
            ?: items.indices.firstOrNull { nameAt(it).contains("我喜欢") || nameAt(it).contains("红心") }
            ?: items.indices.firstOrNull { items[it].optInt("is_def") == 1 || items[it].optInt("is_default") == 1 }
            ?: items.indices.firstOrNull()
            ?: -1
    }

    internal fun decodeLyricContent(response: JSONObject): String {
        val encoded = response.optString("content")
        if (encoded.isBlank()) return ""
        val bytes = Base64.decode(encoded, Base64.DEFAULT)
        return decodeLyricBytes(response.optInt("contenttype", 1), bytes)
    }

    internal fun decodeLyricBytes(contentType: Int, bytes: ByteArray): String {
        if (contentType != 0) return bytes.toString(Charsets.UTF_8)
        if (bytes.size <= 4) return ""

        val key = intArrayOf(64, 71, 97, 119, 94, 50, 116, 71, 81, 54, 49, 45, 206, 210, 110, 105)
        val encrypted = bytes.copyOfRange(4, bytes.size)
        encrypted.indices.forEach { index -> encrypted[index] = (encrypted[index].toInt() xor key[index % key.size]).toByte() }
        return runCatching {
            InflaterInputStream(ByteArrayInputStream(encrypted)).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrDefault("")
    }
}
