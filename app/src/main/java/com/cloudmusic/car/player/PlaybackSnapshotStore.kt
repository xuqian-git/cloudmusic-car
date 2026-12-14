package com.cloudmusic.car.player

import android.content.Context
import com.cloudmusic.car.api.Album
import com.cloudmusic.car.api.Artist
import com.cloudmusic.car.api.ProgramInfo
import com.cloudmusic.car.api.Track
import com.paopao.music.nowplaying.PlayModes
import org.json.JSONArray
import org.json.JSONObject

internal data class PlaybackSnapshot(
    val tracks: List<Track>,
    val currentIndex: Int,
    val positionMs: Long,
    val sourceName: String?,
    val sourceId: Long,
    val mode: PlayMode,
)

internal object PlaybackSnapshotStore {
    private const val PREFS = "playback_snapshot"
    private const val KEY_QUEUE = "queue"
    private const val KEY_POSITION = "position_ms"
    private const val KEY_POSITION_MEDIA_ID = "position_media_id"
    private const val KEY_PLAY_MODE = "play_mode"

    private lateinit var context: Context

    fun init(context: Context) {
        this.context = context.applicationContext
    }

    fun saveQueue(
        tracks: List<Track>,
        currentIndex: Int,
        sourceName: String?,
        sourceId: Long,
        mode: PlayMode,
    ) {
        if (tracks.isEmpty() || currentIndex !in tracks.indices) return
        val root = JSONObject().apply {
            put("tracks", JSONArray().apply { tracks.forEach { put(it.toJson()) } })
            put("currentIndex", currentIndex)
            put("sourceName", sourceName ?: JSONObject.NULL)
            put("sourceId", sourceId)
            put("mode", mode.name)
        }
        prefs().edit().putString(KEY_QUEUE, root.toString()).apply()
    }

    fun savePosition(mediaId: String?, positionMs: Long) {
        if (mediaId.isNullOrEmpty()) return
        prefs().edit()
            .putString(KEY_POSITION_MEDIA_ID, mediaId)
            .putLong(KEY_POSITION, positionMs.coerceAtLeast(0L))
            .apply()
    }

    fun savePlayMode(mode: Int) {
        prefs().edit().putInt(KEY_PLAY_MODE, mode).apply()
    }

    /** 旧版把随机 / 循环存在队列快照里，首次读取时迁移过来并落盘。 */
    fun restorePlayMode(): Int {
        val prefs = prefs()
        if (prefs.contains(KEY_PLAY_MODE)) return prefs.getInt(KEY_PLAY_MODE, PlayModes.SEQUENTIAL)
        val legacy = prefs.getString(KEY_QUEUE, null)?.let { runCatching { JSONObject(it) }.getOrNull() }
        val mode = when {
            legacy?.optBoolean("shuffle") == true -> PlayModes.SHUFFLE
            legacy?.optInt("repeatMode") == androidx.media3.common.Player.REPEAT_MODE_ONE -> PlayModes.REPEAT_ONE
            else -> PlayModes.SEQUENTIAL
        }
        savePlayMode(mode)
        return mode
    }

    fun restore(): PlaybackSnapshot? = runCatching {
        val root = JSONObject(prefs().getString(KEY_QUEUE, null) ?: return null)
        val tracksJson = root.getJSONArray("tracks")
        val tracks = (0 until tracksJson.length()).map { tracksJson.getJSONObject(it).toTrack() }
        val currentIndex = root.optInt("currentIndex", 0)
        if (tracks.isEmpty() || currentIndex !in tracks.indices) return null
        val currentId = tracks[currentIndex].id.toString()
        val position = if (prefs().getString(KEY_POSITION_MEDIA_ID, null) == currentId) {
            prefs().getLong(KEY_POSITION, 0L)
        } else 0L
        PlaybackSnapshot(
            tracks = tracks,
            currentIndex = currentIndex,
            positionMs = position.coerceAtMost(tracks[currentIndex].durationMs.coerceAtLeast(0L)),
            sourceName = root.optString("sourceName").takeIf { !root.isNull("sourceName") && it.isNotEmpty() },
            sourceId = root.optLong("sourceId"),
            mode = runCatching { PlayMode.valueOf(root.optString("mode")) }.getOrDefault(PlayMode.NORMAL),
        )
    }.getOrNull()

    private fun prefs() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun Track.toJson() = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("artists", JSONArray().apply {
            artists.forEach { artist -> put(JSONObject().put("id", artist.id).put("name", artist.name)) }
        })
        put("album", JSONObject().put("id", album.id).put("name", album.name).put("picUrl", album.picUrl ?: JSONObject.NULL))
        put("durationMs", durationMs)
        put("fee", fee)
        put("noCopyright", noCopyright)
        program?.let { p ->
            put("program", JSONObject().apply {
                put("programId", p.programId)
                put("radioId", p.radioId)
                put("radioName", p.radioName)
                put("description", p.description ?: JSONObject.NULL)
                put("createTime", p.createTime)
                put("serialNum", p.serialNum)
                put("paid", p.paid)
            })
        }
    }

    private fun JSONObject.toTrack(): Track {
        val artistsJson = getJSONArray("artists")
        val artists = (0 until artistsJson.length()).map { index ->
            artistsJson.getJSONObject(index).let { Artist(it.getLong("id"), it.getString("name")) }
        }
        val albumJson = getJSONObject("album")
        return Track(
            id = getLong("id"),
            name = getString("name"),
            artists = artists,
            album = Album(
                albumJson.getLong("id"),
                albumJson.getString("name"),
                albumJson.optString("picUrl").takeIf { !albumJson.isNull("picUrl") && it.isNotEmpty() },
            ),
            durationMs = getLong("durationMs"),
            fee = optInt("fee"),
            noCopyright = optBoolean("noCopyright"),
            privilege = null,
            program = optJSONObject("program")?.let { p ->
                ProgramInfo(
                    programId = p.optLong("programId"),
                    radioId = p.optLong("radioId"),
                    radioName = p.optString("radioName"),
                    description = p.optString("description").takeIf { !p.isNull("description") && it.isNotEmpty() },
                    createTime = p.optLong("createTime"),
                    serialNum = p.optInt("serialNum"),
                    paid = p.optBoolean("paid"),
                )
            },
        )
    }
}
