package com.kugoumusic.car.ui.oem

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kugoumusic.car.api.Track
import com.kugoumusic.car.ui.components.Artwork
import com.kugoumusic.car.ui.LocalTrackMenu
import com.kugoumusic.car.ui.components.pressable
import com.kugoumusic.car.ui.theme.K

/** 顶部文字标签页：当前项粗黑字 + 绿色短下划线。放不下时可以横向滑。 */
@Composable
fun OemTabs(names: List<String>, selected: Int, modifier: Modifier = Modifier, gap: Dp = 52.dp, onSelect: (Int) -> Unit) {
    val c = K.colors
    Row(
        modifier.height(64.dp).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(gap),
        verticalAlignment = Alignment.Top,
    ) {
        names.forEachIndexed { i, name ->
            val on = i == selected
            val color by animateColorAsState(if (on) c.text else c.sub, label = "tab")
            Column(
                Modifier.fillMaxHeight().pressable { onSelect(i) }.padding(top = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(name, color = color, fontSize = 28.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
                Spacer(Modifier.height(10.dp))
                Box(Modifier.size(40.dp, 6.dp).background(if (on) c.green else Color.Transparent, CircleShape))
            }
        }
    }
}

/** 分段按钮：灰轨 + 白色选中块。 */
@Composable
fun OemSegmented(names: List<String>, selected: Int, modifier: Modifier = Modifier, height: Dp = 68.dp, onSelect: (Int) -> Unit) {
    val c = K.colors
    Row(
        modifier.height(height).background(c.segment, CircleShape).padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        names.forEachIndexed { i, name ->
            val on = i == selected
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(if (on) c.selected else Color.Transparent, CircleShape)
                    .pressable { onSelect(i) },
                contentAlignment = Alignment.Center,
            ) {
                Text(name, color = if (on) c.text else c.sub, fontSize = 24.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
            }
        }
    }
}

@Composable
fun OemSwitch(checked: Boolean, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) {
    val c = K.colors
    val x by animateDpAsState(if (checked) 41.dp else 5.dp, label = "switch")
    val bg by animateColorAsState(if (checked) c.green else c.track, label = "switchBg")
    Box(modifier.size(84.dp, 48.dp).background(bg, CircleShape).pressable { onChange(!checked) }) {
        Box(Modifier.offset(x = x, y = 5.dp).size(38.dp).background(Color.White, CircleShape))
    }
}

/** 灰色小标题。 */
@Composable
fun OemLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, color = K.colors.sub, fontSize = 22.sp, maxLines = 1, modifier = modifier)
}

/** 浅灰蓝大按钮；primary 为绿底白字。 */
@Composable
fun OemButton(
    text: String,
    modifier: Modifier = Modifier,
    icon: OemIcon? = null,
    primary: Boolean = false,
    height: Dp = 76.dp,
    horizontalPadding: Dp = 30.dp,
    iconTint: Color? = null,
    iconFilled: Boolean = false,
    onClick: () -> Unit,
) {
    val c = K.colors
    val fg = if (primary) Color.White else c.text
    Row(
        modifier
            .height(height)
            .background(if (primary) c.greenButton else c.button, RoundedCornerShape(22.dp))
            .pressable(onClick = onClick)
            .padding(horizontal = horizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            OemIconView(icon, 28.dp, iconTint ?: fg, filled = iconFilled, stroke = 2f)
            Spacer(Modifier.width(10.dp))
        }
        Text(text, color = fg, fontSize = 25.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** 圆形图标钮（返回、收起）。 */
@Composable
fun OemCircleButton(icon: OemIcon, description: String, modifier: Modifier = Modifier, size: Dp = 68.dp, enabled: Boolean = true, onClick: () -> Unit) {
    val c = K.colors
    Box(
        modifier.size(size).background(c.button, CircleShape).pressable(enabled, onClick),
        contentAlignment = Alignment.Center,
    ) {
        OemIconView(icon, 30.dp, if (enabled) c.text else c.faint, stroke = 2.2f, description = description)
    }
}

/** 不带底色的图标钮（播放条里的上一首 / 下一首等）。 */
@Composable
fun OemIconButton(
    icon: OemIcon,
    description: String,
    modifier: Modifier = Modifier,
    touch: Dp = 64.dp,
    size: Dp = 34.dp,
    tint: Color = K.colors.text,
    filled: Boolean = false,
    onClick: () -> Unit,
) {
    Box(modifier.size(touch).pressable(onClick = onClick), contentAlignment = Alignment.Center) {
        OemIconView(icon, size, tint, filled = filled, description = description)
    }
}

/** 绿色圆形播放 / 暂停键。 */
@Composable
fun OemPlayButton(playing: Boolean, size: Dp, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.size(size).background(K.colors.green, CircleShape).pressable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        OemIconView(if (playing) OemIcon.Pause else OemIcon.Play, size * 0.42f, Color.White, description = if (playing) "暂停" else "播放")
    }
}

/** 歌曲行最左边的「⋯」：打开这首歌的操作面板（喜欢 / 加歌单 / 歌手 / 专辑）。放左边是因为驾驶员在左。 */
@Composable
fun OemMoreButton(track: Track, modifier: Modifier = Modifier) {
    val open = LocalTrackMenu.current
    Box(modifier.size(64.dp, 72.dp).pressable { open(track) }.padding(end = 8.dp), contentAlignment = Alignment.Center) {
        OemIconView(OemIcon.More, 32.dp, K.colors.sub, description = "更多")
    }
}

/** 紧凑歌曲行：小封面 + 歌名在左，歌手靠右。 */
@Composable
fun OemTrackRow(track: Track, modifier: Modifier = Modifier, playing: Boolean = false, dimmed: Boolean = false, onClick: () -> Unit) {
    val c = K.colors
    Column(modifier.pressable(onClick = onClick)) {
        Row(Modifier.fillMaxWidth().height(77.dp), verticalAlignment = Alignment.CenterVertically) {
            OemMoreButton(track)
            Artwork(track.album.picUrl, 56.dp, corner = 12.dp, px = 160)
            Spacer(Modifier.width(18.dp))
            Text(
                track.name,
                color = when {
                    playing -> c.greenText
                    dimmed -> c.faint
                    else -> c.text
                },
                fontSize = 25.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(18.dp))
            Text(
                track.artistNames, color = c.sub, fontSize = 21.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End, modifier = Modifier.widthIn(max = 300.dp),
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
    }
}

/** 带序号的歌曲行（歌手热门歌曲、专辑曲目）：序号 + 歌名在左，[trailing] 靠右。 */
@Composable
fun OemNumberRow(
    number: Int,
    title: String,
    trailing: String,
    modifier: Modifier = Modifier,
    playing: Boolean = false,
    dimmed: Boolean = false,
    track: Track? = null,
    onClick: () -> Unit,
) {
    val c = K.colors
    Column(modifier.pressable(onClick = onClick)) {
        Row(Modifier.fillMaxWidth().height(77.dp), verticalAlignment = Alignment.CenterVertically) {
            if (track != null) OemMoreButton(track)
            Box(Modifier.width(56.dp), contentAlignment = Alignment.Center) {
                if (playing) {
                    OemIconView(OemIcon.Equalizer, 28.dp, c.green, stroke = 2.2f)
                } else {
                    Text("$number", color = c.faint, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                }
            }
            Text(
                title,
                color = when {
                    playing -> c.greenText
                    dimmed -> c.faint
                    else -> c.text
                },
                fontSize = 25.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 12.dp),
            )
            Text(
                trailing, color = c.sub, fontSize = 21.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End, modifier = Modifier.widthIn(max = 300.dp).padding(start = 18.dp),
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
    }
}

/** 分类小按钮：选中是白底 + 绿边。 */
@Composable
fun OemChip(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = K.colors
    Box(
        modifier
            .height(64.dp)
            .background(if (selected) c.selected else c.button, CircleShape)
            .border(3.dp, if (selected) c.green else Color.Transparent, CircleShape)
            .pressable(onClick = onClick)
            .padding(horizontal = 28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = c.text, fontSize = 24.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
    }
}

/** 等分成 [columns] 列的一行，格子之间留 [gap]；格子内容拿到自己的宽度。不够一行的位置留空。 */
@Composable
fun <T> OemGridRow(items: List<T>, columns: Int, gap: Dp, modifier: Modifier = Modifier, cell: @Composable (T, Dp) -> Unit) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val w = (maxWidth - gap * (columns - 1)) / columns
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            items.forEach { item -> Box(Modifier.width(w).clip(RoundedCornerShape(0.dp))) { cell(item, w) } }
        }
    }
}
