package com.cloudmusic.car.player

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * 播客断点续听：每期节目（按音频那首歌的 id）听到哪里。听到最后 [DONE_TAIL_MS] 以内算听完。
 * 最多记 [MAX] 期，超了丢最早的。
 */
object PodcastProgress {
    /** 开头这几秒内不记，免得点进去马上切走也留个进度。 */
    private const val MIN_MS = 15_000L
    private const val DONE_TAIL_MS = 30_000L
    private const val MAX = 500
    const val DONE = -1L

    private var prefs: SharedPreferences? = null
    /** id → 位置毫秒；[DONE] 表示听完了。按最近更新排在后面。 */
    private val map = LinkedHashMap<Long, Long>()
    private val _version = MutableStateFlow(0)
    /** 列表页靠它知道进度变了。 */
    val version: StateFlow<Int> = _version.asStateFlow()

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("podcast_progress", Context.MODE_PRIVATE)
        prefs = p
        runCatching {
            val o = JSONObject(p.getString("items", "{}") ?: "{}")
            o.keys().forEach { k -> k.toLongOrNull()?.let { map[it] = o.optLong(k) } }
        }
    }

    /** 还没听完的位置；没记过或听完了返回 0。 */
    fun resumeAt(id: Long): Long = map[id]?.takeIf { it > 0 } ?: 0L

    fun isDone(id: Long): Boolean = map[id] == DONE

    fun get(id: Long): Long? = map[id]

    fun record(id: Long, positionMs: Long, durationMs: Long) {
        val value = when {
            durationMs > 0 && positionMs >= durationMs - DONE_TAIL_MS -> DONE
            positionMs < MIN_MS -> if (map[id] == DONE) DONE else return
            else -> positionMs
        }
        if (map[id] == value) return
        map.remove(id)
        map[id] = value
        while (map.size > MAX) map.remove(map.keys.first())
        save()
    }

    fun markDone(id: Long) {
        if (map[id] == DONE) return
        map.remove(id)
        map[id] = DONE
        save()
    }

    private fun save() {
        _version.value++
        val o = JSONObject()
        map.forEach { (k, v) -> o.put(k.toString(), v) }
        prefs?.edit()?.putString("items", o.toString())?.apply()
    }
}
