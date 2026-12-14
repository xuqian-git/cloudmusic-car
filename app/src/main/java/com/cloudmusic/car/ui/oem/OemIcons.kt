package com.cloudmusic.car.ui.oem

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 原车风线条图标。
 *
 * 用安卓自带的 Path / Canvas 画进位图再贴上去（沿用以前做功能包时的写法，那时用不了 Compose 矢量图标）。
 * 画布是 24×24 的格子。
 */
enum class OemIcon(internal val solid: Boolean = false, internal val draw: Path.() -> Unit) {
    Back(draw = { moveTo(15f, 5f); lineTo(8f, 12f); lineTo(15f, 19f) }),
    Down(draw = { moveTo(5f, 9f); lineTo(12f, 16f); lineTo(19f, 9f) }),
    Chevron(draw = { moveTo(9f, 5f); lineTo(16f, 12f); lineTo(9f, 19f) }),
    Close(draw = { moveTo(6f, 6f); lineTo(18f, 18f); moveTo(18f, 6f); lineTo(6f, 18f) }),
    Check(draw = { moveTo(5f, 12.5f); lineTo(9.5f, 17f); lineTo(19f, 7.5f) }),
    Plus(draw = { moveTo(12f, 5f); lineTo(12f, 19f); moveTo(5f, 12f); lineTo(19f, 12f) }),
    Star(draw = {
        for (i in 0 until 10) {
            val r = if (i % 2 == 0) 9.2f else 4.2f
            val a = -PI / 2 + i * PI / 5
            val x = 12f + (r * cos(a)).toFloat()
            val y = 12.6f + (r * sin(a)).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }),
    User(draw = {
        addCircle(12f, 8f, 4f, Path.Direction.CW)
        moveTo(4.5f, 20f)
        arcTo(RectF(4.5f, 12.5f, 19.5f, 27.5f), 180f, 180f)
        close()
    }),
    Search(draw = { addCircle(11f, 11f, 6.5f, Path.Direction.CW); moveTo(16f, 16f); lineTo(20.5f, 20.5f) }),
    Equalizer(draw = {
        moveTo(5f, 9f); lineTo(5f, 15f); moveTo(9f, 5f); lineTo(9f, 19f); moveTo(13f, 8f); lineTo(13f, 16f)
        moveTo(17f, 4f); lineTo(17f, 20f); moveTo(21f, 10f); lineTo(21f, 14f)
    }),
    Settings(draw = {
        moveTo(4f, 7f); lineTo(14f, 7f); moveTo(18f, 7f); lineTo(20f, 7f); moveTo(4f, 17f); lineTo(6f, 17f)
        moveTo(10f, 17f); lineTo(20f, 17f); moveTo(16f, 5f); lineTo(16f, 9f); moveTo(8f, 15f); lineTo(8f, 19f)
    }),
    Heart(draw = {
        moveTo(12f, 20f)
        cubicTo(5f, 15.5f, 4.5f, 12f, 4.5f, 10f)
        cubicTo(4.5f, 7.2f, 6.5f, 5.7f, 8.5f, 5.7f)
        cubicTo(10f, 5.7f, 11.3f, 6.5f, 12f, 7.8f)
        cubicTo(12.7f, 6.5f, 14f, 5.7f, 15.5f, 5.7f)
        cubicTo(17.5f, 5.7f, 19.5f, 7.2f, 19.5f, 10f)
        cubicTo(19.5f, 12f, 19f, 15.5f, 12f, 20f)
        close()
    }),
    Calendar(draw = {
        addRoundRect(RectF(5f, 6f, 19f, 20f), 2f, 2f, Path.Direction.CW)
        moveTo(5f, 10f); lineTo(19f, 10f); moveTo(9f, 3f); lineTo(9f, 7f); moveTo(15f, 3f); lineTo(15f, 7f)
    }),
    Radio(draw = {
        addArc(RectF(4f, 4f, 20f, 20f), 180f, 180f)
        addArc(RectF(8f, 8f, 16f, 16f), 180f, 180f)
        moveTo(12f, 12f); lineTo(12f, 20f)
    }),
    Chart(draw = { moveTo(5f, 20f); lineTo(5f, 10f); moveTo(12f, 20f); lineTo(12f, 4f); moveTo(19f, 20f); lineTo(19f, 13f) }),
    AddToList(draw = {
        moveTo(4f, 7f); lineTo(16f, 7f); moveTo(4f, 12f); lineTo(12f, 12f); moveTo(4f, 17f); lineTo(12f, 17f)
        moveTo(18f, 12f); lineTo(18f, 20f); moveTo(14f, 16f); lineTo(22f, 16f)
    }),
    Disc(draw = { addCircle(12f, 12f, 9f, Path.Direction.CW); addCircle(12f, 12f, 2.5f, Path.Direction.CW) }),
    Loop(draw = { loopArrows() }),
    LoopOne(draw = { loopArrows(); moveTo(11f, 10.6f); lineTo(12.3f, 9.6f); lineTo(12.3f, 14.6f) }),
    Sort(draw = {
        moveTo(8f, 19f); lineTo(8f, 5f); moveTo(4f, 9f); lineTo(8f, 5f); lineTo(12f, 9f)
        moveTo(16f, 5f); lineTo(16f, 19f); moveTo(12f, 15f); lineTo(16f, 19f); lineTo(20f, 15f)
    }),
    Shuffle(draw = {
        moveTo(3f, 7f); lineTo(6f, 7f); lineTo(16f, 17f); lineTo(20f, 17f)
        moveTo(3f, 17f); lineTo(6f, 17f); lineTo(9f, 14f)
        moveTo(13f, 10f); lineTo(16f, 7f); lineTo(20f, 7f)
        moveTo(18f, 4.5f); lineTo(20.5f, 7f); lineTo(18f, 9.5f)
        moveTo(18f, 14.5f); lineTo(20.5f, 17f); lineTo(18f, 19.5f)
    }),
    Queue(draw = {
        moveTo(4f, 7f); lineTo(20f, 7f); moveTo(4f, 12f); lineTo(15f, 12f); moveTo(4f, 17f); lineTo(15f, 17f)
        moveTo(19f, 12f); lineTo(19f, 18f)
    }),
    Lyrics(draw = {
        moveTo(4f, 6f); lineTo(20f, 6f); moveTo(4f, 11f); lineTo(16f, 11f); moveTo(4f, 16f); lineTo(20f, 16f)
        moveTo(4f, 21f); lineTo(12f, 21f)
    }),
    Dislike(draw = { addCircle(12f, 12f, 8.5f, Path.Direction.CW); moveTo(6f, 6f); lineTo(18f, 18f) }),
    Note(draw = {
        moveTo(9f, 17.5f); lineTo(9f, 6f); lineTo(19f, 4f); lineTo(19f, 15.5f)
        addCircle(6.5f, 17.5f, 2.5f, Path.Direction.CW); addCircle(16.5f, 15.5f, 2.5f, Path.Direction.CW)
    }),
    Refresh(draw = {
        addArc(RectF(4.5f, 4.5f, 19.5f, 19.5f), -50f, 300f)
        moveTo(15f, 4.5f); lineTo(19.2f, 4.9f); lineTo(18.8f, 9.1f)
    }),
    /** 「更多」三个点。 */
    More(solid = true, draw = {
        addCircle(5f, 12f, 1.9f, Path.Direction.CW); addCircle(12f, 12f, 1.9f, Path.Direction.CW); addCircle(19f, 12f, 1.9f, Path.Direction.CW)
    }),
    /** 按钮右下角的小三角：点了会进下一级。 */
    Corner(solid = true, draw = { moveTo(21f, 7f); lineTo(21f, 21f); lineTo(7f, 21f); close() }),
    Play(solid = true, draw = { moveTo(7.5f, 4.5f); lineTo(7.5f, 19.5f); lineTo(20f, 12f); close() }),
    Pause(solid = true, draw = {
        addRoundRect(RectF(6.5f, 5f, 10.5f, 19f), 1f, 1f, Path.Direction.CW)
        addRoundRect(RectF(13.5f, 5f, 17.5f, 19f), 1f, 1f, Path.Direction.CW)
    }),
    Previous(solid = true, draw = {
        addRect(6f, 5f, 8f, 19f, Path.Direction.CW)
        moveTo(20f, 5f); lineTo(20f, 19f); lineTo(10f, 12f); close()
    }),
    Next(solid = true, draw = {
        addRect(16f, 5f, 18f, 19f, Path.Direction.CW)
        moveTo(4f, 5f); lineTo(4f, 19f); lineTo(14f, 12f); close()
    }),
}

private fun Path.loopArrows() {
    moveTo(17f, 3f); lineTo(20f, 6f); lineTo(17f, 9f)
    moveTo(4f, 11f); lineTo(4f, 9f); quadTo(4f, 6f, 7f, 6f); lineTo(20f, 6f)
    moveTo(7f, 21f); lineTo(4f, 18f); lineTo(7f, 15f)
    moveTo(20f, 13f); lineTo(20f, 15f); quadTo(20f, 18f, 17f, 18f); lineTo(4f, 18f)
}

/**
 * @param filled 线条图标画成实心（左列当前分类、已喜欢的红心）；本来就是实心的图标不受影响。
 * @param stroke 线宽，单位是 24 格里的格数。
 */
@Composable
fun OemIconView(
    icon: OemIcon,
    size: Dp,
    tint: Color,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    stroke: Float = 1.8f,
    description: String? = null,
) {
    val px = (size.value * LocalDensity.current.density).roundToInt().coerceAtLeast(1)
    val bitmap = remember(icon, px, tint, filled, stroke) { render(icon, px, tint.toArgb(), filled, stroke).asImageBitmap() }
    Image(bitmap, description, modifier.size(size))
}

private fun render(icon: OemIcon, px: Int, argb: Int, filled: Boolean, stroke: Float): Bitmap {
    val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.scale(px / 24f, px / 24f)
    val path = Path().apply(icon.draw)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = argb
        strokeWidth = stroke
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        style = when {
            icon.solid -> Paint.Style.FILL
            filled -> Paint.Style.FILL_AND_STROKE
            else -> Paint.Style.STROKE
        }
    }
    canvas.drawPath(path, paint)
    return bitmap
}
