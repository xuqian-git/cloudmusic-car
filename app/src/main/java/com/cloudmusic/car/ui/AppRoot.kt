package com.cloudmusic.car.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cloudmusic.car.api.formatDuration
import com.cloudmusic.car.data.AccountStore
import com.cloudmusic.car.player.PlayerHub
import com.cloudmusic.car.ui.components.Artwork
import com.cloudmusic.car.ui.components.pressable
import com.cloudmusic.car.ui.oem.OemCircleButton
import com.cloudmusic.car.ui.oem.OemIcon
import com.cloudmusic.car.ui.oem.OemIconButton
import com.cloudmusic.car.ui.oem.OemIconView
import com.cloudmusic.car.ui.oem.OemPlayButton
import com.cloudmusic.car.ui.oem.OemTabs
import com.cloudmusic.car.ui.screens.CloudScreen
import com.cloudmusic.car.ui.screens.DailyScreen
import com.cloudmusic.car.ui.screens.AlbumScreen
import com.cloudmusic.car.ui.screens.MyPodcastsScreen
import com.cloudmusic.car.ui.screens.PodcastScreen
import com.cloudmusic.car.ui.screens.ArtistScreen
import com.cloudmusic.car.ui.screens.EffectsRoot
import com.cloudmusic.car.ui.screens.HomeRoot
import com.cloudmusic.car.ui.screens.PlayRankingScreen
import com.cloudmusic.car.ui.screens.SubscribedAlbumsScreen
import com.cloudmusic.car.ui.screens.SubscribedArtistsScreen
import com.cloudmusic.car.ui.screens.LikedScreen
import com.cloudmusic.car.ui.screens.LoginScreen
import com.cloudmusic.car.ui.screens.MyPlaylistsScreen
import com.cloudmusic.car.ui.screens.NowPlayingScreen
import com.cloudmusic.car.ui.screens.PlaylistScreen
import com.cloudmusic.car.ui.screens.RecentScreen
import com.cloudmusic.car.ui.screens.SearchScreen
import com.cloudmusic.car.ui.screens.SettingsScreen
import com.cloudmusic.car.ui.screens.ToplistsScreen
import com.cloudmusic.car.ui.theme.K
import com.cloudmusic.car.ui.theme.LocalLandscape
import kotlinx.coroutines.delay

/** 内容区底部要留出的空白（播放条在内容区下方，不再盖在内容上）。 */
val LocalBottomInset = staticCompositionLocalOf { 16.dp }

/** 页面嵌在一级页面的顶部标签页下面：不再画自己的大标题，顶部少留白。 */
val LocalInTabs = staticCompositionLocalOf { false }

@Composable
fun AppRoot(embedded: Boolean = false, guest: Boolean = false, openPlayer: Boolean = false, forceLogin: Boolean = false) {
    val loggedIn by AccountStore.loggedIn.collectAsState()
    val c = K.colors
    val wide = LocalLandscape.current
    val inset = if (embedded) Modifier else Modifier.windowInsetsPadding(WindowInsets.systemBars)
    Box(Modifier.fillMaxSize().background(c.stage)) {
        if (forceLogin || (!loggedIn && !guest)) {
            Box(inset.fillMaxSize().padding(if (wide) 24.dp else 16.dp).clip(RoundedCornerShape(36.dp)).background(c.panel)) { LoginScreen() }
        } else {
            // 有上次听的歌就直接开播放页（歌词）；第一次用还没有歌，停在首页
            val nav = remember { Nav().apply { nowPlayingOpen = openPlayer && PlayerHub.current.value != null } }
            BackHandler(enabled = nav.canGoBack) { nav.back() }
            CompositionLocalProvider(LocalTrackMenu provides { nav.sheetTrack = it }) {
                Box(inset) {
                    if (wide) WideShell(nav) else NarrowShell(nav)
                }
            }
            AnimatedVisibility(
                visible = nav.nowPlayingOpen,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
            ) {
                // 播放页沿用以前的沉浸样式（与 QQ / 酷狗共用），自己处理系统栏留白
                NowPlayingScreen(nav, onClose = { nav.nowPlayingOpen = false })
            }
            AnimatedVisibility(visible = nav.sheetTrack != null, enter = fadeIn(), exit = fadeOut()) {
                // 关的时候面板还要淡出一会儿，留住最后那首歌
                val shown = remember { mutableStateOf(nav.sheetTrack) }
                nav.sheetTrack?.let { shown.value = it }
                shown.value?.let { TrackSheet(nav, it) { nav.sheetTrack = null } }
            }
        }
        StatusHost()
        ToastHost()
    }
}

// ---------- 一级导航 ----------

private class NavItem(val route: Route, val wideLabel: String, val label: String, val icon: OemIcon, val fillWhenSelected: Boolean = false)

private val navItems = listOf(
    NavItem(Route.Home, "推 荐", "推荐", OemIcon.Star, fillWhenSelected = true),
    NavItem(Route.Mine, "我 的", "我的", OemIcon.User, fillWhenSelected = true),
    NavItem(Route.Search, "搜 索", "搜索", OemIcon.Search),
    NavItem(Route.Effects, "音 效", "音效", OemIcon.Equalizer),
    NavItem(Route.Settings, "设 置", "设置", OemIcon.Settings),
)

// ---------- 宽版：悬浮面板，左列分类 ----------

@Composable
private fun WideShell(nav: Nav) {
    val c = K.colors
    Row(Modifier.fillMaxSize().padding(24.dp).clip(RoundedCornerShape(36.dp)).background(c.panel)) {
        Column(
            Modifier.width(250.dp).fillMaxHeight().padding(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.padding(bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                OemCircleButton(OemIcon.Back, "返回", enabled = nav.canGoBack) { nav.back() }
                Text(
                    "网易云音乐", color = c.sub, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )
            }
            navItems.forEach { item ->
                val on = nav.root == item.route
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(84.dp)
                        .background(if (on) c.selected else Color.Transparent, RoundedCornerShape(22.dp))
                        .pressable { nav.select(item.route) }
                        .padding(horizontal = 22.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OemIconView(item.icon, 34.dp, c.text, filled = on && item.fillWhenSelected)
                    Spacer(Modifier.width(18.dp))
                    Text(item.wideLabel, color = c.text, fontSize = 28.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Box(Modifier.weight(1f).fillMaxWidth()) { Content(nav) }
            PlayerBar(nav)
        }
    }
}

// ---------- 窄版（1/3 竖条）：导航在底部 ----------

@Composable
private fun NarrowShell(nav: Nav) {
    val c = K.colors
    Column(Modifier.fillMaxSize().padding(16.dp).clip(RoundedCornerShape(32.dp)).background(c.panel)) {
        Box(Modifier.weight(1f).fillMaxWidth()) { Content(nav) }
        PlayerBar(nav)
        Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            navItems.forEach { item ->
                val on = nav.root == item.route
                Column(
                    Modifier
                        .weight(1f)
                        .height(84.dp)
                        .background(if (on) c.selected else Color.Transparent, RoundedCornerShape(22.dp))
                        .pressable { nav.select(item.route) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    OemIconView(item.icon, 32.dp, c.text, filled = on && item.fillWhenSelected)
                    Spacer(Modifier.height(4.dp))
                    Text(item.label, color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
    }
}

// ---------- 页面切换 ----------

@Composable
private fun Content(nav: Nav) {
    AnimatedContent(
        targetState = nav.current,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "page",
        modifier = Modifier.fillMaxSize(),
    ) { route ->
        when (route) {
            Route.Home -> HomeRoot(nav)
            Route.Mine -> MineRoot(nav)
            Route.Search -> SearchScreen(nav)
            Route.Effects -> EffectsRoot(nav)
            Route.Settings -> SettingsScreen(nav)
            Route.Toplists -> ToplistsScreen(nav)
            Route.Liked -> LikedScreen(nav)
            Route.Recent -> RecentScreen(nav)
            Route.Cloud -> CloudScreen(nav)
            Route.MyPlaylists -> MyPlaylistsScreen(nav)
            Route.Daily -> DailyScreen(nav)
            is Route.PlaylistPage -> PlaylistScreen(nav, route)
            is Route.ArtistPage -> ArtistScreen(nav, route)
            is Route.AlbumPage -> AlbumScreen(nav, route)
            is Route.PodcastPage -> PodcastScreen(nav, route)
        }
    }
}

/** 一级页面的顶部标签页 + 下面嵌的页面。 */
@Composable
fun TabbedRoot(names: List<String>, selected: Int, onSelect: (Int) -> Unit, page: @Composable (Int) -> Unit) {
    val pad = pagePadding()
    Column(Modifier.fillMaxSize()) {
        OemTabs(
            names, selected,
            Modifier.fillMaxWidth().padding(start = pad.calculateStartPadding(), end = pad.calculateEndPadding(), top = pad.calculateTopPadding()),
            gap = if (!LocalLandscape.current) 30.dp else if (names.size > 5) 44.dp else 52.dp,
            onSelect = onSelect,
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            CompositionLocalProvider(LocalInTabs provides true) { page(selected) }
        }
    }
}

private fun PaddingValues.calculateStartPadding() = calculateLeftPadding(androidx.compose.ui.unit.LayoutDirection.Ltr)
private fun PaddingValues.calculateEndPadding() = calculateRightPadding(androidx.compose.ui.unit.LayoutDirection.Ltr)

@Composable
private fun MineRoot(nav: Nav) {
    TabbedRoot(listOf("歌单", "喜欢", "最近播放", "听歌排行", "收藏专辑", "关注歌手", "播客", "云盘"), nav.mineTab, { nav.mineTab = it }) { tab ->
        when (tab) {
            0 -> MyPlaylistsScreen(nav)
            1 -> LikedScreen(nav)
            2 -> RecentScreen(nav)
            3 -> PlayRankingScreen(nav)
            4 -> SubscribedAlbumsScreen(nav)
            5 -> SubscribedArtistsScreen(nav)
            6 -> MyPodcastsScreen(nav)
            else -> CloudScreen(nav)
        }
    }
}

/** 统一的内容区内边距。 */
@Composable
fun pagePadding(): PaddingValues {
    val top = if (LocalInTabs.current) 18.dp else 22.dp
    return if (LocalLandscape.current) {
        PaddingValues(start = 30.dp, end = 40.dp, top = top, bottom = LocalBottomInset.current)
    } else {
        PaddingValues(start = 22.dp, end = 22.dp, top = top, bottom = LocalBottomInset.current)
    }
}

// ---------- 底部播放条 ----------

/**
 * 操作键在左、歌名靠右（驾驶员在左）。进度每秒只读一次播放器：播放条常驻显示，
 * 只给到每秒 1 次，省得一直重画；进度只在绘制阶段读，不触发重组。
 */
@Composable
private fun PlayerBar(nav: Nav) {
    val track by PlayerHub.current.collectAsState()
    val playing by PlayerHub.isPlaying.collectAsState()
    val liked by AccountStore.likedIds.collectAsState()
    val c = K.colors
    val wide = LocalLandscape.current
    val t = track ?: return

    val position = remember { mutableLongStateOf(0L) }
    val duration = remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            position.longValue = PlayerHub.positionMs()
            duration.longValue = PlayerHub.durationMs()
            delay(1000)
        }
    }
    val open = { nav.nowPlayingOpen = true }
    val isLiked = t.id in liked

    if (!wide) {
        Row(
            Modifier
                .padding(start = 22.dp, end = 22.dp, bottom = 12.dp)
                .fillMaxWidth()
                .height(100.dp)
                .background(c.bar, RoundedCornerShape(26.dp))
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OemPlayButton(playing, 72.dp) { PlayerHub.togglePlay() }
            OemIconButton(OemIcon.Next, "下一首", touch = 68.dp) { PlayerHub.next() }
            Column(Modifier.weight(1f).pressable(onClick = open).padding(horizontal = 12.dp), horizontalAlignment = Alignment.End) {
                Text(t.name, color = c.text, fontSize = 25.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(t.artistNames, color = c.sub, fontSize = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Artwork(t.album.picUrl, 68.dp, Modifier.pressable(onClick = open), corner = 14.dp, px = 160)
        }
        return
    }

    Row(
        Modifier
            .padding(start = 14.dp, end = 24.dp, bottom = 22.dp)
            .fillMaxWidth()
            .height(108.dp)
            .background(c.bar, RoundedCornerShape(28.dp))
            .padding(horizontal = 26.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        OemIconButton(OemIcon.Previous, "上一首") { PlayerHub.previous() }
        OemPlayButton(playing, 76.dp) { PlayerHub.togglePlay() }
        OemIconButton(OemIcon.Next, "下一首") { PlayerHub.next() }
        // 播客节目不能红心、不能加歌单
        if (!t.isPodcast) {
            OemIconButton(OemIcon.Heart, if (isLiked) "取消喜欢" else "喜欢", tint = if (isLiked) c.green else c.text, filled = isLiked) {
                AccountStore.toggleLike(t, PlayerHub::toast)
            }
            OemIconButton(OemIcon.More, "更多", tint = c.sub) { nav.sheetTrack = t }
        }
        Column(Modifier.weight(1f).pressable(onClick = open).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                val clock by remember { derivedStateOf { formatDuration(position.longValue) + " / " + formatDuration(duration.longValue) } }
                Text(clock, color = c.sub, fontSize = 20.sp, maxLines = 1)
                Spacer(Modifier.width(16.dp))
                Text(t.artistNames, color = c.sub, fontSize = 21.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(12.dp))
                Text(t.name, color = c.text, fontSize = 26.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            }
            val trackColor = c.track
            val fill = c.green
            Box(
                Modifier.fillMaxWidth().height(6.dp).drawBehind {
                    val r = CornerRadius(size.height / 2)
                    drawRoundRect(trackColor, Offset(0f, 0f), size, r)
                    val d = duration.longValue
                    val f = if (d > 0) (position.longValue.toFloat() / d).coerceIn(0f, 1f) else 0f
                    if (f > 0f) drawRoundRect(fill, Offset(0f, 0f), Size(size.width * f, size.height), r)
                },
            )
        }
        Artwork(t.album.picUrl, 72.dp, Modifier.pressable(onClick = open), corner = 16.dp, px = 160)
    }
}

// ---------- 提示 ----------

@Composable
private fun StatusHost() {
    val status by PlayerHub.status.collectAsState()
    var displayedText by remember { mutableStateOf(status?.text.orEmpty()) }
    LaunchedEffect(status) {
        status?.let { displayedText = it.text }
    }
    Box(Modifier.fillMaxSize().padding(top = 40.dp), contentAlignment = Alignment.TopCenter) {
        AnimatedVisibility(visible = status != null, enter = fadeIn(), exit = fadeOut()) {
            Text(
                displayedText,
                color = Color(0xFFFFC46B),
                fontSize = 26.sp,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color(0xE6202024))
                    .padding(horizontal = 32.dp, vertical = 18.dp),
            )
        }
    }
}

@Composable
private fun ToastHost() {
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        PlayerHub.messages.collect { message = it }
    }
    LaunchedEffect(message) {
        if (message != null) {
            delay(2600)
            message = null
        }
    }
    Box(Modifier.fillMaxSize().padding(top = 112.dp), contentAlignment = Alignment.TopCenter) {
        AnimatedVisibility(visible = message != null, enter = fadeIn(), exit = fadeOut()) {
            Text(
                message.orEmpty(),
                color = Color.White,
                fontSize = 24.sp,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color(0xE6202024))
                    .padding(horizontal = 32.dp, vertical = 18.dp),
            )
        }
    }
}
