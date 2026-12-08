package com.kugoumusic.car.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.kugoumusic.car.ui.components.MemoryCache
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kugoumusic.car.api.AlbumInfo
import com.kugoumusic.car.api.ArtistInfo
import com.kugoumusic.car.api.KuGouMusicApi
import com.kugoumusic.car.api.Playlist
import com.kugoumusic.car.api.Track
import com.kugoumusic.car.api.formatDuration
import com.kugoumusic.car.data.AccountStore
import com.kugoumusic.car.player.PlayerHub
import com.kugoumusic.car.ui.LocalBottomInset
import com.kugoumusic.car.ui.Nav
import com.kugoumusic.car.ui.Route
import com.kugoumusic.car.ui.components.Artwork
import com.kugoumusic.car.ui.components.EmptyBox
import com.kugoumusic.car.ui.components.Load
import com.kugoumusic.car.ui.components.LoadContent
import com.kugoumusic.car.ui.components.pressable
import com.kugoumusic.car.ui.components.rememberLoad
import com.kugoumusic.car.ui.oem.OemButton
import com.kugoumusic.car.ui.oem.OemChip
import com.kugoumusic.car.ui.oem.OemCircleButton
import com.kugoumusic.car.ui.oem.OemGridRow
import com.kugoumusic.car.ui.oem.OemIcon
import com.kugoumusic.car.ui.oem.OemNumberRow
import com.kugoumusic.car.ui.oem.OemTabs
import com.kugoumusic.car.ui.pagePadding
import com.kugoumusic.car.ui.theme.K
import com.kugoumusic.car.ui.theme.LocalLandscape
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------- 推荐页里的三个标签页：歌单广场 / 新碟上架 / 歌手榜 ----------

/** 第一个是推荐歌单（单独的接口），其余是广场分类。 */
private val plazaCategories = listOf("推荐") + KuGouMusicApi.plazaCategories.map { it.first }

private val albumAreas = listOf("华语" to "chn", "欧美" to "eur", "韩国" to "kor", "日本" to "jpn")

@Composable
fun PlazaScreen(nav: Nav) {
    val index = nav.plazaCategory.coerceIn(0, plazaCategories.lastIndex)
    val category = plazaCategories[index]
    val loader = rememberLoad("plaza.$category") {
        if (index == 0) KuGouMusicApi.highQualityPlaylists() else KuGouMusicApi.topPlaylists(category)
    }
    ChipPage(plazaCategories, index, { nav.plazaCategory = it }) {
        LoadContent(loader, Modifier.fillMaxSize()) { list ->
            if (list.isEmpty()) EmptyBox("这个分类暂时没有歌单", Modifier.fillMaxSize()) else CoverGrid(list, { it.id }) { p, w -> PlaylistCell(nav, p, w) }
        }
    }
}

@Composable
fun NewAlbumsScreen(nav: Nav) {
    val index = nav.newAlbumArea.coerceIn(0, albumAreas.lastIndex)
    val loader = rememberLoad("newalbums.${albumAreas[index].second}") { KuGouMusicApi.newAlbums(albumAreas[index].second) }
    ChipPage(albumAreas.map { it.first }, index, { nav.newAlbumArea = it }) {
        LoadContent(loader, Modifier.fillMaxSize()) { list ->
            if (list.isEmpty()) EmptyBox("暂时没有新碟", Modifier.fillMaxSize()) else CoverGrid(list, { it.id }) { a, w -> AlbumCell(nav, a, w, a.artistName) }
        }
    }
}

@Composable
fun TopArtistsScreen(nav: Nav) {
    val loader = rememberLoad("topartists") { KuGouMusicApi.topArtists() }
    val pad = pagePadding()
    Box(Modifier.fillMaxSize().padding(start = pad.start(), end = pad.end())) {
        LoadContent(loader, Modifier.fillMaxSize()) { list ->
            CoverGrid(list, { it.id }, top = pad.calculateTopPadding()) { a, w -> ArtistCell(nav, a, w) }
        }
    }
}

/** 上面一排可横滑的分类按钮，下面是内容。 */
@Composable
private fun ChipPage(names: List<String>, selected: Int, onSelect: (Int) -> Unit, content: @Composable () -> Unit) {
    val pad = pagePadding()
    Column(Modifier.fillMaxSize().padding(start = pad.start(), end = pad.end(), top = pad.calculateTopPadding())) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            names.forEachIndexed { i, name -> OemChip(name, i == selected) { onSelect(i) } }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
    }
}

internal fun PaddingValues.start() = calculateLeftPadding(androidx.compose.ui.unit.LayoutDirection.Ltr)
internal fun PaddingValues.end() = calculateRightPadding(androidx.compose.ui.unit.LayoutDirection.Ltr)

/** 封面网格：宽版 6 列、窄版 3 列，按行懒加载（滚到才加载封面）。 */
@Composable
internal fun <T> CoverGrid(list: List<T>, key: (T) -> Long, top: Dp = 20.dp, cell: @Composable (T, Dp) -> Unit) {
    val wide = LocalLandscape.current
    val columns = if (wide) 6 else 3
    val rows = remember(list, columns) { list.chunked(columns) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = top, bottom = LocalBottomInset.current),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        items(rows, key = { key(it.first()) }) { row -> OemGridRow(row, columns, if (wide) 36.dp else 18.dp, cell = cell) }
    }
}

@Composable
private fun CellText(title: String, subtitle: String?, center: Boolean = false) {
    val c = K.colors
    Text(
        title, color = c.text, fontSize = 22.sp, lineHeight = 29.sp, fontWeight = FontWeight.SemiBold,
        maxLines = if (subtitle == null) 2 else 1, minLines = if (subtitle == null && !center) 2 else 1, overflow = TextOverflow.Ellipsis,
        textAlign = if (center) TextAlign.Center else TextAlign.Start,
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
    )
    if (subtitle != null) {
        Text(subtitle, color = c.sub, fontSize = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().padding(top = 2.dp))
    }
}

@Composable
internal fun PlaylistCell(nav: Nav, p: Playlist, width: Dp) {
    Column(Modifier.pressable { nav.open(Route.PlaylistPage(p.id, p.name, p.coverUrl)) }) {
        Artwork(p.coverUrl, width, corner = 22.dp, px = 400)
        CellText(p.name, null)
    }
}

@Composable
internal fun AlbumCell(nav: Nav, a: AlbumInfo, width: Dp, subtitle: String) {
    Column(Modifier.pressable { nav.open(Route.AlbumPage(a.id, a.name, a.picUrl)) }) {
        Artwork(a.picUrl, width, corner = 22.dp, px = 400)
        CellText(a.name, subtitle)
    }
}

@Composable
internal fun ArtistCell(nav: Nav, a: ArtistInfo, width: Dp) {
    Column(Modifier.pressable { nav.open(Route.ArtistPage(a.id, a.name)) }, horizontalAlignment = Alignment.CenterHorizontally) {
        Artwork(a.picUrl, width, corner = width / 2, px = 400)
        CellText(a.name, null, center = true)
    }
}

internal fun dateText(ms: Long): String? = if (ms <= 0) null else SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ms))

// ---------- 收藏 / 关注 ----------

internal class Toggle(val on: Boolean, val flip: () -> Unit)

/**
 * 收藏 / 关注这类开关：点了先变，接口失败再变回去。
 * @param server 服务器说的当前状态（还没拿到是 null）
 * @param invalidate 成功后要作废的页面缓存，下次进去重新拉
 */
@Composable
internal fun rememberToggle(
    key: String,
    server: Boolean?,
    onText: String,
    offText: String,
    invalidate: List<String>,
    action: suspend (Boolean) -> Unit,
): Toggle {
    val scope = rememberCoroutineScope()
    val loggedIn by AccountStore.loggedIn.collectAsState()
    var local by remember(key) { mutableStateOf<Boolean?>(null) }
    val on = local ?: server ?: false
    return Toggle(on) {
        if (!loggedIn) {
            PlayerHub.toast("登录后才能用")
        } else {
            val target = !on
            local = target
            scope.launch {
                runCatching { action(target) }
                    .onSuccess {
                        PlayerHub.toast(if (target) onText else offText)
                        invalidate.forEach { MemoryCache.map.remove(it) }
                    }
                    .onFailure {
                        local = !target
                        PlayerHub.toast(it.message ?: "操作失败，稍后再试")
                    }
            }
        }
    }
}

// ---------- 歌手主页 ----------

@Composable
fun ArtistScreen(nav: Nav, route: Route.ArtistPage) {
    val c = K.colors
    val wide = LocalLandscape.current
    val pad = pagePadding()
    val detail = rememberLoad("artist.${route.id}") { KuGouMusicApi.artistDetail(route.id) }
    val info = (detail.state as? Load.Ok)?.value?.info
    val hot = (detail.state as? Load.Ok)?.value?.hotSongs.orEmpty()
    var tab by remember(route.id) { mutableIntStateOf(0) }
    val playHot = {
        if (hot.isNotEmpty()) {
            PlayerHub.play(hot, source = route.name)
            nav.nowPlayingOpen = true
        }
    }
    val follow = rememberToggle("artist.${route.id}", info?.followed, "已关注", "已取消关注", listOf("artist.${route.id}", "mine.artists")) {
        KuGouMusicApi.followArtist(route.id, it)
    }
    val followButton: @Composable (Modifier) -> Unit = { m ->
        OemButton(
            if (follow.on) "已关注" else "关注", m, icon = if (follow.on) OemIcon.Check else OemIcon.Plus,
            iconTint = if (follow.on) c.green else null, onClick = follow.flip,
        )
    }
    Column(
        Modifier.fillMaxSize().padding(start = pad.start(), end = pad.end(), top = pad.calculateTopPadding()),
        verticalArrangement = Arrangement.spacedBy(if (wide) 18.dp else 14.dp),
    ) {
        // 驾驶员在左：按钮放左边，名字和头像靠右
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (!wide) OemCircleButton(OemIcon.Back, "返回") { nav.back() }
            if (wide) {
                OemButton("播放热门", icon = OemIcon.Play, primary = true, onClick = playHot)
                if (KuGouMusicApi.CAN_FOLLOW_ARTIST) followButton(Modifier)
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    route.name, color = c.text, fontSize = if (wide) 46.sp else 36.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End,
                )
                if (info != null) Text("专辑 ${info.albumSize} · 单曲 ${info.musicSize}", color = c.sub, fontSize = 22.sp, maxLines = 1)
            }
            Artwork(info?.picUrl, if (wide) 132.dp else 96.dp, corner = if (wide) 66.dp else 48.dp, px = 400)
        }
        if (!wide) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                OemButton("播放热门", Modifier.weight(1.4f), icon = OemIcon.Play, primary = true, horizontalPadding = 10.dp, onClick = playHot)
                if (KuGouMusicApi.CAN_FOLLOW_ARTIST) followButton(Modifier.weight(1f))
            }
        }
        OemTabs(if (KuGouMusicApi.HAS_SIMILAR_ARTISTS) listOf("热门歌曲", "全部专辑", "相似歌手") else listOf("热门歌曲", "全部专辑"), tab, Modifier.fillMaxWidth(), gap = if (wide) 52.dp else 30.dp) { tab = it }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                0 -> LoadContent(detail, Modifier.fillMaxSize()) { d ->
                    if (d.hotSongs.isEmpty()) EmptyBox("暂时没有可以播放的歌", Modifier.fillMaxSize()) else SongRows(d.hotSongs, route.name, columns = if (wide) 2 else 1) { it.album.name }
                }
                1 -> {
                    val albums = rememberLoad("artist.albums.${route.id}") { KuGouMusicApi.artistAlbums(route.id) }
                    LoadContent(albums, Modifier.fillMaxSize()) { list ->
                        if (list.isEmpty()) EmptyBox("暂时没有专辑", Modifier.fillMaxSize()) else CoverGrid(list, { it.id }, top = 4.dp) { a, w -> AlbumCell(nav, a, w, dateText(a.publishTime).orEmpty()) }
                    }
                }
                else -> {
                    val similar = rememberLoad("artist.similar.${route.id}") { KuGouMusicApi.similarArtists(route.id) }
                    LoadContent(similar, Modifier.fillMaxSize()) { list ->
                        if (list.isEmpty()) EmptyBox("暂时没有相似歌手", Modifier.fillMaxSize()) else CoverGrid(list, { it.id }, top = 4.dp) { a, w -> ArtistCell(nav, a, w) }
                    }
                }
            }
        }
    }
}

/** 带序号的歌曲列表，宽版可以排两列。点哪首从哪首开始放整张列表。 */
@Composable
private fun SongRows(tracks: List<Track>, source: String, columns: Int, sourceId: Long = 0, header: (LazyListScope.() -> Unit)? = null, trailing: (Track) -> String) {
    val current by PlayerHub.current.collectAsState()
    AccountStore.loggedIn.collectAsState().value // 登录状态变了要重新算能不能播
    // 存下标而不是 withIndex()：IndexedValue 不在桌面保留的类里
    val rows = remember(tracks, columns) { tracks.indices.toList().chunked(columns) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalBottomInset.current)) {
        header?.invoke(this)
        items(rows, key = { it.first() }) { row ->
            OemGridRow(row, columns, 36.dp) { index, _ ->
                val t = tracks[index]
                val reason = AccountStore.unplayableReason(t)
                OemNumberRow(index + 1, t.name, trailing(t), playing = t.id == current?.id, dimmed = reason != null, track = t) {
                    if (reason != null) PlayerHub.toast(reason) else PlayerHub.play(tracks, start = t, source = source, sourceId = sourceId)
                }
            }
        }
    }
}

// ---------- 专辑详情 ----------

@Composable
fun AlbumScreen(nav: Nav, route: Route.AlbumPage) {
    val c = K.colors
    val wide = LocalLandscape.current
    val pad = pagePadding()
    val loader = rememberLoad("album.${route.id}") { KuGouMusicApi.albumDetail(route.id) }
    val detail = (loader.state as? Load.Ok)?.value
    val tracks = detail?.tracks.orEmpty()
    val play = { shuffle: Boolean ->
        if (tracks.isNotEmpty()) {
            PlayerHub.play(tracks, shuffle = shuffle, source = route.name)
            nav.nowPlayingOpen = true
        }
    }
    val loggedIn by AccountStore.loggedIn.collectAsState()
    val subLoad = rememberLoad("album.sub.${route.id}.$loggedIn") { if (loggedIn) KuGouMusicApi.albumSubscribed(route.id) else false }
    val sub = rememberToggle(
        "album.${route.id}", (subLoad.state as? Load.Ok)?.value, "已收藏专辑", "已取消收藏",
        listOf("album.sub.${route.id}.true", "mine.albums"),
    ) { KuGouMusicApi.subscribeAlbum(route.id, it) }
    val meta: @Composable () -> Unit = {
        val info = detail?.info
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (info != null && info.artistName.isNotEmpty()) {
                Text(
                    "${info.artistName} ›", color = c.greenText, fontSize = 23.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                    modifier = Modifier.pressable { if (info.artistId > 0) nav.open(Route.ArtistPage(info.artistId, info.artistName)) }.padding(vertical = 8.dp),
                )
            }
            val rest = listOfNotNull(info?.let { dateText(it.publishTime) }, detail?.let { "${it.tracks.size} 首" }).joinToString(" · ")
            if (rest.isNotEmpty()) Text((if (info?.artistName.isNullOrEmpty()) "" else " · ") + rest, color = c.sub, fontSize = 23.sp, maxLines = 1)
        }
    }
    if (wide) {
        Row(
            Modifier.fillMaxSize().padding(start = pad.start(), end = pad.end(), top = pad.calculateTopPadding() + 8.dp),
            horizontalArrangement = Arrangement.spacedBy(44.dp),
        ) {
            Column(Modifier.width(340.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Artwork(detail?.info?.picUrl ?: route.cover, 340.dp, corner = 30.dp, px = 800)
                OemButton("播放全部", Modifier.fillMaxWidth(), icon = OemIcon.Play, primary = true, height = 80.dp) { play(false) }
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    OemButton("随机", Modifier.weight(1f), icon = OemIcon.Shuffle, horizontalPadding = 10.dp) { play(true) }
                    if (KuGouMusicApi.CAN_SUBSCRIBE_ALBUM) OemButton(
                        if (sub.on) "已收藏" else "收藏", Modifier.weight(1f), icon = if (sub.on) OemIcon.Check else OemIcon.Plus,
                        horizontalPadding = 10.dp, iconTint = if (sub.on) c.green else null, onClick = sub.flip,
                    )
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(route.name, color = c.text, fontSize = 46.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
                    meta()
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    LoadContent(loader, Modifier.fillMaxSize()) { d -> SongRows(d.tracks, route.name, 1) { formatDuration(it.durationMs) } }
                }
            }
        }
    } else {
        Box(Modifier.fillMaxSize().padding(start = pad.start(), end = pad.end(), top = pad.calculateTopPadding())) {
            val head: LazyListScope.() -> Unit = {
                item(key = "head") {
                    Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            OemCircleButton(OemIcon.Back, "返回") { nav.back() }
                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                                Text(route.name, color = c.text, fontSize = 34.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
                                meta()
                            }
                            Artwork(detail?.info?.picUrl ?: route.cover, 132.dp, corner = 22.dp, px = 400)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            OemButton("播放全部", Modifier.weight(1.3f), icon = OemIcon.Play, primary = true, horizontalPadding = 10.dp) { play(false) }
                            OemButton("随机", Modifier.weight(1f), icon = OemIcon.Shuffle, horizontalPadding = 10.dp) { play(true) }
                            if (KuGouMusicApi.CAN_SUBSCRIBE_ALBUM) OemButton(
                                if (sub.on) "已收藏" else "收藏", Modifier.weight(1f), icon = if (sub.on) OemIcon.Check else OemIcon.Plus,
                                horizontalPadding = 10.dp, iconTint = if (sub.on) c.green else null, onClick = sub.flip,
                            )
                        }
                    }
                }
            }
            when (val s = loader.state) {
                is Load.Ok -> SongRows(s.value.tracks, route.name, 1, header = head) { formatDuration(it.durationMs) }
                else -> Column(Modifier.fillMaxSize()) {
                    LazyColumn(content = head)
                    Spacer(Modifier.height(8.dp))
                    LoadContent(loader, Modifier.weight(1f).fillMaxWidth()) { }
                }
            }
        }
    }
}
