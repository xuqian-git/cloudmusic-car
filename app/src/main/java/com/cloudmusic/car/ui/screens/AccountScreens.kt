package com.cloudmusic.car.ui.screens

import android.graphics.Bitmap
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
import com.cloudmusic.car.api.NeteaseApi
import com.cloudmusic.car.data.AccountStore
import com.cloudmusic.car.ui.Nav
import com.cloudmusic.car.ui.components.Artwork
import com.cloudmusic.car.ui.components.pressable
import com.cloudmusic.car.ui.oem.OemButton
import com.cloudmusic.car.ui.oem.OemCircleButton
import com.cloudmusic.car.ui.oem.OemGridRow
import com.cloudmusic.car.ui.oem.OemIcon
import com.cloudmusic.car.ui.oem.OemIconView
import com.cloudmusic.car.ui.oem.OemLabel
import com.cloudmusic.car.ui.oem.OemSegmented
import com.cloudmusic.car.ui.pagePadding
import com.cloudmusic.car.ui.theme.K
import com.cloudmusic.car.ui.theme.LocalLandscape
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ---------- 登录：扫码 / 手机号 ----------

/** 分段按钮在左、标题靠右（驾驶员在左）。默认扫码，手机号是第二个。 */
@Composable
fun LoginScreen() {
    val c = K.colors
    val wide = LocalLandscape.current
    var tab by remember { mutableIntStateOf(0) }
    Column(
        Modifier.fillMaxSize().padding(horizontal = if (wide) 44.dp else 22.dp, vertical = if (wide) 32.dp else 22.dp),
        verticalArrangement = Arrangement.spacedBy(if (wide) 30.dp else 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OemSegmented(listOf("扫码登录", "手机号登录"), tab, if (wide) Modifier.width(440.dp) else Modifier.weight(1f)) { tab = it }
            if (wide) {
                Text(
                    "登录网易云音乐", color = c.text, fontSize = 34.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (tab == 0) QrLogin() else PhoneLogin()
        }
    }
}

private enum class QrState { LOADING, WAITING, SCANNED, EXPIRED, ERROR }

@Composable
private fun QrLogin() {
    val c = K.colors
    val wide = LocalLandscape.current
    var attempt by remember { mutableIntStateOf(0) }
    var qr by remember { mutableStateOf<Bitmap?>(null) }
    var state by remember { mutableStateOf(QrState.LOADING) }
    var serverMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(attempt) {
        state = QrState.LOADING
        qr = null
        val key = runCatching { NeteaseApi.qrKey() }.getOrElse {
            state = QrState.ERROR
            return@LaunchedEffect
        }
        qr = qrBitmap(NeteaseApi.qrLoginUrl(key))
        state = QrState.WAITING
        while (true) {
            delay(2000)
            val (code, message) = runCatching { NeteaseApi.qrCheck(key) }.getOrDefault(801 to "")
            serverMessage = if (code in 800..803) null else "$message ($code)"
            when (code) {
                800 -> {
                    state = QrState.EXPIRED
                    return@LaunchedEffect
                }
                802 -> state = QrState.SCANNED
                803 -> {
                    AccountStore.onLoginSucceeded()
                    return@LaunchedEffect
                }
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
                QrState.WAITING -> "用手机扫一扫" to "打开手机上的网易云音乐，扫左边的二维码"
                QrState.SCANNED -> "已扫码" to "请在手机上点确认登录"
                QrState.EXPIRED -> "二维码过期了" to "点二维码或下面的按钮换一张"
                QrState.ERROR -> "网络不通" to "检查车机网络后再试"
            }
            Text(title, color = c.text, fontSize = if (wide) 46.sp else 36.sp, fontWeight = FontWeight.Bold, textAlign = textAlign)
            Text(if (wide) sub else sub.replace("左边", "下面"), color = c.sub, fontSize = 24.sp, textAlign = textAlign)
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

private fun qrBitmap(text: String, size: Int = 512): Bitmap {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 0))
    val pixels = IntArray(size * size) { i ->
        if (matrix[i % size, i / size]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}

/**
 * 手机号 + 短信验证码。用自己的大数字键盘，不弹系统输入法；键盘在左，输入框和按钮在右。
 * 验证码直接发给网易云，登录成功后凭据只存在车机本地。
 */
@Composable
private fun PhoneLogin() {
    val c = K.colors
    val wide = LocalLandscape.current
    val scope = rememberCoroutineScope()
    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    // 0 = 正在输手机号，1 = 正在输验证码
    var field by remember { mutableIntStateOf(0) }
    var countdown by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val phoneOk = phone.length == 11 && phone.startsWith("1")

    LaunchedEffect(countdown > 0) {
        while (countdown > 0) {
            delay(1000)
            countdown--
        }
    }
    val press = { key: String ->
        message = null
        when (key) {
            "清空" -> if (field == 0) phone = "" else code = ""
            "删除" -> if (field == 0) phone = phone.dropLast(1) else code = code.dropLast(1)
            else -> if (field == 0) {
                if (phone.length < 11) phone += key
            } else if (code.length < 6) {
                code += key
            }
        }
    }
    val send: () -> Unit = {
        when {
            busy -> Unit
            !phoneOk -> message = "先输入 11 位手机号"
            countdown > 0 -> Unit
            else -> {
                busy = true
                scope.launch {
                    runCatching { NeteaseApi.sendSmsCode(phone) }
                        .onSuccess {
                            countdown = 60
                            field = 1
                            message = "验证码已发到手机"
                        }
                        .onFailure { message = it.message?.takeIf(String::isNotBlank) ?: "验证码没发出去，稍后再试" }
                    busy = false
                }
            }
        }
    }
    val login: () -> Unit = {
        when {
            busy -> Unit
            !phoneOk -> message = "先输入 11 位手机号"
            code.length < 4 -> message = "先输入短信里的验证码"
            else -> {
                busy = true
                scope.launch {
                    runCatching { NeteaseApi.loginCellphone(phone, code) }
                        .onSuccess { AccountStore.onLoginSucceeded() }
                        .onFailure { message = it.message?.takeIf(String::isNotBlank) ?: "登录失败，请重试" }
                    busy = false
                }
            }
        }
    }

    val keyHeight = if (wide) 104.dp else 78.dp
    val keypad: @Composable (Modifier) -> Unit = { m ->
        Column(m, verticalArrangement = Arrangement.spacedBy(if (wide) 16.dp else 10.dp)) {
            if (wide) OemLabel("数字键盘")
            listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "清空", "0", "删除").chunked(3).forEach { row ->
                OemGridRow(row, 3, if (wide) 16.dp else 10.dp) { k, _ ->
                    Box(
                        Modifier.fillMaxWidth().height(keyHeight).background(c.button, RoundedCornerShape(24.dp)).pressable { press(k) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(k, color = c.text, fontSize = if (k.length > 1) 28.sp else 40.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
    val fieldHeight = if (wide) 100.dp else 80.dp
    val fields: @Composable (Modifier) -> Unit = { m ->
        Column(m, verticalArrangement = Arrangement.spacedBy(if (wide) 22.dp else 12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OemLabel("手机号")
                InputBox(field == 0, fieldHeight, Modifier.fillMaxWidth(), onClick = { field = 0 }) {
                    Text("+86", color = c.sub, fontSize = 30.sp, modifier = Modifier.padding(end = 20.dp))
                    Text(
                        if (phone.isEmpty()) "点这里输入" else spacedPhone(phone),
                        color = if (phone.isEmpty()) c.faint else c.text,
                        fontSize = if (phone.isEmpty()) 28.sp else if (wide) 44.sp else 36.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OemLabel("短信验证码")
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    InputBox(field == 1, fieldHeight, Modifier.weight(1f), onClick = { field = 1 }) {
                        Text(
                            if (code.isEmpty()) "验证码" else code.toList().joinToString(" "),
                            color = if (code.isEmpty()) c.faint else c.text,
                            fontSize = if (code.isEmpty()) 28.sp else if (wide) 44.sp else 36.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                        )
                    }
                    OemButton(
                        if (countdown > 0) "$countdown 秒后重发" else "获取验证码",
                        height = fieldHeight, horizontalPadding = if (wide) 26.dp else 16.dp, onClick = send,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                OemButton(if (busy) "请稍候" else "登 录", primary = true, height = if (wide) 88.dp else 80.dp, horizontalPadding = if (wide) 80.dp else 48.dp, onClick = login)
                Text(
                    message ?: "停车后再输入\n验证码只发给网易云，不经过跑跑",
                    color = if (message != null) c.greenText else c.sub, fontSize = 21.sp, lineHeight = 30.sp, textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
    if (wide) {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(64.dp)) {
            keypad(Modifier.width(620.dp))
            fields(Modifier.weight(1f).fillMaxHeight().padding(top = 36.dp))
        }
    } else {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            fields(Modifier.fillMaxWidth())
            keypad(Modifier.fillMaxWidth())
        }
    }
}

private fun spacedPhone(digits: String): String = buildString {
    digits.forEachIndexed { i, ch ->
        if (i == 3 || i == 7) append(' ')
        append(ch)
    }
}

@Composable
private fun InputBox(active: Boolean, height: Dp, modifier: Modifier, onClick: () -> Unit, content: @Composable () -> Unit) {
    val c = K.colors
    Row(
        modifier
            .height(height)
            .background(c.field, RoundedCornerShape(24.dp))
            .border(3.dp, if (active) c.green else Color.Transparent, RoundedCornerShape(24.dp))
            .pressable(onClick = onClick)
            .padding(horizontal = 30.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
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
                    (profile?.vipType ?: 0) >= 100 -> "黑胶 SVIP"
                    (profile?.vipType ?: 0) > 0 -> "黑胶 VIP"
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
            Text("网易云音乐 车机版 $version", color = c.text, fontSize = 26.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End)
            Text(
                "接口与加密实现移植自 github.com/missuo/kumone（LGPL-3.0）。\n本应用为非官方客户端，与网易云音乐无关。",
                color = c.sub, fontSize = 21.sp, lineHeight = 30.sp, textAlign = TextAlign.End,
            )
        }
    }
}
