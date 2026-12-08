package com.kugoumusic.car

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.kugoumusic.car.api.KuGouMusicClient
import com.kugoumusic.car.data.AccountStore
import com.kugoumusic.car.data.MusicCache
import com.kugoumusic.car.data.Settings
import com.kugoumusic.car.player.PlayerHub

class KuGouMusicApp : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        // 2026-12-08 用户决定：不再限定只能在跑跑桌面的容器里运行，直接装在车机系统上也能用
        KuGouMusicClient.init(this)
        Settings.init(this)
        MusicCache.init(this)
        AccountStore.init()
        PlayerHub.init(this)
    }

    override fun newImageLoader(): ImageLoader = MusicCache.imageLoader(this)
}
