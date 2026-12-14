package com.cloudmusic.car.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

sealed interface Route {
    // 一级页面（宽版左列 / 窄版底部导航）
    data object Home : Route
    data object Mine : Route
    data object Search : Route
    data object Effects : Route
    data object Settings : Route

    // 二级页面
    data object Daily : Route
    data object Toplists : Route
    data object Liked : Route
    data object Recent : Route
    data object Cloud : Route
    data object MyPlaylists : Route
    data class PlaylistPage(val id: Long, val name: String, val cover: String?) : Route
    data class ArtistPage(val id: Long, val name: String) : Route
    data class AlbumPage(val id: Long, val name: String, val cover: String?) : Route
    data class PodcastPage(val id: Long, val name: String, val cover: String?) : Route
}

/** 极简导航：一个一级页面（带它自己的顶部标签页）+ 二级页面栈。 */
class Nav {
    var root by mutableStateOf<Route>(Route.Home)
        private set
    val stack = mutableStateListOf<Route>()
    var nowPlayingOpen by mutableStateOf(false)

    /** 正开着操作面板的那首歌。 */
    var sheetTrack by mutableStateOf<com.cloudmusic.car.api.Track?>(null)

    /** 操作面板打开时先停在哪一页：0 = 四个操作，1 = 选歌单，2 = 选歌手（播放页的按钮直接进后两页）。 */
    var sheetStartPage = 0

    /** 「推荐」「我的」各自停在哪个标签页。 */
    var homeTab by mutableIntStateOf(0)
    var mineTab by mutableIntStateOf(0)
    var effectsTab by mutableIntStateOf(0)

    /** 歌单广场、新碟上架各自选中的分类，切走再回来还在。 */
    var plazaCategory by mutableIntStateOf(0)
    var newAlbumArea by mutableIntStateOf(0)

    val current: Route get() = stack.lastOrNull() ?: root
    val canGoBack: Boolean get() = nowPlayingOpen || stack.isNotEmpty() || root != Route.Home

    fun select(route: Route) {
        root = route
        stack.clear()
    }

    fun open(route: Route) {
        stack.add(route)
    }

    /** @return 是否处理了返回。 */
    fun back(): Boolean = when {
        nowPlayingOpen -> {
            nowPlayingOpen = false
            true
        }
        stack.isNotEmpty() -> {
            stack.removeAt(stack.lastIndex)
            true
        }
        root != Route.Home -> {
            root = Route.Home
            true
        }
        else -> false
    }
}
