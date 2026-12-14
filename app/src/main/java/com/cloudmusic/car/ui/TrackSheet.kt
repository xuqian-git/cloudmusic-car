package com.cloudmusic.car.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cloudmusic.car.api.NeteaseApi
import com.cloudmusic.car.api.Playlist
import com.cloudmusic.car.api.Track
import com.cloudmusic.car.data.AccountStore
import com.cloudmusic.car.player.PlayerHub
import com.cloudmusic.car.ui.components.Artwork
import com.cloudmusic.car.ui.components.MemoryCache
import com.cloudmusic.car.ui.components.pressable
import com.cloudmusic.car.ui.oem.OemButton
import com.cloudmusic.car.ui.oem.OemCircleButton
import com.cloudmusic.car.ui.oem.OemIcon
import com.cloudmusic.car.ui.oem.OemIconView
import com.cloudmusic.car.ui.theme.K
import com.cloudmusic.car.ui.theme.LocalLandscape
import kotlinx.coroutines.launch

/** 歌曲行上的「⋯」：打开这首歌的操作面板。 */
val LocalTrackMenu = staticCompositionLocalOf<(Track) -> Unit> { {} }

/**
 * 一首歌的操作面板：喜欢、加到歌单、去歌手、去专辑。
 * 关闭键在左（驾驶员在左），歌名靠右。
 */
@Composable
fun TrackSheet(nav: Nav, track: Track, onClose: () -> Unit) {
    val c = K.colors
    val wide = LocalLandscape.current
    val scope = rememberCoroutineScope()
    val liked by AccountStore.likedIds.collectAsState()
    val loggedIn by AccountStore.loggedIn.collectAsState()
    val profile by AccountStore.profile.collectAsState()
    val playlists by AccountStore.playlists.collectAsState()
    // 0 = 四个操作，1 = 选歌单，2 = 选歌手（合唱时）
    // 从播放页的「加歌单」「歌手」直接进来时停在对应那页，返回就是关掉
    val startPage = remember(track.id) { nav.sheetStartPage.also { nav.sheetStartPage = 0 } }
    var page by remember(track.id) { mutableIntStateOf(startPage) }
    BackHandler { if (page != startPage) page = 0 else onClose() }

    val artists = remember(track) { track.artists.filter { it.id > 0 } }
    val mine = remember(playlists, profile) { playlists.filter { it.creatorId == profile?.userId && !it.isLikedSongs } }
    val isLiked = track.id in liked
    val needLogin = { PlayerHub.toast("登录后才能用") }
    val go = { route: Route ->
        onClose()
        nav.nowPlayingOpen = false
        nav.open(route)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.5f))
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClose),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .padding(if (wide) 24.dp else 16.dp)
                .width(if (wide) 900.dp else 588.dp)
                .clip(RoundedCornerShape(32.dp))
                .background(c.panel)
                .clickable(remember { MutableInteractionSource() }, indication = null) {}
                .padding(if (wide) 30.dp else 22.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                if (page == startPage) {
                    OemCircleButton(OemIcon.Close, "关闭", onClick = onClose)
                } else {
                    OemCircleButton(OemIcon.Back, "返回") { page = 0 }
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                    Text(
                        when (page) {
                            1 -> "加到哪个歌单"
                            2 -> "去哪位歌手的主页"
                            else -> track.name
                        },
                        color = c.text, fontSize = 30.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End,
                    )
                    Text(
                        if (page == 0) track.artistNames else track.name,
                        color = c.sub, fontSize = 22.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End,
                    )
                }
                Artwork(track.album.picUrl, 84.dp, corner = 18.dp, px = 200)
            }
            when (page) {
                0 -> {
                    val like: @Composable (Modifier) -> Unit = { m ->
                        OemButton(
                            if (isLiked) "已喜欢" else "喜欢", m, icon = OemIcon.Heart, height = 88.dp, horizontalPadding = 10.dp,
                            iconTint = if (isLiked) c.green else null, iconFilled = isLiked,
                        ) { if (loggedIn) AccountStore.toggleLike(track, PlayerHub::toast) else needLogin() }
                    }
                    val add: @Composable (Modifier) -> Unit = { m ->
                        OemButton("加到歌单", m, icon = OemIcon.AddToList, height = 88.dp, horizontalPadding = 10.dp) {
                            when {
                                !loggedIn -> needLogin()
                                mine.isEmpty() -> PlayerHub.toast("还没有自己建的歌单，先在手机上建一个")
                                else -> page = 1
                            }
                        }
                    }
                    val artist: @Composable (Modifier) -> Unit = { m ->
                        OemButton("歌手", m, icon = OemIcon.User, height = 88.dp, horizontalPadding = 10.dp) {
                            when (artists.size) {
                                0 -> PlayerHub.toast("这首歌没有歌手主页")
                                1 -> go(Route.ArtistPage(artists[0].id, artists[0].name))
                                else -> page = 2
                            }
                        }
                    }
                    val album: @Composable (Modifier) -> Unit = { m ->
                        OemButton("专辑", m, icon = OemIcon.Disc, height = 88.dp, horizontalPadding = 10.dp) {
                            if (track.album.id > 0) go(Route.AlbumPage(track.album.id, track.album.name, track.album.picUrl))
                            else PlayerHub.toast("这首歌没有专辑页")
                        }
                    }
                    if (wide) {
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            like(Modifier.weight(1f)); add(Modifier.weight(1f)); artist(Modifier.weight(1f)); album(Modifier.weight(1f))
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { like(Modifier.weight(1f)); add(Modifier.weight(1f)) }
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { artist(Modifier.weight(1f)); album(Modifier.weight(1f)) }
                    }
                }
                1 -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
                    items(mine, key = { it.id }) { p ->
                        PickRow(p.name, "${p.trackCount} 首", p.coverUrl) {
                            onClose()
                            scope.launch { addTo(p, track) }
                        }
                    }
                }
                else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
                    items(artists, key = { it.id }) { a ->
                        PickRow(a.name, null, null) { go(Route.ArtistPage(a.id, a.name)) }
                    }
                }
            }
        }
    }
}

private suspend fun addTo(playlist: Playlist, track: Track) {
    runCatching { NeteaseApi.addToPlaylist(playlist.id, track.id) }
        .onSuccess { added ->
            PlayerHub.toast(if (added) "已加到「${playlist.name}」" else "「${playlist.name}」里已经有这首了")
            if (added) {
                MemoryCache.map.remove("playlist.${playlist.id}")
                AccountStore.requestRefresh()
            }
        }
        .onFailure { PlayerHub.toast(it.message ?: "没加上，稍后再试") }
}

@Composable
private fun PickRow(title: String, sub: String?, cover: String?, onClick: () -> Unit) {
    val c = K.colors
    Column(Modifier.fillMaxWidth().pressable(onClick = onClick)) {
        Row(Modifier.fillMaxWidth().height(88.dp), verticalAlignment = Alignment.CenterVertically) {
            OemIconView(OemIcon.Chevron, 26.dp, c.faint, stroke = 2.2f)
            Spacer(Modifier.width(14.dp))
            if (sub != null) Text(sub, color = c.sub, fontSize = 21.sp, maxLines = 1)
            Text(
                title, color = c.text, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End, modifier = Modifier.weight(1f).padding(horizontal = 18.dp),
            )
            if (cover != null) Artwork(cover, 60.dp, corner = 14.dp, px = 160)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
    }
}

/** 播放页封面下面那排按钮（加歌单 / 歌手 / 专辑）：规则和操作面板里的同名按钮一样。 */
fun playerActions(nav: Nav) = com.paopao.music.nowplaying.NowPlayingActions(
    addToPlaylist = { id ->
        playerTrack(id)?.let { track ->
            val profile = AccountStore.profile.value
            val mine = AccountStore.playlists.value.filter { it.creatorId == profile?.userId && !it.isLikedSongs }
            when {
                !AccountStore.loggedIn.value -> PlayerHub.toast("登录后才能用")
                mine.isEmpty() -> PlayerHub.toast("还没有自己建的歌单，先在手机上建一个")
                else -> {
                    nav.sheetStartPage = 1
                    nav.sheetTrack = track
                }
            }
        }
    },
    openArtist = { id ->
        playerTrack(id)?.let { track ->
            val artists = track.artists.filter { it.id > 0 }
            when (artists.size) {
                0 -> PlayerHub.toast("这首歌没有歌手主页")
                1 -> {
                    nav.nowPlayingOpen = false
                    nav.open(Route.ArtistPage(artists[0].id, artists[0].name))
                }
                else -> {
                    nav.sheetStartPage = 2
                    nav.sheetTrack = track
                }
            }
        }
    },
    openAlbum = { id ->
        playerTrack(id)?.let { track ->
            if (track.album.id > 0) {
                nav.nowPlayingOpen = false
                nav.open(Route.AlbumPage(track.album.id, track.album.name, track.album.picUrl))
            } else {
                PlayerHub.toast("这首歌没有专辑页")
            }
        }
    },
    openPodcast = { id ->
        playerTrack(id)?.program?.takeIf { it.radioId > 0 }?.let { p ->
            nav.nowPlayingOpen = false
            nav.open(Route.PodcastPage(p.radioId, p.radioName, null))
        }
    },
)

private fun playerTrack(id: Long): Track? = PlayerHub.current.value?.takeIf { it.id == id }
