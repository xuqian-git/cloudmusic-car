package com.kugoumusic.car.player

import android.content.Context
import android.content.SharedPreferences
import android.media.audiofx.Equalizer
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.ln

/**
 * 均衡器。挂在播放器的音频会话上（两个播放器共用同一个会话，淡入淡出时也一起生效）。
 *
 * 预设和自定义都按固定的五个频点（[FREQS]）存分贝值；车机实际给几段、每段中心频率是多少各不相同，
 * 下发时按频率的对数位置插值到车机自己的频段上。
 */
object AudioFx {
    class Preset(val key: String, val label: String, val gains: FloatArray?)

    data class State(
        /** 这台车机能不能用均衡器。 */
        val available: Boolean,
        val preset: String,
        /** 当前五个频点的分贝值（预设时是预设曲线，自定义时是自己调的）。 */
        val gains: List<Float>,
    )

    val FREQS = intArrayOf(60, 230, 910, 3600, 14000)
    const val MAX_DB = 12f
    const val OFF = "off"
    const val CUSTOM = "custom"

    val presets = listOf(
        Preset(OFF, "关闭", null),
        Preset("pop", "流行", floatArrayOf(-1f, 2f, 4f, 2f, -1f)),
        Preset("rock", "摇滚", floatArrayOf(5f, 3f, -1f, 3f, 5f)),
        Preset("vocal", "人声", floatArrayOf(-2f, 0f, 4f, 4f, 1f)),
        Preset("classical", "古典", floatArrayOf(3f, 2f, 0f, 2f, 4f)),
        Preset("bass", "低音增强", floatArrayOf(7f, 4f, 0f, 0f, 0f)),
        Preset("treble", "高音增强", floatArrayOf(0f, 0f, 1f, 4f, 6f)),
        Preset(CUSTOM, "自定义", null),
    )

    private val zero = List(FREQS.size) { 0f }
    private val _state = MutableStateFlow(State(available = false, preset = OFF, gains = zero))
    val state: StateFlow<State> = _state.asStateFlow()

    private var prefs: SharedPreferences? = null
    private var equalizer: Equalizer? = null
    private var custom: List<Float> = zero

    fun init(context: Context, audioSessionId: Int) {
        if (prefs != null) return
        val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        prefs = p
        custom = p.getString("eq_custom", null)?.split(',')?.mapNotNull { it.toFloatOrNull() }
            ?.takeIf { it.size == FREQS.size } ?: zero
        val preset = p.getString("eq_preset", OFF).takeIf { key -> presets.any { it.key == key } } ?: OFF
        equalizer = runCatching { Equalizer(0, audioSessionId) }
            .onFailure { Log.w("CloudFx", "equalizer_unavailable type=${it.javaClass.simpleName}") }
            .getOrNull()
        _state.value = State(equalizer != null, preset, gainsOf(preset))
        apply()
    }

    private fun gainsOf(preset: String): List<Float> = when (preset) {
        CUSTOM -> custom
        else -> presets.firstOrNull { it.key == preset }?.gains?.toList() ?: zero
    }

    fun select(preset: String) {
        if (presets.none { it.key == preset }) return
        _state.value = _state.value.copy(preset = preset, gains = gainsOf(preset))
        prefs?.edit()?.putString("eq_preset", preset)?.apply()
        apply()
    }

    /** 拖某个频点：从当前曲线出发改成自定义。 */
    fun setGain(index: Int, db: Float) {
        val now = _state.value
        custom = now.gains.toMutableList().also { it[index] = db.coerceIn(-MAX_DB, MAX_DB) }
        _state.value = now.copy(preset = CUSTOM, gains = custom)
        apply()
    }

    /** 拖完再落盘，拖动过程中不写。 */
    fun saveCustom() {
        prefs?.edit()?.putString("eq_preset", _state.value.preset)?.putString("eq_custom", custom.joinToString(","))?.apply()
    }

    private fun apply() {
        val eq = equalizer ?: return
        val s = _state.value
        runCatching {
            if (s.preset == OFF) {
                eq.enabled = false
                return
            }
            val range = eq.bandLevelRange
            for (band in 0 until eq.numberOfBands) {
                val hz = eq.getCenterFreq(band.toShort()) / 1000f
                val mb = (gainAt(s.gains, hz) * 100).toInt().coerceIn(range[0].toInt(), range[1].toInt())
                eq.setBandLevel(band.toShort(), mb.toShort())
            }
            eq.enabled = true
        }.onFailure { Log.w("CloudFx", "equalizer_apply_failed type=${it.javaClass.simpleName}") }
    }

    /** 五个频点之间按频率的对数位置线性插值，两头取端点值。 */
    private fun gainAt(gains: List<Float>, hz: Float): Float {
        if (hz <= FREQS.first()) return gains.first()
        if (hz >= FREQS.last()) return gains.last()
        val i = (0 until FREQS.size - 1).first { hz <= FREQS[it + 1] }
        val t = (ln(hz) - ln(FREQS[i].toFloat())) / (ln(FREQS[i + 1].toFloat()) - ln(FREQS[i].toFloat()))
        return gains[i] + (gains[i + 1] - gains[i]) * t
    }
}
