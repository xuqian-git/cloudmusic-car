package com.kugoumusic.car.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

/**
 * 手动搜索的记录（语音点歌不记）。只在界面进程用，单独一个文件，免得和引擎进程写的 settings 互相覆盖。
 * 不分账号；重复的挪到最前；最多 [MAX] 条。
 */
object SearchHistory {
    private const val MAX = 20
    private const val KEY = "items"
    private var prefs: SharedPreferences? = null
    private val _items = MutableStateFlow<List<String>>(emptyList())
    val items: StateFlow<List<String>> = _items.asStateFlow()

    fun ensureLoaded(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("search_history", Context.MODE_PRIVATE)
        prefs = p
        _items.value = runCatching {
            val arr = JSONArray(p.getString(KEY, "[]"))
            List(arr.length()) { arr.getString(it) }.filter { it.isNotBlank() }.take(MAX)
        }.getOrDefault(emptyList())
    }

    fun add(query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        val next = (listOf(q) + _items.value.filter { it != q }).take(MAX)
        if (next == _items.value) return
        _items.value = next
        save(next)
    }

    fun clear() {
        _items.value = emptyList()
        save(emptyList())
    }

    private fun save(list: List<String>) {
        prefs?.edit()?.putString(KEY, JSONArray(list).toString())?.apply()
    }
}
