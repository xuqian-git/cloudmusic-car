package com.qqmusic.car.api

import com.paopao.music.nowplaying.LyricWord
import org.json.JSONArray
import org.json.JSONObject

/** [mid] 是 QQ 音乐的字符串编号：歌手主页、专辑页的接口只认它，数字 id 只用来在界面里当键。 */
data class Artist(val id: Long, val name: String, val mid: String = "")
data class Album(val id: Long, val name: String, val picUrl: String?, val mid: String = "")
data class Privilege(val id: Long, val fee: Int? = null, val pl: Int? = null, val st: Int? = null, val cs: Boolean? = null)

data class Track(
    val id: Long,
    val mid: String,
    val mediaMid: String,
    val songType: Int,
    val name: String,
    val artists: List<Artist>,
    val album: Album,
    val durationMs: Long,
    val privilege: Privilege? = null,
    val hasPlayableFile: Boolean = true,
) {
    val artistNames: String get() = artists.joinToString(" / ") { it.name }
    val coverUrl: String? get() = album.picUrl
    val isPlayable: Boolean get() = hasPlayableFile
    fun unplayableReason(loggedIn: Boolean, vipType: Int): String? = when {
        !isPlayable -> "暂无可播放音源"
        !loggedIn -> "登录后播放"
        else -> null
    }

    companion object {
        fun parse(o: JSONObject): Track {
            val albumJson = o.optJSONObject("album") ?: JSONObject()
            val albumMid = albumJson.optString("mid").ifEmpty { o.optString("albummid") }
            val file = o.optJSONObject("file")
            val mediaMid = file?.optString("media_mid").orEmpty().ifEmpty {
                o.optString("media_mid").ifEmpty { o.optString("strMediaMid").ifEmpty { o.optString("mid") } }
            }
            val hasFile = file?.let {
                it.optLong("size_128mp3") > 0 || it.optLong("size_96aac") > 0 || it.optLong("size_48aac") > 0
            } ?: (o.optInt("stream", 1) != 0)
            return Track(
                id = o.optLong("id").takeIf { it != 0L } ?: o.optLong("songid"),
                mid = o.optString("mid").ifEmpty { o.optString("songmid") },
                mediaMid = mediaMid,
                songType = o.optInt("type", o.optInt("songtype")),
                name = o.optString("title").ifEmpty { o.optString("name").ifEmpty { o.optString("songname") } },
                artists = (o.optJSONArray("singer") ?: o.optJSONArray("singers")).objects().map {
                    Artist(it.optLong("id"), it.optString("name").stripHighlight(), it.optString("mid"))
                },
                album = Album(
                    albumJson.optLong("id").takeIf { it != 0L } ?: o.optLong("albumid"),
                    albumJson.optString("title").ifEmpty { albumJson.optString("name").ifEmpty { o.optString("albumname") } },
                    albumCover(albumMid),
                    albumMid,
                ),
                durationMs = 1_000L * o.optLong("interval"),
                hasPlayableFile = hasFile,
            )
        }
    }
}

data class Playlist(
    val id: Long,
    val name: String,
    val coverUrl: String?,
    val trackCount: Int,
    val playCount: Long,
    val creatorId: Long,
    val creatorName: String,
    val specialType: Int,
    val subtitle: String? = null,
) {
    val isLikedSongs: Boolean get() = specialType == 5

    companion object {
        fun parse(o: JSONObject): Playlist {
            val creator = o.optJSONObject("creator")
            val cover = o.optJSONObject("cover")
            val directCover = listOf("picurl", "picUrl", "imgurl", "logo", "cover", "albumPicUrl", "layerUrl")
                .firstNotNullOfOrNull { key -> o.opt(key).takeIf { it is String } as? String }
                ?.takeIf(String::isNotBlank)
            return Playlist(
                id = o.optLong("tid").takeIf { it != 0L } ?: o.optLong("id").takeIf { it != 0L } ?: o.optLong("dissid"),
                name = o.optString("title").ifEmpty {
                    o.optString("dissname").ifEmpty { o.optString("name").ifEmpty { o.optString("dirName") } }
                },
                coverUrl = cover?.optString("default_url")?.takeIf(String::isNotBlank)
                    ?: directCover,
                trackCount = o.optInt("song_cnt", o.optInt("songnum", o.optInt("song_count"))),
                playCount = o.optLong("play_cnt").takeIf { it != 0L } ?: o.optLong("listennum"),
                creatorId = creator?.optLong("uin") ?: o.optLong("host_uin"),
                creatorName = creator?.optString("nick").orEmpty().ifEmpty { o.optString("nickname") },
                specialType = o.optInt("specialType"),
                subtitle = o.optStringOrNull("desc") ?: o.optStringOrNull("subtitle"),
            )
        }
    }
}

/** 歌手卡片 / 歌手主页头部。QQ 音乐各接口的字段名不统一，这里把见过的写法都认。 */
data class ArtistInfo(
    val id: Long,
    val name: String,
    val picUrl: String?,
    val albumSize: Int,
    val musicSize: Int,
    val followed: Boolean = false,
    val mid: String = "",
) {
    companion object {
        fun parse(o: JSONObject): ArtistInfo {
            val mid = o.firstString("singer_mid", "singerMid", "singerMID", "SingerMid", "MID", "mid")
            val numeric = o.firstLong("singer_id", "singerId", "singerID", "SingerID", "id")
            return ArtistInfo(
                id = artistKey(numeric, mid),
                name = o.firstString("singer_name", "singerName", "Name", "name", "title").stripHighlight(),
                picUrl = singerPic(mid) ?: o.firstString("singer_pic", "singerPic", "AvatarUrl", "pic").takeIf(String::isNotBlank),
                albumSize = o.optInt("albumNum"),
                musicSize = o.optInt("songNum"),
                followed = o.optBoolean("IsFollow") || o.optInt("concern_status") == 1,
                mid = mid,
            )
        }

        /** 关注列表这类接口只给字符串编号、不给数字 id：用编号算一个稳定的负数当键。 */
        fun artistKey(id: Long, mid: String): Long = if (id > 0 || mid.isBlank()) id else -(mid.hashCode().toLong() and 0x7FFFFFFF) - 1
    }
}

/** 专辑卡片 / 专辑页头部。 */
data class AlbumInfo(
    val id: Long,
    val name: String,
    val picUrl: String?,
    val artistId: Long,
    val artistName: String,
    val publishTime: Long,
    val size: Int,
    val mid: String = "",
    val artistMid: String = "",
) {
    companion object {
        fun parse(o: JSONObject): AlbumInfo {
            val mid = o.firstString("albumMid", "albumMID", "album_mid", "albummid", "mid")
            val singer = (o.optJSONArray("singers") ?: o.optJSONArray("singer_list") ?: o.optJSONArray("singer") ?: o.optJSONArray("v_singer"))
                .objects().firstOrNull()
            val artistMid = singer?.firstString("mid", "singerMid", "singerMID").orEmpty().ifBlank { o.firstString("singerMID", "singerMid", "singer_mid") }
            val artistId = singer?.firstLong("id", "singerID", "singerId")?.takeIf { it != 0L } ?: o.firstLong("singerID", "singerId", "singer_id")
            return AlbumInfo(
                id = o.firstLong("albumID", "albumId", "album_id", "albumid", "id"),
                name = o.firstString("albumName", "album_name", "name", "title").stripHighlight(),
                picUrl = albumCover(mid) ?: o.firstString("albumPic", "pic").takeIf(String::isNotBlank),
                artistId = ArtistInfo.artistKey(artistId, artistMid),
                artistName = (singer?.firstString("name", "singerName", "title").orEmpty().ifBlank { o.firstString("singerName", "singer_name") }).stripHighlight(),
                publishTime = dateMs(o.firstString("publishDate", "publicTime", "release_time", "time_public", "pubTime"))
                    ?: o.firstLong("pubtime", "pubTime").let { if (it in 1..99_999_999_999L) it * 1000 else it },
                size = o.firstLong("totalNum", "song_count", "songnum", "song_num").toInt(),
                mid = mid,
                artistMid = artistMid,
            )
        }

        private fun dateMs(text: String): Long? = runCatching {
            java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(text.take(10))?.time
        }.getOrNull()
    }
}

data class Profile(val userId: Long, val nickname: String, val avatarUrl: String?, val vipType: Int)
data class LyricLine(
    val timeMs: Long,
    val text: String,
    val translation: String?,
    /** 逐字片段；源没有逐字数据时为空。 */
    val words: List<LyricWord> = emptyList(),
)

fun JSONArray?.objects(): List<JSONObject> {
    if (this == null) return emptyList()
    return (0 until length()).mapNotNull { optJSONObject(it) }
}

fun JSONObject.optStringOrNull(key: String): String? =
    if (has(key) && !isNull(key)) optString(key).takeIf { it.isNotEmpty() } else null

fun JSONObject.optIntOrNull(key: String): Int? = if (has(key) && !isNull(key)) optInt(key) else null

fun String?.sized(size: Int): String? {
    if (this.isNullOrEmpty()) return null
    val secure = replace("http://", "https://")
    return when {
        "imageView2" in secure -> secure.replace(Regex("/w/\\d+/h/\\d+"), "/w/$size/h/$size")
        Regex("T\\d+R\\d+x\\d+M").containsMatchIn(secure) -> {
            // QQ's artwork CDN only serves a small set of fixed dimensions.
            val cdnSize = when {
                size <= 150 -> 150
                size <= 300 -> 300
                else -> 500
            }
            secure.replace(Regex("(T\\d+)R\\d+x\\d+(M)"), "$1R${cdnSize}x$cdnSize$2")
        }
        else -> secure
    }
}

fun formatDuration(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(total / 60, total % 60)
}

fun formatCount(count: Long): String = when {
    count >= 100_000_000 -> "%.1f亿".format(count / 100_000_000.0)
    count >= 10_000 -> "%.1f万".format(count / 10_000.0)
    else -> count.toString()
}

internal fun albumCover(mid: String): String? = mid.takeIf(String::isNotBlank)?.let {
    "https://y.gtimg.cn/music/photo_new/T002R500x500M000${it}.jpg"
}

internal fun singerPic(mid: String): String? = mid.takeIf(String::isNotBlank)?.let {
    "https://y.gtimg.cn/music/photo_new/T001R500x500M000${it}.jpg"
}

internal fun JSONObject.firstString(vararg keys: String): String {
    for (key in keys) (opt(key) as? String)?.takeIf(String::isNotBlank)?.let { return it }
    return ""
}

internal fun JSONObject.firstLong(vararg keys: String): Long {
    for (key in keys) {
        val value = when (val raw = opt(key)) {
            is Number -> raw.toLong()
            is String -> raw.toLongOrNull() ?: 0L
            else -> 0L
        }
        if (value != 0L) return value
    }
    return 0L
}

internal fun String.stripHighlight(): String = replace(Regex("</?em>"), "")
