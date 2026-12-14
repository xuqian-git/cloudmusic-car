package com.cloudmusic.car.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cloudmusic.car.api.ArtistInfo
import com.cloudmusic.car.api.NeteaseApi
import com.cloudmusic.car.data.AccountStore
import com.cloudmusic.car.data.SearchHistory
import com.cloudmusic.car.player.PlayerHub
import com.cloudmusic.car.ui.LocalBottomInset
import com.cloudmusic.car.ui.Nav
import com.cloudmusic.car.ui.Route
import com.cloudmusic.car.ui.components.Artwork
import com.cloudmusic.car.ui.components.EmptyBox
import com.cloudmusic.car.ui.components.Load
import com.cloudmusic.car.ui.components.LoadContent
import com.cloudmusic.car.ui.components.pressable
import com.cloudmusic.car.ui.components.rememberLoad
import com.cloudmusic.car.ui.oem.OemButton
import com.cloudmusic.car.ui.oem.OemGridRow
import com.cloudmusic.car.ui.oem.OemIcon
import com.cloudmusic.car.ui.oem.OemIconView
import com.cloudmusic.car.ui.oem.OemLabel
import com.cloudmusic.car.ui.oem.OemTabs
import com.cloudmusic.car.ui.oem.OemTrackRow
import com.cloudmusic.car.ui.pagePadding
import com.cloudmusic.car.ui.theme.K
import com.cloudmusic.car.ui.theme.LocalLandscape
import kotlinx.coroutines.delay

private const val DefaultHint = "歌曲、歌手、专辑、歌单"

/** 进程内保存上次的搜索，返回搜索页时不丢失。 */
private object SearchMemory {
    var input = ""
    var submitted = ""
    var tab = 0
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(nav: Nav) {
    val c = K.colors
    val wide = LocalLandscape.current
    val pad = pagePadding()
    var input by rememberSaveable { mutableStateOf(SearchMemory.input) }
    var submitted by remember { mutableStateOf(SearchMemory.submitted) }
    var tab by remember { mutableIntStateOf(SearchMemory.tab) }
    var hint by remember { mutableStateOf(DefaultHint) }
    var suggestions by remember { mutableStateOf(emptyList<String>()) }
    val keyboard = LocalSoftwareKeyboardController.current
    val hostView = LocalView.current
    val focus = remember { FocusRequester() }
    val context = LocalContext.current
    remember { SearchHistory.ensureLoaded(context) }
    val history by SearchHistory.items.collectAsState()
    var confirmClear by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        NeteaseApi.searchDefaultKeyword()?.let { hint = it }
        if (submitted.isEmpty()) runCatching { focus.requestFocus() }
    }

    // 联想：停手 0.35 秒再问，免得每敲一个字发一次请求；已经搜过的词不再联想
    LaunchedEffect(input, submitted) {
        val q = input.trim()
        if (q.isEmpty() || q == submitted) {
            suggestions = emptyList()
            return@LaunchedEffect
        }
        delay(350)
        suggestions = NeteaseApi.searchSuggest(q)
    }

    fun submit(text: String = input) {
        val q = text.trim().ifEmpty { hint.takeIf { it != DefaultHint }.orEmpty() }
        if (q.isEmpty()) return
        input = q
        submitted = q
        SearchMemory.input = q
        SearchMemory.submitted = q
        SearchHistory.add(q)
        keyboard?.hide()
        // 桌面分屏里键盘由桌面代管，只认输入框失焦；FocusManager 不在桌面共享库清单里，走 View。
        hostView.clearFocus()
    }

    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier.fillMaxSize().padding(start = pad.start(), end = pad.end(), top = pad.calculateTopPadding()),
        verticalArrangement = Arrangement.spacedBy(if (wide) 16.dp else 12.dp),
    ) {
        // 驾驶员在左：「搜索」按钮放左边，输入框在右
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(
                Modifier.height(76.dp).background(c.greenButton, CircleShape).pressable { submit() }.padding(horizontal = if (wide) 36.dp else 26.dp),
                contentAlignment = Alignment.Center,
            ) { Text("搜索", color = androidx.compose.ui.graphics.Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
            Row(
                Modifier.weight(1f).height(76.dp).background(c.field, CircleShape).padding(start = 28.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OemIconView(OemIcon.Search, 30.dp, c.sub, stroke = 2.2f)
                Spacer(Modifier.width(14.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (input.isEmpty()) Text(hint, color = c.faint, fontSize = 28.sp, maxLines = 1)
                    BasicTextField(
                        value = input,
                        onValueChange = {
                            input = it
                            SearchMemory.input = it
                        },
                        singleLine = true,
                        textStyle = TextStyle(color = c.text, fontSize = 28.sp, fontWeight = FontWeight.SemiBold),
                        cursorBrush = SolidColor(c.green),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { submit() }),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                }
                if (input.isNotEmpty()) {
                    Box(
                        Modifier.size(60.dp).pressable {
                            input = ""
                            SearchMemory.input = ""
                            runCatching { focus.requestFocus() }
                        },
                        contentAlignment = Alignment.Center,
                    ) { OemIconView(OemIcon.Close, 26.dp, c.sub, stroke = 2.4f, description = "清空") }
                }
            }
        }
        if (suggestions.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OemLabel("联想")
                Spacer(Modifier.width(14.dp))
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    suggestions.forEach { s ->
                        Box(
                            Modifier.height(60.dp).background(c.button, CircleShape).pressable { submit(s) }.padding(horizontal = 24.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text(s, color = c.text, fontSize = 23.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
                    }
                }
            }
        }
        if (input.isEmpty() && history.isNotEmpty()) {
            // 输入框空着：给搜索记录，点一下直接搜
            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("搜索记录", color = c.text, fontSize = 26.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Spacer(Modifier.weight(1f))
                    Box(
                        Modifier.height(60.dp).pressable { confirmClear = true }.padding(horizontal = 20.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text("清空", color = c.sub, fontSize = 23.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
                }
                FlowRow(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = LocalBottomInset.current),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    history.forEach { s ->
                        Box(
                            Modifier.height(60.dp).background(c.button, CircleShape).pressable { submit(s) }.padding(horizontal = 24.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text(s, color = c.text, fontSize = 23.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
                    }
                }
            }
        } else if (input.isEmpty() || submitted.isEmpty()) {
            EmptyBox("输入歌名、歌手或专辑，再点「搜索」", Modifier.weight(1f).fillMaxWidth())
        } else {
            OemTabs(listOf("歌曲", "歌手", "专辑", "歌单", "播客"), tab, Modifier.fillMaxWidth(), gap = if (wide) 52.dp else 30.dp) {
                tab = it
                SearchMemory.tab = it
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (tab) {
                    0 -> SongResults(submitted, nav)
                    1 -> {
                        val loader = rememberLoad("search.artists.$submitted") { NeteaseApi.searchArtists(submitted) }
                        LoadContent(loader, Modifier.fillMaxSize()) { list ->
                            if (list.isEmpty()) EmptyBox("没有找到相关歌手", Modifier.fillMaxSize()) else CoverGrid(list, { it.id }, top = 4.dp) { a, w -> ArtistCell(nav, a, w) }
                        }
                    }
                    2 -> {
                        val loader = rememberLoad("search.albums.$submitted") { NeteaseApi.searchAlbums(submitted) }
                        LoadContent(loader, Modifier.fillMaxSize()) { list ->
                            if (list.isEmpty()) EmptyBox("没有找到相关专辑", Modifier.fillMaxSize()) else CoverGrid(list, { it.id }, top = 4.dp) { a, w -> AlbumCell(nav, a, w, a.artistName) }
                        }
                    }
                    4 -> {
                        val loader = rememberLoad("search.radios.$submitted") { NeteaseApi.searchRadios(submitted) }
                        LoadContent(loader, Modifier.fillMaxSize()) { list ->
                            if (list.isEmpty()) EmptyBox("没有找到相关播客", Modifier.fillMaxSize()) else CoverGrid(list, { it.id }, top = 4.dp) { r, w -> PodcastCell(nav, r, w) }
                        }
                    }
                    else -> {
                        val loader = rememberLoad("search.playlists.$submitted") { NeteaseApi.searchPlaylists(submitted) }
                        LoadContent(loader, Modifier.fillMaxSize()) { list ->
                            if (list.isEmpty()) EmptyBox("没有找到相关歌单", Modifier.fillMaxSize()) else CoverGrid(list, { it.id }, top = 4.dp) { p, w -> PlaylistCell(nav, p, w) }
                        }
                    }
                }
            }
        }
    }
    if (confirmClear) ClearHistoryConfirm(onConfirm = { SearchHistory.clear(); confirmClear = false }, onDismiss = { confirmClear = false })
    }
}

/** 歌曲结果。搜的正好是某位歌手时，最上面先给一张「进主页」的卡片。 */
@Composable
private fun SongResults(q: String, nav: Nav) {
    val wide = LocalLandscape.current
    val loader = rememberLoad("search.songs.$q") { NeteaseApi.searchSongs(q) }
    val artists = rememberLoad("search.artists.$q") { NeteaseApi.searchArtists(q) }
    val hit = (artists.state as? Load.Ok)?.value?.firstOrNull()?.takeIf {
        it.name.isNotBlank() && (q.contains(it.name, ignoreCase = true) || it.name.contains(q, ignoreCase = true))
    }
    val current by PlayerHub.current.collectAsState()
    AccountStore.loggedIn.collectAsState().value // 登录状态变了要重新算能不能播
    LoadContent(loader, Modifier.fillMaxSize()) { tracks ->
        if (tracks.isEmpty()) {
            EmptyBox("没有找到相关歌曲", Modifier.fillMaxSize())
        } else {
            val columns = if (wide) 2 else 1
            val rows = remember(tracks, columns) { tracks.chunked(columns) }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalBottomInset.current)) {
                if (hit != null) item(key = "hit") { ArtistHit(hit, nav) }
                items(rows, key = { it.first().id }) { row ->
                    OemGridRow(row, columns, 36.dp) { t, _ ->
                        val reason = AccountStore.unplayableReason(t)
                        OemTrackRow(t, playing = t.id == current?.id, dimmed = reason != null) {
                            // 搜索结果点歌：以整份结果作为队列
                            if (reason != null) PlayerHub.toast(reason) else PlayerHub.play(tracks, start = t, source = "搜索：$q")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtistHit(artist: ArtistInfo, nav: Nav) {
    val c = K.colors
    Row(
        Modifier
            .padding(bottom = 10.dp)
            .fillMaxWidth()
            .height(108.dp)
            .background(c.button, RoundedCornerShape(26.dp))
            .pressable { nav.open(Route.ArtistPage(artist.id, artist.name)) }
            .padding(horizontal = 26.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(artist.picUrl, 76.dp, corner = 38.dp, px = 200)
        Spacer(Modifier.width(20.dp))
        Text(artist.name, color = c.text, fontSize = 30.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Spacer(Modifier.width(14.dp))
        Text("歌手", color = c.sub, fontSize = 21.sp, maxLines = 1)
        Text("进主页 ›", color = c.greenText, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
    }
}

/** 清空搜索记录的确认框。驾驶员在左：主操作「清空」放左边。 */
@Composable
private fun ClearHistoryConfirm(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val c = K.colors
    Box(
        Modifier
            .fillMaxSize()
            .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.5f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss() },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .padding(24.dp)
                .background(c.panel, RoundedCornerShape(32.dp))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .padding(horizontal = 40.dp, vertical = 36.dp),
            verticalArrangement = Arrangement.spacedBy(30.dp),
        ) {
            Text("清空全部搜索记录？", color = c.text, fontSize = 28.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                OemButton("清空", primary = true, onClick = onConfirm)
                OemButton("取消", onClick = onDismiss)
            }
        }
    }
}
