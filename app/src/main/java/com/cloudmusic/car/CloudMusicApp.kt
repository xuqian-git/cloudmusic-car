package com.cloudmusic.car

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.cloudmusic.car.api.NeteaseClient
import com.cloudmusic.car.data.AccountStore
import com.cloudmusic.car.data.MusicCache
import com.cloudmusic.car.data.Settings
import com.cloudmusic.car.player.PlayerHub

class CloudMusicApp : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        // 2026-12-07 用户决定：不再限定只能在跑跑桌面的容器里运行，直接装在车机系统上也能用
        NeteaseClient.init(this)
        Settings.init(this)
        MusicCache.init(this)
        AccountStore.init()
        PlayerHub.init(this)
    }

    override fun newImageLoader(): ImageLoader = MusicCache.imageLoader(this)
}
