package com.cloudmusic.car.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cloudmusic.car.api.NeteaseApi
import com.cloudmusic.car.data.AccountStore
import com.cloudmusic.car.player.PlayerHub
import com.cloudmusic.car.ui.Nav
import com.cloudmusic.car.ui.Route
import com.cloudmusic.car.ui.TabbedRoot
import com.cloudmusic.car.ui.components.Artwork
import com.cloudmusic.car.ui.components.LoadContent
import com.cloudmusic.car.ui.components.pressable
import com.cloudmusic.car.ui.components.rememberLoad
import com.cloudmusic.car.ui.oem.OemGridRow
import com.cloudmusic.car.ui.oem.OemIcon
import com.cloudmusic.car.ui.oem.OemIconView
import com.cloudmusic.car.ui.oem.OemLabel
import com.cloudmusic.car.ui.oem.OemTrackRow
import com.cloudmusic.car.ui.pagePadding
import com.cloudmusic.car.ui.theme.K
import com.cloudmusic.car.ui.theme.LocalLandscape
import java.util.Calendar

/** 一级页面「推荐」：顶部标签页，下面是各个发现页。 */
@Composable
fun HomeRoot(nav: Nav) {
    val wide = LocalLandscape.current
    TabbedRoot(listOf("为你推荐", "歌单广场", if (wide) "新碟上架" else "新碟", "排行榜", "歌手榜", "播客"), nav.homeTab, { nav.homeTab = it }) { tab ->
        when (tab) {
            0 -> ForYou(nav)
            1 -> PlazaScreen(nav)
            2 -> NewAlbumsScreen(nav)
            3 -> ToplistsScreen(nav)
            4 -> TopArtistsScreen(nav)
            else -> PodcastsScreen(nav)
        }
    }
}

@Composable
private fun ForYou(nav: Nav) {
    val wide = LocalLandscape.current
    val recommend = rememberLoad("home.recommend") {
        runCatching { NeteaseApi.recommendResource() }.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: NeteaseApi.personalizedPlaylists()
    }
    val newSongs = rememberLoad("home.newsongs") { NeteaseApi.personalizedNewSongs(if (wide) 8 else 5) }
    val today = Calendar.getInstance().let { "${it.get(Calendar.MONTH) + 1} 月 ${it.get(Calendar.DAY_OF_MONTH)} 日" }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(pagePadding()),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            OemLabel("今天听什么")
            val picks: List<@Composable (Modifier) -> Unit> = listOf(
                { m -> PickButton(m, OemIcon.Calendar, "每日推荐", today) { nav.open(Route.Daily) } },
                { m ->
                    PickButton(m, OemIcon.Radio, "私人漫游", "一直放你可能喜欢的") {
                        PlayerHub.startFm()
                        nav.nowPlayingOpen = true
                    }
                },
                { m ->
                    PickButton(m, OemIcon.Heart, "心动模式", "从红心歌曲延伸") {
                        PlayerHub.startHeartbeat()
                        nav.nowPlayingOpen = true
                    }
                },
            )
            if (wide) {
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) { picks.forEach { it(Modifier.weight(1f)) } }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { picks.forEach { it(Modifier.fillMaxWidth()) } }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            OemLabel("推荐歌单")
            LoadContent(recommend, Modifier.height(240.dp)) { list ->
                val columns = if (wide) 6 else 3
                Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    // 首页只放一小块，要看更多去歌单广场
                    list.take(6).chunked(columns).forEach { row ->
                        OemGridRow(row, columns, if (wide) 36.dp else 18.dp) { p, w ->
                            Column(Modifier.pressable { nav.open(Route.PlaylistPage(p.id, p.name, p.coverUrl)) }) {
                                Artwork(p.coverUrl, w, corner = 22.dp, px = 400)
                                Text(
                                    p.name, color = K.colors.text, fontSize = 22.sp, lineHeight = 29.sp, fontWeight = FontWeight.SemiBold,
                                    maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OemLabel("推荐新歌")
            LoadContent(newSongs, Modifier.height(160.dp)) { songs ->
                val columns = if (wide) 2 else 1
                Column {
                    songs.chunked(columns).forEach { row ->
                        OemGridRow(row, columns, 36.dp) { t, _ ->
                            OemTrackRow(t, dimmed = AccountStore.unplayableReason(t) != null) {
                                PlayerHub.play(songs, start = t, source = "推荐新歌")
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 浅灰蓝大按钮：线条图标 + 粗字，右下角小三角表示点了会进下一级。窄版是一整行。 */
@Composable
private fun PickButton(modifier: Modifier, icon: OemIcon, title: String, subtitle: String, onClick: () -> Unit) {
    val c = K.colors
    val wide = LocalLandscape.current
    Box(modifier.height(if (wide) 136.dp else 96.dp).background(c.button, RoundedCornerShape(26.dp)).pressable(onClick = onClick)) {
        Row(Modifier.fillMaxSize().padding(horizontal = if (wide) 28.dp else 24.dp), verticalAlignment = Alignment.CenterVertically) {
            OemIconView(icon, if (wide) 52.dp else 40.dp, c.text, stroke = 1.6f)
            Spacer(Modifier.width(if (wide) 22.dp else 18.dp))
            if (wide) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(title, color = c.text, fontSize = 30.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text(subtitle, color = c.sub, fontSize = 21.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            } else {
                Text(title, color = c.text, fontSize = 28.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(subtitle, color = c.sub, fontSize = 21.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f).padding(start = 12.dp))
            }
        }
        OemIconView(OemIcon.Corner, 16.dp, c.faint, Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 12.dp))
    }
}
