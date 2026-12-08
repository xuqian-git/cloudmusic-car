package com.kugoumusic.car.ui.screens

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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kugoumusic.car.api.KuGouMusicApi
import com.kugoumusic.car.data.AccountStore
import com.kugoumusic.car.player.PlayerHub
import com.kugoumusic.car.ui.LocalBottomInset
import com.kugoumusic.car.ui.Nav
import com.kugoumusic.car.ui.components.AccountLoadingContent
import com.kugoumusic.car.ui.components.Artwork
import com.kugoumusic.car.ui.components.EmptyBox
import com.kugoumusic.car.ui.components.Load
import com.kugoumusic.car.ui.components.LoadContent
import com.kugoumusic.car.ui.components.pressable
import com.kugoumusic.car.ui.components.rememberLoad
import com.kugoumusic.car.ui.oem.OemButton
import com.kugoumusic.car.ui.oem.OemIcon
import com.kugoumusic.car.ui.oem.OemIconView
import com.kugoumusic.car.ui.oem.OemMoreButton
import com.kugoumusic.car.ui.oem.OemSegmented
import com.kugoumusic.car.ui.pagePadding
import com.kugoumusic.car.ui.theme.K
import com.kugoumusic.car.ui.theme.LocalLandscape

// 「我的」里新加的三个标签页：听歌排行 / 收藏专辑 / 关注歌手

/** 听歌排行：本周 / 所有时间，按次数排；每行一条次数条，一眼看出差多少。 */
@Composable
fun PlayRankingScreen(nav: Nav) {
    val c = K.colors
    val wide = LocalLandscape.current
    val pad = pagePadding()
    val profile by AccountStore.profile.collectAsState()
    val uid = profile?.userId
    if (uid == null) {
        AccountLoadingContent()
        return
    }
    var range by remember { mutableIntStateOf(0) }
    val week = range == 0
    val loader = rememberLoad("ranking.$uid.$week") { KuGouMusicApi.playRanking(uid, week) }
    val records = (loader.state as? Load.Ok)?.value.orEmpty()
    val current by PlayerHub.current.collectAsState()
    Column(
        Modifier.fillMaxSize().padding(start = pad.start(), end = pad.end(), top = pad.calculateTopPadding()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            OemButton("播放全部", icon = OemIcon.Play, primary = true, height = 68.dp, horizontalPadding = if (wide) 30.dp else 20.dp) {
                if (records.isNotEmpty()) {
                    PlayerHub.play(records.map { it.track }, source = "听歌排行")
                    nav.nowPlayingOpen = true
                }
            }
            OemSegmented(listOf("本周", "所有时间"), range, if (wide) Modifier.width(360.dp) else Modifier.weight(1f)) { range = it }
            if (wide) {
                Text(
                    if (records.isEmpty()) "" else "${if (week) "本周" else "一共"}听了 ${records.size} 首",
                    color = c.sub, fontSize = 22.sp, maxLines = 1, textAlign = TextAlign.End, modifier = Modifier.weight(1f),
                )
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LoadContent(loader, Modifier.fillMaxSize()) { list ->
                if (list.isEmpty()) {
                    EmptyBox(if (week) "这周还没有听歌记录" else "还没有听歌记录", Modifier.fillMaxSize())
                } else {
                    val max = remember(list) { list.maxOf { it.playCount }.coerceAtLeast(1) }
                    val tracks = remember(list) { list.map { it.track } }
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalBottomInset.current)) {
                        itemsIndexed(list, key = { _, r -> r.track.id }) { i, r ->
                            val t = r.track
                            val playing = t.id == current?.id
                            Column(Modifier.fillMaxWidth().pressable { PlayerHub.play(tracks, start = t, source = "听歌排行") }) {
                                Row(Modifier.fillMaxWidth().height(76.dp), verticalAlignment = Alignment.CenterVertically) {
                                    OemMoreButton(t)
                                    Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) {
                                        if (playing) {
                                            OemIconView(OemIcon.Equalizer, 28.dp, c.green, stroke = 2.2f)
                                        } else {
                                            Text("${i + 1}", color = if (i < 3) c.greenText else c.faint, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    Spacer(Modifier.width(14.dp))
                                    Artwork(t.album.picUrl, 52.dp, corner = 12.dp, px = 160)
                                    Spacer(Modifier.width(18.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            t.name, color = if (playing) c.greenText else c.text, fontSize = 25.sp, fontWeight = FontWeight.SemiBold,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(t.artistNames, color = c.sub, fontSize = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (wide) {
                                        Spacer(Modifier.width(18.dp))
                                        Box(Modifier.width(160.dp).height(8.dp).background(c.track, CircleShape)) {
                                            Box(Modifier.fillMaxHeight().fillMaxWidth(r.playCount.toFloat() / max).background(c.green, CircleShape))
                                        }
                                    }
                                    Text(
                                        "${r.playCount} 次", color = c.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                                        textAlign = TextAlign.End, modifier = Modifier.width(96.dp),
                                    )
                                }
                                Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SubscribedAlbumsScreen(nav: Nav) {
    val pad = pagePadding()
    val loader = rememberLoad("mine.albums") { KuGouMusicApi.subscribedAlbums() }
    Box(Modifier.fillMaxSize().padding(start = pad.start(), end = pad.end())) {
        LoadContent(loader, Modifier.fillMaxSize()) { list ->
            if (list.isEmpty()) {
                EmptyBox("还没有收藏专辑", Modifier.fillMaxSize())
            } else {
                CoverGrid(list, { it.id }, top = pad.calculateTopPadding()) { a, w -> AlbumCell(nav, a, w, a.artistName) }
            }
        }
    }
}

@Composable
fun SubscribedArtistsScreen(nav: Nav) {
    val pad = pagePadding()
    val loader = rememberLoad("mine.artists") { KuGouMusicApi.subscribedArtists() }
    Box(Modifier.fillMaxSize().padding(start = pad.start(), end = pad.end())) {
        LoadContent(loader, Modifier.fillMaxSize()) { list ->
            if (list.isEmpty()) {
                EmptyBox("还没有关注歌手", Modifier.fillMaxSize())
            } else {
                CoverGrid(list, { it.id }, top = pad.calculateTopPadding()) { a, w -> ArtistCell(nav, a, w) }
            }
        }
    }
}
