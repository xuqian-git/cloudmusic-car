package com.kugoumusic.car.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kugoumusic.car.api.KuGouLoginApi
import com.kugoumusic.car.api.KuGouLoginType
import com.kugoumusic.car.api.KuGouLoginState
import com.kugoumusic.car.data.AccountStore
import com.kugoumusic.car.ui.Nav
import com.kugoumusic.car.ui.components.Artwork
import com.kugoumusic.car.ui.components.pressable
import com.kugoumusic.car.ui.oem.OemButton
import com.kugoumusic.car.ui.oem.OemCircleButton
import com.kugoumusic.car.ui.oem.OemGridRow
import com.kugoumusic.car.ui.oem.OemIcon
import com.kugoumusic.car.ui.oem.OemIconView
import com.kugoumusic.car.ui.oem.OemLabel
import com.kugoumusic.car.ui.oem.OemSegmented
import com.kugoumusic.car.ui.pagePadding
import com.kugoumusic.car.ui.theme.K
import com.kugoumusic.car.ui.theme.LocalLandscape
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ---------- 登录：扫码（酷狗 App / 企鹅号 / 微信三种） ----------

/** 分段按钮在左、标题靠右（驾驶员在左）。 */
@Composable
fun LoginScreen() {
    val c = K.colors
    val wide = LocalLandscape.current
    var type by remember { mutableStateOf(KuGouLoginType.MOBILE) }
    Column(
        Modifier.fillMaxSize().padding(horizontal = if (wide) 44.dp else 22.dp, vertical = if (wide) 32.dp else 22.dp),
        verticalArrangement = Arrangement.spacedBy(if (wide) 30.dp else 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OemSegmented(
                KuGouLoginType.entries.map { it.label }, type.ordinal, if (wide) Modifier.width(620.dp) else Modifier.weight(1f),
            ) { type = KuGouLoginType.entries[it] }
            if (wide) {
                Text(
                    "登录酷狗音乐", color = c.text, fontSize = 34.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) { QrLogin(type) }
    }
}

private enum class QrState { LOADING, WAITING, SCANNED, EXPIRED, ERROR }

@Composable
private fun QrLogin(type: KuGouLoginType) {
    val c = K.colors
    val wide = LocalLandscape.current
    var attempt by remember { mutableIntStateOf(0) }
    var qr by remember { mutableStateOf<Bitmap?>(null) }
    var state by remember { mutableStateOf(QrState.LOADING) }
    var serverMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(attempt, type) {
        state = QrState.LOADING
        qr = null
        serverMessage = null
        val session = runCatching { KuGouLoginApi.create(type) }.getOrElse {
            if (it is kotlinx.coroutines.CancellationException) throw it
            serverMessage = it.message
            state = QrState.ERROR
            return@LaunchedEffect
        }
        qr = BitmapFactory.decodeByteArray(session.image, 0, session.image.size)
        state = QrState.WAITING
        while (true) {
            delay(2000)
            val checked = runCatching { KuGouLoginApi.check(session) }
            if (checked.isFailure) {
                val error = checked.exceptionOrNull()
                if (error is kotlinx.coroutines.CancellationException) throw error
                serverMessage = error?.message
                delay(2000)
                continue
            }
            when (checked.getOrThrow()) {
                KuGouLoginState.EXPIRED, KuGouLoginState.REFUSED -> {
                    state = QrState.EXPIRED
                    return@LaunchedEffect
                }
                KuGouLoginState.SCANNED -> state = QrState.SCANNED
                KuGouLoginState.DONE -> {
                    AccountStore.onLoginSucceeded()
                    return@LaunchedEffect
                }
                KuGouLoginState.WAITING -> state = QrState.WAITING
            }
        }
    }

    val qrPanel = @Composable {
        // 二维码永远白底黑码，夜间也一样，手机才扫得出来
        Box(
            Modifier.size(if (wide) 420.dp else 400.dp).background(Color.White, RoundedCornerShape(30.dp)).padding(26.dp),
            contentAlignment = Alignment.Center,
        ) {
            val bmp = qr
            when {
                state == QrState.LOADING -> CircularProgressIndicator(color = c.green, modifier = Modifier.size(64.dp))
                bmp != null && state != QrState.ERROR -> {
                    Image(bmp.asImageBitmap(), "登录二维码", filterQuality = FilterQuality.None, modifier = Modifier.fillMaxSize())
                    if (state == QrState.EXPIRED || state == QrState.SCANNED) {
                        Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.93f)), contentAlignment = Alignment.Center) {
                            if (state == QrState.SCANNED) {
                                OemIconView(OemIcon.Check, 120.dp, c.green, stroke = 2.4f)
                            } else {
                                OemIconView(OemIcon.Refresh, 110.dp, Color(0xFF1A1D21), Modifier.pressable { attempt++ }, description = "刷新二维码")
                            }
                        }
                    }
                }
                else -> OemIconView(OemIcon.Refresh, 110.dp, Color(0xFF1A1D21), Modifier.pressable { attempt++ }, description = "重试")
            }
        }
    }
    val textPanel = @Composable { align: Alignment.Horizontal ->
        val textAlign = if (align == Alignment.End) TextAlign.End else TextAlign.Center
        Column(horizontalAlignment = align, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val (title, sub) = when (state) {
                QrState.LOADING -> "正在生成二维码" to "稍等一下"
                QrState.WAITING -> "用手机扫一扫" to "打开手机上的${type.label}，扫左边的二维码"
                QrState.SCANNED -> "已扫码" to "请在手机上点确认登录"
                QrState.EXPIRED -> "二维码过期了" to "点二维码或下面的按钮换一张"
                QrState.ERROR -> "登录没有成功" to "检查车机网络后再试"
            }
            Text(title, color = c.text, fontSize = if (wide) 46.sp else 36.sp, fontWeight = FontWeight.Bold, textAlign = textAlign)
            Text(if (wide) sub else sub.replace("左边", "下面"), color = c.sub, fontSize = 24.sp, lineHeight = 34.sp, textAlign = textAlign)
            serverMessage?.let { Text(it, color = c.greenText, fontSize = 22.sp, textAlign = textAlign) }
            if (state == QrState.EXPIRED || state == QrState.ERROR) {
                Spacer(Modifier.height(8.dp))
                OemButton("换一张二维码", icon = OemIcon.Refresh, primary = true) { attempt++ }
            }
        }
    }
    if (wide) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(72.dp)) {
            Spacer(Modifier.width(60.dp))
            qrPanel()
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { textPanel(Alignment.End) }
        }
    } else {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(36.dp, Alignment.CenterVertically)) {
            textPanel(Alignment.CenterHorizontally)
            qrPanel()
        }
    }
}

// ---------- 设置：账号 + 关于（音质、缓存在「音效」页） ----------

@Composable
fun SettingsScreen(nav: Nav) {
    val c = K.colors
    val wide = LocalLandscape.current
    val context = LocalContext.current
    val profile by AccountStore.profile.collectAsState()
    val loggedIn by AccountStore.loggedIn.collectAsState()
    val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty() }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(pagePadding()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (!wide) OemCircleButton(OemIcon.Back, "返回") { nav.back() }
        OemLabel("账号")
        Row(
            Modifier.fillMaxWidth().background(c.bar, RoundedCornerShape(26.dp)).padding(horizontal = 28.dp, vertical = 22.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (loggedIn) OemButton("退出登录", horizontalPadding = if (wide) 30.dp else 20.dp) { AccountStore.logout() }
            Column(Modifier.weight(1f).padding(horizontal = 20.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    if (!loggedIn) "还没登录" else profile?.nickname ?: "加载中…",
                    color = c.text, fontSize = 30.sp, fontWeight = FontWeight.Bold, maxLines = 1, textAlign = TextAlign.End,
                )
                val vip = when {
                    !loggedIn -> "登录后才能看到自己的歌单和收藏"
                    (profile?.vipType ?: 0) > 0 -> "酷狗会员"
                    else -> "普通用户"
                }
                Text(vip, color = c.sub, fontSize = 22.sp, textAlign = TextAlign.End)
            }
            Artwork(profile?.avatarUrl, 92.dp, corner = 46.dp, px = 200)
        }
        Spacer(Modifier.height(8.dp))
        OemLabel("关于")
        Column(
            Modifier.fillMaxWidth().background(c.bar, RoundedCornerShape(26.dp)).padding(horizontal = 28.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("酷狗音乐 车机版 $version", color = c.text, fontSize = 26.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End)
            Text(
                "根据公开酷狗音乐接口行为独立实现。\n本应用为非官方客户端，与酷狗音乐无关。",
                color = c.sub, fontSize = 21.sp, lineHeight = 30.sp, textAlign = TextAlign.End,
            )
        }
    }
}
