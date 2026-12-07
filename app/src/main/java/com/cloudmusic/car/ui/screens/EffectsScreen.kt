package com.cloudmusic.car.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cloudmusic.car.data.AudioQuality
import com.cloudmusic.car.data.MusicCache
import com.cloudmusic.car.data.Settings
import com.cloudmusic.car.data.formatCacheSize
import com.cloudmusic.car.player.AudioFx
import com.cloudmusic.car.ui.Nav
import com.cloudmusic.car.ui.TabbedRoot
import com.cloudmusic.car.ui.components.pressable
import com.cloudmusic.car.ui.oem.OemButton
import com.cloudmusic.car.ui.oem.OemGridRow
import com.cloudmusic.car.ui.oem.OemIcon
import com.cloudmusic.car.ui.oem.OemIconView
import com.cloudmusic.car.ui.oem.OemLabel
import com.cloudmusic.car.ui.oem.OemSegmented
import com.cloudmusic.car.ui.oem.OemSwitch
import com.cloudmusic.car.ui.pagePadding
import com.cloudmusic.car.ui.theme.K
import com.cloudmusic.car.ui.theme.LocalLandscape
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 「音效」一级页：均衡器和歌曲衔接、音质、缓存。 */
@Composable
fun EffectsRoot(nav: Nav) {
    TabbedRoot(listOf("音效", "音质", "缓存"), nav.effectsTab, { nav.effectsTab = it }) { tab ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(pagePadding()),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            when (tab) {
                0 -> SoundTab()
                1 -> QualityTab()
                else -> CacheTab()
            }
        }
    }
}

// ---------- 音效 ----------

@Composable
private fun SoundTab() {
    val wide = LocalLandscape.current
    val eq by AudioFx.state.collectAsState()
    val presets: @Composable (Modifier) -> Unit = { m ->
        Column(m, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            OemLabel(if (eq.available) "均衡器" else "均衡器（这台车机不支持，选了也不会变）")
            AudioFx.presets.chunked(if (wide) 4 else 2).forEach { row ->
                OemGridRow(row, if (wide) 4 else 2, 16.dp) { p, _ ->
                    PresetButton(p.label, p.key == eq.preset) { AudioFx.select(p.key) }
                }
            }
        }
    }
    val bands: @Composable (Modifier) -> Unit = { m ->
        Column(m, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            OemLabel("${AudioFx.presets.first { it.key == eq.preset }.label} · 各频段（上下拖动）")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                eq.gains.forEachIndexed { i, db ->
                    BandSlider(bandName(AudioFx.FREQS[i]), db, dimmed = eq.preset == AudioFx.OFF) { AudioFx.setGain(i, it) }
                }
            }
        }
    }
    if (wide) {
        Row(horizontalArrangement = Arrangement.spacedBy(44.dp)) {
            presets(Modifier.weight(1f))
            bands(Modifier.width(420.dp))
        }
    } else {
        presets(Modifier.fillMaxWidth())
        bands(Modifier.fillMaxWidth())
    }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        OemLabel("歌曲衔接")
        CrossfadeCard()
    }
}

private fun bandName(hz: Int) = if (hz >= 1000) "${(hz / 100) / 10f}k".replace(".0k", "k") else "$hz"

@Composable
private fun PresetButton(text: String, selected: Boolean, onClick: () -> Unit) {
    val c = K.colors
    Row(
        Modifier
            .fillMaxWidth()
            .height(84.dp)
            .background(if (selected) c.selected else c.button, RoundedCornerShape(22.dp))
            .border(3.dp, if (selected) c.green else Color.Transparent, RoundedCornerShape(22.dp))
            .pressable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (selected) {
            OemIconView(OemIcon.Check, 26.dp, c.greenText, stroke = 2.6f)
            Spacer(Modifier.width(8.dp))
        }
        Text(text, color = c.text, fontSize = 25.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** 竖着的频段滑杆：整条 72dp 宽都能按，点哪跳哪，按住上下拖。滑块位置只在绘制时读。 */
@Composable
private fun BandSlider(name: String, db: Float, dimmed: Boolean, onChange: (Float) -> Unit) {
    val c = K.colors
    val value by rememberUpdatedState(db)
    val emit by rememberUpdatedState(onChange)
    val trackColor = c.track
    val fill = if (dimmed) c.faint else c.green
    val line = c.line
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            (if (db > 0.05f) "+" else "") + db.roundToInt(),
            color = if (dimmed) c.faint else c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1,
        )
        Box(
            Modifier
                .size(72.dp, 214.dp)
                .pointerInput(Unit) {
                    val knob = 22.dp.toPx()
                    fun at(y: Float) = (1f - ((y - knob) / (size.height - knob * 2)).coerceIn(0f, 1f)) * 2 * AudioFx.MAX_DB - AudioFx.MAX_DB
                    detectTapGestures { emit(at(it.y)); AudioFx.saveCustom() }
                }
                .pointerInput(Unit) {
                    val knob = 22.dp.toPx()
                    fun at(y: Float) = (1f - ((y - knob) / (size.height - knob * 2)).coerceIn(0f, 1f)) * 2 * AudioFx.MAX_DB - AudioFx.MAX_DB
                    detectVerticalDragGestures(onDragEnd = { AudioFx.saveCustom() }) { change, _ ->
                        change.consume()
                        emit(at(change.position.y))
                    }
                }
                .drawBehind {
                    val knob = 22.dp.toPx()
                    val w = 12.dp.toPx()
                    val x = (size.width - w) / 2
                    val top = knob
                    val bottom = size.height - knob
                    val r = CornerRadius(w / 2)
                    drawRoundRect(trackColor, Offset(x, top), Size(w, bottom - top), r)
                    val f = ((value + AudioFx.MAX_DB) / (2 * AudioFx.MAX_DB)).coerceIn(0f, 1f)
                    val y = bottom - (bottom - top) * f
                    drawRoundRect(fill, Offset(x, y), Size(w, bottom - y), r)
                    drawCircle(line, knob, Offset(size.width / 2, y))
                    drawCircle(Color.White, knob - 1.5.dp.toPx(), Offset(size.width / 2, y))
                },
        )
        Text(name, color = c.sub, fontSize = 20.sp, maxLines = 1)
    }
}

@Composable
private fun CrossfadeCard() {
    val c = K.colors
    val wide = LocalLandscape.current
    val on by Settings.crossfade.collectAsState()
    val seconds by Settings.crossfadeSeconds.collectAsState()
    val manual by Settings.crossfadeManual.collectAsState()
    Column(Modifier.fillMaxWidth().background(c.bar, RoundedCornerShape(26.dp)).padding(horizontal = 28.dp, vertical = 8.dp)) {
        SwitchRow("歌曲之间淡入淡出", "上一首结尾和下一首开头叠在一起，中间不停顿", on, Settings::setCrossfade)
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
        val choices = Settings.crossfadeChoices
        val seg: @Composable (Modifier) -> Unit = { m ->
            OemSegmented(choices.map { "$it 秒" }, choices.indexOf(seconds), m, height = 64.dp) { Settings.setCrossfadeSeconds(choices[it]) }
        }
        if (wide) {
            Row(Modifier.fillMaxWidth().height(92.dp), verticalAlignment = Alignment.CenterVertically) {
                seg(Modifier.width(520.dp))
                Text("叠加时长", color = c.text, fontSize = 26.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
            }
        } else {
            Column(Modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("叠加时长", color = c.text, fontSize = 26.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End, modifier = Modifier.fillMaxWidth())
                seg(Modifier.fillMaxWidth())
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
        SwitchRow("手动切歌也淡入淡出", "关掉时，点下一首或方向盘切歌立刻切", manual, Settings::setCrossfadeManual)
    }
}

@Composable
private fun SwitchRow(title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val c = K.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        OemSwitch(checked, onChange = onChange)
        Column(Modifier.weight(1f).padding(start = 20.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = c.text, fontSize = 26.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End)
            Text(sub, color = c.sub, fontSize = 20.sp, textAlign = TextAlign.End)
        }
    }
}

// ---------- 音质 ----------

@Composable
private fun QualityTab() {
    val c = K.colors
    val wide = LocalLandscape.current
    val quality by Settings.quality.collectAsState()
    OemLabel("没有权限的音质会自动降到能放的那一档")
    AudioQuality.entries.chunked(if (wide) 4 else 2).forEach { row ->
        OemGridRow(row, if (wide) 4 else 2, 16.dp) { q, _ ->
            val selected = q == quality
            Column(
                Modifier
                    .fillMaxWidth()
                    .height(132.dp)
                    .background(if (selected) c.selected else c.button, RoundedCornerShape(22.dp))
                    .border(3.dp, if (selected) c.green else Color.Transparent, RoundedCornerShape(22.dp))
                    .pressable { Settings.setQuality(q) }
                    .padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.End,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (selected) {
                        OemIconView(OemIcon.Check, 26.dp, c.greenText, stroke = 2.6f)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(q.label, color = c.text, fontSize = 30.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                Text(q.detail, color = c.sub, fontSize = 20.sp, maxLines = 1)
            }
        }
    }
}

// ---------- 缓存 ----------

@Composable
private fun CacheTab() {
    val c = K.colors
    val stats by MusicCache.stats.collectAsState()
    val scope = rememberCoroutineScope()
    var clearing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { MusicCache.refreshStats() }
    val limit by MusicCache.audioLimitGb.collectAsState()
    val wide = LocalLandscape.current
    OemLabel("听过的歌会留在车机里，下次不用再下")
    Row(
        Modifier.fillMaxWidth().background(c.bar, RoundedCornerShape(26.dp)).padding(horizontal = 28.dp, vertical = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OemButton(if (clearing) "清理中" else "清理缓存") {
            if (!clearing) {
                clearing = true
                scope.launch {
                    MusicCache.clear()
                    clearing = false
                }
            }
        }
        Column(Modifier.weight(1f).padding(start = 20.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("已用 ${formatCacheSize(stats.totalBytes)}", color = c.text, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Text(
                "音乐 ${formatCacheSize(stats.audioBytes)} · 图片 ${formatCacheSize(stats.imageBytes)} · 歌词 ${formatCacheSize(stats.lyricBytes)}",
                color = c.sub, fontSize = 20.sp, textAlign = TextAlign.End,
            )
        }
    }
    val choices = MusicCache.audioLimitChoices
    val seg: @Composable (Modifier) -> Unit = { m ->
        OemSegmented(choices.map { "$it GB" }, choices.indexOf(limit), m, height = 64.dp) { i -> scope.launch { MusicCache.setAudioLimitGb(choices[i]) } }
    }
    val title: @Composable (Modifier) -> Unit = { m ->
        Column(m, horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("音乐最多占用", color = c.text, fontSize = 26.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End)
            Text("满了自动删掉最久没听的；调小会马上清到新上限以内", color = c.sub, fontSize = 20.sp, textAlign = TextAlign.End)
        }
    }
    if (wide) {
        Row(
            Modifier.fillMaxWidth().background(c.bar, RoundedCornerShape(26.dp)).padding(horizontal = 28.dp, vertical = 22.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            seg(Modifier.width(520.dp))
            title(Modifier.weight(1f).padding(start = 20.dp))
        }
    } else {
        Column(
            Modifier.fillMaxWidth().background(c.bar, RoundedCornerShape(26.dp)).padding(horizontal = 28.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            title(Modifier.fillMaxWidth())
            seg(Modifier.fillMaxWidth())
        }
    }
}
