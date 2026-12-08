package com.qqmusic.car

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.qqmusic.car.api.QQMusicClient
import com.qqmusic.car.data.AccountStore
import com.qqmusic.car.data.MusicCache
import com.qqmusic.car.data.Settings
import com.qqmusic.car.player.PlayerHub

class QQMusicApp : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        // 2026-12-08 用户决定：不再限定只能在跑跑桌面的容器里运行，直接装在车机系统上也能用
        QQMusicClient.init(this)
        Settings.init(this)
        MusicCache.init(this)
        AccountStore.init()
        PlayerHub.init(this)
    }

    override fun newImageLoader(): ImageLoader = MusicCache.imageLoader(this)
}
