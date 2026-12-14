package com.cloudmusic.car.api

import com.paopao.music.nowplaying.LyricWord
import org.json.JSONArray
import org.json.JSONObject

data class Artist(val id: Long, val name: String)

data class Album(val id: Long, val name: String, val picUrl: String?)

/** 每首歌的可播放性信息（接口里平行返回的 privileges，或内嵌在歌曲里）。 */
data class Privilege(val id: Long, val fee: Int?, val pl: Int?, val st: Int?, val cs: Boolean?)

data class Track(
    val id: Long,
    val name: String,
    val artists: List<Artist>,
    val album: Album,
    val durationMs: Long,
    val fee: Int,
    val noCopyright: Boolean,
    val privilege: Privilege?,
    /** 播客节目才有：节目本身的信息（音频就是这首「歌」）。 */
    val program: ProgramInfo? = null,
) {
    val isPodcast: Boolean get() = program != null

    val artistNames: String get() = artists.joinToString(" / ") { it.name }

    /** 与 Kumone 的 playability 判断一致（参考 YesPlayMusic）。返回 null 表示可播放，否则为原因。 */
    fun unplayableReason(isLoggedIn: Boolean, vipType: Int): String? {
        program?.let { return if (it.paid) "付费节目" else null }
        val p = privilege
        if ((p?.pl ?: 0) > 0) return null
        if (isLoggedIn && p?.cs == true) return null
        when (p?.fee ?: fee) {
            1 -> return if (vipType > 0) null else "VIP 专属"
            4 -> return "付费专辑"
        }
        if (noCopyright) return "无版权"
        if (p?.st != null && p.st < 0 && isLoggedIn) return "已下架"
        return null
    }

    companion object {
        /** 兼容 v3 结构（ar/al/dt）与旧结构（artists/album/duration）。 */
        fun parse(o: JSONObject, privilege: Privilege? = null): Track {
            val artists = (o.optJSONArray("ar") ?: o.optJSONArray("artists"))
                .objects().map { Artist(it.optLong("id"), it.optString("name")) }
            val al = o.optJSONObject("al") ?: o.optJSONObject("album")
            return Track(
                id = o.optLong("id"),
                name = o.optString("name"),
                artists = artists,
                album = Album(al?.optLong("id") ?: 0, al?.optString("name").orEmpty(), al?.optStringOrNull("picUrl")),
                durationMs = if (o.has("dt")) o.optLong("dt") else o.optLong("duration"),
                fee = o.optInt("fee"),
                noCopyright = o.has("noCopyrightRcmd") && !o.isNull("noCopyrightRcmd"),
                privilege = privilege ?: o.optJSONObject("privilege")?.let(::parsePrivilege),
            )
        }

        fun parsePrivilege(o: JSONObject) = Privilege(
            id = o.optLong("id"),
            fee = o.optIntOrNull("fee"),
            pl = o.optIntOrNull("pl"),
            st = o.optIntOrNull("st"),
            cs = if (o.has("cs")) o.optBoolean("cs") else null,
        )

        /** 解析歌曲数组，并按 id 挂上平行的 privileges。 */
        fun parseList(songs: JSONArray?, privileges: JSONArray?): List<Track> {
            val byId = privileges.objects().associateBy({ it.optLong("id") }, ::parsePrivilege)
            return songs.objects().map { parse(it, byId[it.optLong("id")]) }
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
    /** 自动创建的"我喜欢的音乐"歌单。 */
    val isLikedSongs: Boolean get() = specialType == 5

    companion object {
        fun parse(o: JSONObject): Playlist {
            val creator = o.optJSONObject("creator")
            return Playlist(
                id = o.optLong("id"),
                name = o.optString("name"),
                coverUrl = o.optStringOrNull("picUrl") ?: o.optStringOrNull("coverImgUrl"),
                trackCount = o.optInt("trackCount"),
                playCount = if (o.has("playCount")) o.optDouble("playCount").toLong() else o.optLong("playcount"),
                creatorId = creator?.optLong("userId") ?: 0,
                creatorName = creator?.optString("nickname").orEmpty(),
                specialType = o.optInt("specialType"),
                subtitle = o.optStringOrNull("copywriter") ?: o.optStringOrNull("updateFrequency"),
            )
        }
    }
}

/** 播客节目里歌曲之外的那部分信息。 */
data class ProgramInfo(
    val programId: Long,
    val radioId: Long,
    val radioName: String,
    val description: String?,
    val createTime: Long,
    val serialNum: Int,
    /** 付费节目且没买过：拿不到音频。 */
    val paid: Boolean,
)

/** 一档播客（网易云叫「电台」）。 */
data class PodcastRadio(
    val id: Long,
    val name: String,
    val picUrl: String?,
    val djName: String,
    val category: String,
    val programCount: Int,
    val subCount: Long,
    val desc: String?,
    val subscribed: Boolean,
    val paid: Boolean,
) {
    companion object {
        fun parse(o: JSONObject) = PodcastRadio(
            id = o.optLong("id"),
            name = o.optString("name"),
            picUrl = o.optStringOrNull("picUrl") ?: o.optStringOrNull("intervenePicUrl"),
            djName = o.optJSONObject("dj")?.optStringOrNull("nickname") ?: o.optStringOrNull("rcmdtext").orEmpty(),
            category = o.optString("category"),
            programCount = o.optInt("programCount"),
            subCount = o.optLong("subCount"),
            desc = o.optStringOrNull("desc") ?: o.optStringOrNull("rcmdText") ?: o.optStringOrNull("rcmdtext"),
            subscribed = o.optBoolean("subed"),
            paid = o.optInt("radioFeeType") != 0 && !o.optBoolean("buyed"),
        )
    }
}

/** 节目 → 可以直接交给播放器的 [Track]（id 用节目音频那首歌的 id）。没有音频的返回 null。 */
fun parseProgram(o: JSONObject, radio: PodcastRadio? = null): Track? {
    val song = o.optJSONObject("mainSong") ?: return null
    val songId = song.optLong("id").takeIf { it > 0 } ?: o.optLong("mainTrackId").takeIf { it > 0 } ?: return null
    val r = o.optJSONObject("radio")
    val radioId = r?.optLong("id")?.takeIf { it > 0 } ?: radio?.id ?: 0
    val radioName = r?.optStringOrNull("name") ?: radio?.name.orEmpty()
    val dj = o.optJSONObject("dj")?.optStringOrNull("nickname") ?: radio?.djName.orEmpty()
    val paid = (o.optInt("programFeeType") != 0 || (r?.optInt("radioFeeType") ?: 0) != 0) && !o.optBoolean("buyed")
    return Track(
        id = songId,
        name = o.optString("name"),
        artists = listOf(Artist(0, dj)),
        album = Album(radioId, radioName, o.optStringOrNull("coverUrl") ?: r?.optStringOrNull("picUrl") ?: radio?.picUrl),
        durationMs = o.optLong("duration").takeIf { it > 0 } ?: song.optLong("duration"),
        fee = 0,
        noCopyright = false,
        privilege = null,
        program = ProgramInfo(
            programId = o.optLong("id"),
            radioId = radioId,
            radioName = radioName,
            description = o.optStringOrNull("description")?.trim(),
            createTime = o.optLong("createTime"),
            serialNum = o.optInt("serialNum"),
            paid = paid,
        ),
    )
}

/** 歌手卡片 / 歌手主页头部。 */
data class ArtistInfo(val id: Long, val name: String, val picUrl: String?, val albumSize: Int, val musicSize: Int, val followed: Boolean = false) {
    companion object {
        fun parse(o: JSONObject) = ArtistInfo(
            id = o.optLong("id"),
            name = o.optString("name"),
            picUrl = o.optStringOrNull("picUrl") ?: o.optStringOrNull("img1v1Url") ?: o.optStringOrNull("cover") ?: o.optStringOrNull("avatar"),
            albumSize = o.optInt("albumSize"),
            musicSize = o.optInt("musicSize"),
            followed = o.optBoolean("followed"),
        )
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
) {
    companion object {
        fun parse(o: JSONObject): AlbumInfo {
            val artist = o.optJSONObject("artist") ?: o.optJSONArray("artists").objects().firstOrNull()
            return AlbumInfo(
                id = o.optLong("id"),
                name = o.optString("name"),
                picUrl = o.optStringOrNull("picUrl") ?: o.optStringOrNull("cover"),
                artistId = artist?.optLong("id") ?: 0,
                artistName = artist?.optString("name").orEmpty(),
                publishTime = o.optLong("publishTime"),
                size = o.optInt("size"),
            )
        }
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

// ---------- JSON helpers ----------

fun JSONArray?.objects(): List<JSONObject> {
    if (this == null) return emptyList()
    return (0 until length()).mapNotNull { optJSONObject(it) }
}

fun JSONObject.optStringOrNull(key: String): String? =
    if (has(key) && !isNull(key)) optString(key).takeIf { it.isNotEmpty() } else null

fun JSONObject.optIntOrNull(key: String): Int? = if (has(key) && !isNull(key)) optInt(key) else null

/** 网易云图片 CDN 缩放：`<url>?param=WyH`，并升级为 https。 */
fun String?.sized(size: Int): String? {
    if (this.isNullOrEmpty()) return null
    // 保留接口给的原始协议：部分车机系统 CA 旧，强转 https 后封面握手失败且无日志（日志 1139）
    return this + (if ("?" in this) "&" else "?") + "param=${size}y$size"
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
