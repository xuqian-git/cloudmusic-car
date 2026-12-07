package com.cloudmusic.car

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.cloudmusic.car.player.PlaybackService
import com.cloudmusic.car.ui.AppRoot
import com.cloudmusic.car.ui.theme.CloudMusicTheme

class MainActivity : ComponentActivity() {
    private var controller: ListenableFuture<MediaController>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        // 只在独立调试包里有用：带 --ez guest true 启动可以不登录直接看界面（联调版式用）
        val guest = intent.getBooleanExtra("guest", false) &&
            (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        // 同样只在调试包里有用：--ez login true 强制显示登录页（已登录的机器上看登录页版式）
        val forceLogin = intent.getBooleanExtra("login", false) &&
            (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        // 每次打开直接进播放页看歌词；系统因为换深浅色之类重建界面时不算「打开」
        val openPlayer = savedInstanceState == null
        setContent {
            CloudMusicTheme { AppRoot(guest = guest, openPlayer = openPlayer, forceLogin = forceLogin) }
        }
    }

    override fun onStart() {
        super.onStart()
        // 绑定媒体会话服务，使播放时能进入前台并显示系统通知栏控制。
        controller = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java)))
            .buildAsync()
    }

    override fun onStop() {
        controller?.let { MediaController.releaseFuture(it) }
        controller = null
        super.onStop()
    }
}
