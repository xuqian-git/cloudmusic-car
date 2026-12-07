package com.cloudmusic.car.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import kotlin.math.min

/**
 * 原车风配色（2026-12 重做）：悬浮面板、浅灰蓝按钮、原车绿强调，白天 / 夜间各一套。
 *
 * 前半段字段是新界面用的；后半段是改版前页面还在用的旧语义名，已指向新配色，等那些页面重做完再删。
 */
@Immutable
data class AppColors(
    val isDark: Boolean,
    /** 面板外面那一圈（原车是模糊壁纸，这里用纯色）。 */
    val stage: Color,
    val panel: Color,
    /** 选中块：左列当前分类、分段按钮当前项。 */
    val selected: Color,
    /** 浅灰蓝大按钮。 */
    val button: Color,
    val line: Color,
    val text: Color,
    val sub: Color,
    val faint: Color,
    /** 进度条、开关的底轨。 */
    val track: Color,
    /** 底部播放条、卡片。 */
    val bar: Color,
    val segment: Color,
    val field: Color,
    /** 原车绿：开关、下划线、播放键。上面只放图标，不放字。 */
    val green: Color,
    /** 当绿色用在文字上时用这个，保证看得清。 */
    val greenText: Color,
    /** 上面要放白字的绿色按钮底。 */
    val greenButton: Color,
    // ---- 旧语义名 ----
    val background: Color,
    val sidebar: Color,
    val card: Color,
    val fill: Color,
    val label: Color,
    val secondary: Color,
    val separator: Color,
    val glass: Color,
    val glassBorder: Color,
    val accent: Color,
)

// 主题色：网易云红。字段名还叫 green，是从原车绿改过来的，全工程都在用，不值得为改名动一遍
private val Green = Color(0xFFEC4141)

private fun palette(
    isDark: Boolean, stage: Long, panel: Long, selected: Long, button: Long, line: Long, text: Long, sub: Long,
    faint: Long, track: Long, bar: Long, segment: Long, field: Long, greenText: Long,
) = AppColors(
    isDark = isDark,
    stage = Color(stage), panel = Color(panel), selected = Color(selected), button = Color(button), line = Color(line),
    text = Color(text), sub = Color(sub), faint = Color(faint), track = Color(track), bar = Color(bar),
    segment = Color(segment), field = Color(field),
    green = Green, greenText = Color(greenText), greenButton = Color(0xFFD83A3A),
    background = Color(panel), sidebar = Color(panel), card = Color(bar), fill = Color(button), label = Color(text),
    secondary = Color(sub), separator = Color(line), glass = Color(bar), glassBorder = Color.Transparent,
    accent = Color(greenText),
)

private val Light = palette(
    isDark = false, stage = 0xFFD5DAE4, panel = 0xFFF1F2F7, selected = 0xFFFFFFFF, button = 0xFFE0E5F0, line = 0xFFDCDFE8,
    text = 0xFF121212, sub = 0xFF5F5F66, faint = 0xFF8A8B93, track = 0xFFDDE1EB, bar = 0xFFFFFFFF, segment = 0xFFE4E6EF,
    field = 0xFFFFFFFF, greenText = 0xFFCF2F2F,
)

private val Dark = palette(
    isDark = true, stage = 0xFF050507, panel = 0xFF0F0E14, selected = 0xFF3E3639, button = 0xFF232226, line = 0xFF26252B,
    text = 0xFFF4F4F4, sub = 0xFFA3A2A6, faint = 0xFF6E6D72, track = 0xFF2E2D33, bar = 0xFF19191A, segment = 0xFF19191A,
    field = 0xFF19191A, greenText = 0xFFFF6464,
)

val LocalAppColors = staticCompositionLocalOf { Light }

/** 是否宽版布局（左列导航）。窄分区（1/3 竖条）为 false，导航在底部。 */
val LocalLandscape = staticCompositionLocalOf { true }

object K {
    val colors: AppColors @Composable get() = LocalAppColors.current
}

/**
 * 主题 + 车机自适应缩放。
 *
 * 按实际窗口像素重新算 density：宽版按「至少 1440 宽、1000 高」排，窄版按「至少 750 宽、1000 高」排，
 * 多出来的空间留给内容区。
 *
 * 两个基准宽度是按车上实际分区配的（2560×1440 的屏，2/3 分区约 1640×1260，1/3 分区约 850×1260）：
 * 这样两种分区算出来的缩放几乎一样（约 1.14），字和按钮一样大。早先宽版按 1600、窄版按 620，
 * 1/3 分区比 2/3 分区大两成——一边挤、一边下面空一截（2026-12-07 用户反馈）。
 */
@Composable
fun CloudMusicTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) Dark else Light
    val scheme = if (colors.isDark) {
        darkColorScheme(primary = colors.accent, background = colors.panel, surface = colors.panel)
    } else {
        lightColorScheme(primary = colors.accent, background = colors.panel, surface = colors.panel)
    }
    BoxWithConstraints {
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        val wide = widthPx >= heightPx * WIDE_ASPECT
        val (baseW, baseH) = if (wide) 1440f to 1000f else 750f to 1000f
        val scale = min(widthPx / baseW, heightPx / baseH).coerceAtLeast(0.4f)
        val fontScale = LocalConfiguration.current.fontScale.coerceIn(0.85f, 1.3f)
        CompositionLocalProvider(
            LocalDensity provides Density(scale, fontScale),
            LocalAppColors provides colors,
            LocalLandscape provides wide,
        ) {
            MaterialTheme(colorScheme = scheme) {
                // 去掉 Material 默认的固定行高，大字号多行文本才不会重叠
                CompositionLocalProvider(LocalTextStyle provides TextStyle.Default, content = content)
            }
        }
    }
}

/** 宽高比到这个值才用左列导航的宽版，再窄就用底部导航的窄版。 */
private const val WIDE_ASPECT = 1.15f
