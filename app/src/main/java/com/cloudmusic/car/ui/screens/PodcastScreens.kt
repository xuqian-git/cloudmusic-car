package com.cloudmusic.car.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cloudmusic.car.api.NeteaseApi
import com.cloudmusic.car.api.PodcastRadio
import com.cloudmusic.car.api.Track
import com.cloudmusic.car.api.formatCount
import com.cloudmusic.car.api.formatDuration
import com.cloudmusic.car.data.AccountStore
import com.cloudmusic.car.player.PlayerHub
import com.cloudmusic.car.player.PodcastProgress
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
import com.cloudmusic.car.ui.oem.OemCircleButton
import com.cloudmusic.car.ui.oem.OemGridRow
import com.cloudmusic.car.ui.oem.OemIcon
import com.cloudmusic.car.ui.oem.OemIconView
import com.cloudmusic.car.ui.oem.OemLabel
import com.cloudmusic.car.ui.pagePadding
import com.cloudmusic.car.ui.theme.K
import com.cloudmusic.car.ui.theme.LocalLandscape
import kotlinx.coroutines.launch

// ---------- 「推荐」里的「播客」标签：精选 + 热门 ----------

private const val HOT_PAGE = 30

@Composable
fun PodcastsScreen(nav: Nav) {
    val wide = LocalLandscape.current
    val pad = pagePadding()
    val columns = if (wide) 6 else 3
    val gap = if (wide) 36.dp else 18.dp
    val picks = rememberLoad("podcast.recommend") { NeteaseApi.recommendedRadios() }
    val first = rememberLoad("podcast.hot") { NeteaseApi.hotRadios(HOT_PAGE, 0) }
    // 热门往下翻：第一页走缓存，后面几页留在本页
    var more by remember { mutableStateOf(emptyList<PodcastRadio>()) }
    var hasMore by remember { mutableStateOf(true) }
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val firstPage = (first.state as? Load.Ok)?.value
    val hot = remember(firstPage, more) { (firstPage?.items.orEmpty() + more).distinctBy { it.id } }
    val canMore = firstPage?.hasMore == true && hasMore
    fun loadMore() {
        if (loading || !canMore) return
        loading = true
        scope.launch {
            runCatching { NeteaseApi.hotRadios(HOT_PAGE, (firstPage?.items?.size ?: 0) + more.size) }
                .onSuccess {
                    // 热门接口 hasMore 永远是 true，翻到八十来个以后只回重复的：一页没有新的就算到底
                    val known = hot.mapTo(HashSet()) { r -> r.id }
                    val fresh = it.items.filter { r -> r.id !in known }
                    more = more + it.items
                    hasMore = it.hasMore && fresh.isNotEmpty()
                }
                .onFailure { PlayerHub.toast("加载失败，稍后再试") }
            loading = false
        }
    }
    val state = rememberLazyListState()
    val nearEnd by remember { derivedStateOf { state.layoutInfo.visibleItemsInfo.lastOrNull()?.key == "hot.end" } }
    LaunchedEffect(nearEnd, canMore, hot.size) { if (nearEnd) loadMore() }

    Box(Modifier.fillMaxSize().padding(start = pad.start(), end = pad.end())) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = state,
            contentPadding = PaddingValues(top = pad.calculateTopPadding(), bottom = LocalBottomInset.current),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            item(key = "picks.label") { OemLabel("精选播客") }
            when (val s = picks.state) {
                is Load.Ok -> items(s.value.chunked(columns), key = { "pick." + it.first().id }) { row ->
                    OemGridRow(row, columns, gap) { r, w -> PodcastCell(nav, r, w) }
                }
                else -> item(key = "picks.load") { LoadContent(picks, Modifier.fillMaxWidth().height(200.dp)) {} }
            }
            item(key = "hot.label") { OemLabel("热门播客") }
            when (first.state) {
                is Load.Ok -> {
                    items(hot.chunked(columns), key = { "hot." + it.first().id }) { row ->
                        OemGridRow(row, columns, gap) { r, w -> PodcastCell(nav, r, w) }
                    }
                    item(key = "hot.end") {
                        Box(Modifier.fillMaxWidth().height(60.dp), contentAlignment = Alignment.Center) {
                            Text(
                                when {
                                    loading -> "正在加载…"
                                    canMore -> "上滑加载更多"
                                    else -> "没有更多了"
                                },
                                color = K.colors.faint, fontSize = 20.sp,
                            )
                        }
                    }
                }
                else -> item(key = "hot.load") { LoadContent(first, Modifier.fillMaxWidth().height(200.dp)) {} }
            }
        }
    }
}

// ---------- 「我的」里的「播客」标签：订阅的播客 ----------

@Composable
fun MyPodcastsScreen(nav: Nav) {
    val pad = pagePadding()
    val loggedIn by AccountStore.loggedIn.collectAsState()
    if (!loggedIn) {
        EmptyBox("登录后能看到订阅的播客", Modifier.fillMaxSize())
        return
    }
    val loader = rememberLoad("mine.podcasts") { NeteaseApi.subscribedRadios() }
    Box(Modifier.fillMaxSize().padding(start = pad.start(), end = pad.end())) {
        LoadContent(loader, Modifier.fillMaxSize()) { list ->
            if (list.isEmpty()) {
                EmptyBox("还没有订阅播客，去「推荐 › 播客」看看", Modifier.fillMaxSize())
            } else {
                CoverGrid(list, { it.id }, top = pad.calculateTopPadding()) { r, w -> PodcastCell(nav, r, w) }
            }
        }
    }
}

@Composable
internal fun PodcastCell(nav: Nav, r: PodcastRadio, width: Dp) {
    val c = K.colors
    Column(Modifier.pressable { nav.open(Route.PodcastPage(r.id, r.name, r.picUrl)) }) {
        Artwork(r.picUrl, width, corner = 22.dp, px = 400)
        Text(
            r.name, color = c.text, fontSize = 22.sp, lineHeight = 29.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
        )
        Text(
            r.djName.ifEmpty { r.category }, color = c.sub, fontSize = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        )
    }
}

// ---------- 播客详情 ----------

private const val PROGRAM_PAGE = 50

/** 节目列表：换排序就从头拉。 */
private class EpisodeList {
    var items by mutableStateOf(emptyList<Track>())
    var total by mutableStateOf<Int?>(null)
    var hasMore by mutableStateOf(true)
    var loading by mutableStateOf(false)
    var failed by mutableStateOf(false)
}

@Composable
fun PodcastScreen(nav: Nav, route: Route.PodcastPage) {
    val c = K.colors
    val wide = LocalLandscape.current
    val pad = pagePadding()
    val loggedIn by AccountStore.loggedIn.collectAsState()
    // 详情里的「订阅了没有」要带登录态，登录状态变了重新问
    val detail = rememberLoad("podcast.${route.id}.$loggedIn") { NeteaseApi.radioDetail(route.id) }
    val radio = (detail.state as? Load.Ok)?.value
    var ascending by remember(route.id) { mutableStateOf(false) }
    val episodes = remember(route.id, ascending) { EpisodeList() }
    val scope = rememberCoroutineScope()
    fun loadMore() {
        if (episodes.loading || !episodes.hasMore) return
        episodes.loading = true
        episodes.failed = false
        scope.launch {
            runCatching { NeteaseApi.radioPrograms(radio, route.id, ascending, PROGRAM_PAGE, episodes.items.size) }
                .onSuccess {
                    val known = episodes.items.mapTo(HashSet()) { t -> t.id }
                    episodes.hasMore = it.hasMore && it.items.any { t -> t.id !in known }
                    episodes.items = (episodes.items + it.items).distinctBy { t -> t.id }
                    episodes.total = it.total ?: episodes.total
                }
                .onFailure { episodes.failed = true }
            episodes.loading = false
        }
    }
    LaunchedEffect(episodes) { loadMore() }

    val name = radio?.name ?: route.name
    val cover = radio?.picUrl ?: route.cover
    val source = "播客：$name"
    val playAll = {
        val list = episodes.items
        if (list.isNotEmpty()) {
            PlayerHub.play(list, source = source)
            nav.nowPlayingOpen = true
        }
    }
    val sub = rememberToggle(
        "podcast.${route.id}", radio?.subscribed, "已订阅", "已取消订阅",
        listOf("podcast.${route.id}.true", "mine.podcasts"),
    ) { NeteaseApi.subscribeRadio(route.id, it) }
    val subButton: @Composable (Modifier) -> Unit = { m ->
        OemButton(
            if (sub.on) "已订阅" else "订阅", m, icon = if (sub.on) OemIcon.Check else OemIcon.Plus,
            horizontalPadding = 10.dp, iconTint = if (sub.on) c.green else null, onClick = sub.flip,
        )
    }
    val sortButton: @Composable (Modifier) -> Unit = { m ->
        OemButton(if (ascending) "最早在前" else "最新在前", m, icon = OemIcon.Sort, horizontalPadding = 10.dp) { ascending = !ascending }
    }
    val meta = listOfNotNull(
        radio?.djName?.takeIf { it.isNotEmpty() },
        radio?.category?.takeIf { it.isNotEmpty() },
        (episodes.total ?: radio?.programCount)?.takeIf { it > 0 }?.let { "$it 期" },
        radio?.subCount?.takeIf { it > 0 }?.let { "${formatCount(it)} 人订阅" },
    ).joinToString(" · ")
    val about: @Composable (Int) -> Unit = { lines ->
        var open by remember(route.id) { mutableStateOf(false) }
        val desc = radio?.desc
        if (!desc.isNullOrBlank()) {
            Text(
                desc.trim(), color = c.sub, fontSize = 21.sp, lineHeight = 30.sp,
                maxLines = if (open) Int.MAX_VALUE else lines, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().pressable { open = !open }.padding(vertical = 4.dp),
            )
        }
    }

    if (wide) {
        Row(
            Modifier.fillMaxSize().padding(start = pad.start(), end = pad.end(), top = pad.calculateTopPadding() + 8.dp),
            horizontalArrangement = Arrangement.spacedBy(44.dp),
        ) {
            Column(Modifier.width(340.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Artwork(cover, 340.dp, corner = 30.dp, px = 800)
                OemButton("全部播放", Modifier.fillMaxWidth(), icon = OemIcon.Play, primary = true, height = 80.dp, onClick = playAll)
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    subButton(Modifier.weight(1f))
                    sortButton(Modifier.weight(1f))
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(name, color = c.text, fontSize = 46.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
                    if (meta.isNotEmpty()) Text(meta, color = c.sub, fontSize = 23.sp, maxLines = 1)
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    Episodes(episodes, source, ::loadMore, header = { item(key = "about") { about(2) } })
                }
            }
        }
    } else {
        Box(Modifier.fillMaxSize().padding(start = pad.start(), end = pad.end(), top = pad.calculateTopPadding())) {
            Episodes(episodes, source, ::loadMore, header = {
                item(key = "head") {
                    Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            OemCircleButton(OemIcon.Back, "返回") { nav.back() }
                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                                Text(name, color = c.text, fontSize = 34.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
                                if (meta.isNotEmpty()) Text(meta, color = c.sub, fontSize = 21.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Artwork(cover, 132.dp, corner = 22.dp, px = 400)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            OemButton("全部播放", Modifier.weight(1.3f), icon = OemIcon.Play, primary = true, horizontalPadding = 10.dp, onClick = playAll)
                            subButton(Modifier.weight(1f))
                        }
                        sortButton(Modifier.fillMaxWidth())
                        about(3)
                    }
                }
            })
        }
    }
}

@Composable
private fun Episodes(list: EpisodeList, source: String, loadMore: () -> Unit, header: LazyListScope.() -> Unit) {
    val c = K.colors
    val current by PlayerHub.current.collectAsState()
    PodcastProgress.version.collectAsState().value // 听到哪变了要重画
    val state = rememberLazyListState()
    val atEnd by remember { derivedStateOf { state.layoutInfo.visibleItemsInfo.lastOrNull()?.key == "end" } }
    LaunchedEffect(atEnd, list.hasMore, list.loading, list.items.size) { if (atEnd && !list.failed) loadMore() }
    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = LocalBottomInset.current)) {
        header()
        items(list.items, key = { it.id }) { t ->
            EpisodeRow(t, playing = t.id == current?.id) {
                val reason = AccountStore.unplayableReason(t)
                if (reason != null) PlayerHub.toast(reason) else PlayerHub.play(list.items, start = t, source = source)
            }
        }
        item(key = "end") {
            Box(Modifier.fillMaxWidth().height(80.dp).pressable(enabled = list.failed) { loadMore() }, contentAlignment = Alignment.Center) {
                Text(
                    when {
                        list.loading -> "正在加载…"
                        list.failed -> "加载失败，点这里重试"
                        list.items.isEmpty() -> "这个播客还没有节目"
                        list.hasMore -> "上滑加载更多"
                        else -> "没有更多了"
                    },
                    color = if (list.failed) c.greenText else c.faint, fontSize = 21.sp,
                )
            }
        }
    }
}

/** 一期节目：标题一行，下面是日期、时长和听到哪。驾驶员在左：播放状态放最左。 */
@Composable
private fun EpisodeRow(t: Track, playing: Boolean, onClick: () -> Unit) {
    val c = K.colors
    val p = t.program
    val paid = p?.paid == true
    val saved = PodcastProgress.get(t.id)
    val progress = when {
        saved == PodcastProgress.DONE -> "已听完"
        saved != null && saved > 0 -> "听到 ${formatDuration(saved)}"
        else -> null
    }
    Column(Modifier.fillMaxWidth().pressable(onClick = onClick)) {
        Row(Modifier.fillMaxWidth().height(96.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(64.dp), contentAlignment = Alignment.Center) {
                if (playing) {
                    OemIconView(OemIcon.Equalizer, 28.dp, c.green, stroke = 2.2f)
                } else {
                    OemIconView(OemIcon.Play, 26.dp, if (paid || saved == PodcastProgress.DONE) c.faint else c.sub, stroke = 2.2f)
                }
            }
            Column(Modifier.weight(1f).padding(start = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    t.name,
                    color = when {
                        playing -> c.greenText
                        paid || saved == PodcastProgress.DONE -> c.faint
                        else -> c.text
                    },
                    fontSize = 24.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val info = listOfNotNull(p?.createTime?.let(::dateText), formatDuration(t.durationMs), "付费".takeIf { paid }).joinToString(" · ")
                    Text(info, color = c.sub, fontSize = 20.sp, maxLines = 1)
                    if (progress != null) {
                        Spacer(Modifier.width(16.dp))
                        Text(
                            progress, color = if (saved == PodcastProgress.DONE) c.faint else c.greenText,
                            fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                        )
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Artwork(t.album.picUrl, 64.dp, corner = 14.dp, px = 160)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
    }
}
