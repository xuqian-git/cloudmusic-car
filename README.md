# 车机音乐 App：网易云 / QQ 音乐 / 酷狗（Android）

一个仓库出三个独立的非官方车机音乐 App，界面是原车风格，横屏、竖屏和窄分区都能自适应。
可以直接装在车机系统上用，也可以放进跑跑桌面的分区里。

| 模块 | App | 包名 | 版本 |
|------|-----|------|------|
| `app/` | 网易云音乐 | `com.cloudmusic.car` | 2.0.7 |
| `qqmusic/` | QQ 音乐 | `com.qqmusic.car` | 2.0.5 |
| `kugoumusic/` | 酷狗音乐 | `com.kugoumusic.car` | 2.0.5 |

网易云的接口与 weapi/eapi 加密移植自 [missuo/kumone](https://github.com/missuo/kumone)（LGPL-3.0）；
QQ 音乐、酷狗的接口按各自客户端的公开网络行为独立实现。三个 App 的账号、设置、队列和缓存互相隔离。

## 功能

- **登录**
  - 网易云：网易云音乐 App 扫码（微信扫码无效），或手机号验证码登录（自带数字键盘）
  - QQ 音乐：手机 QQ 音乐 App 扫码
  - 酷狗：酷狗音乐 App、QQ 或微信扫码
- **发现**：每日推荐、私人漫游、心动模式、推荐歌单；歌单广场、新碟上架、排行榜、歌手榜；歌手主页、专辑详情
- **我的**：我喜欢的音乐、最近播放、自建/收藏歌单、听歌排行、收藏专辑、关注歌手（酷狗另有音乐云盘）。哪些能用要看各平台接口给不给
- **搜索**：输入联想，结果分歌曲 / 歌手 / 专辑 / 歌单；保留搜索记录（最多 20 条）
- **歌曲操作**：喜欢、加到歌单、去歌手、去专辑；关注歌手、收藏专辑和歌单
- **播放页**：封面取色背景、同步滚动歌词（含翻译，点一句就跳过去）、随机 / 单曲循环、播放队列
- **音效**：均衡器（8 个预设，五段可以拖）、歌曲之间淡入淡出、音质（标准 / 极高 / 无损 / Hi-Res，没权限时自动降级）、缓存上限（1 / 2 / 5 / 10 GB）
- **无损解码**：自带 FLAC 软件解码器。车机上的高通 FLAC 硬件解码器解不了高码率文件，会一直缓冲
- **车机集成**（Media3 MediaSession）：系统媒体通知、车机媒体中心、方向盘按键；把「当前这首有没有喜欢」挂在媒体会话上，桌面底栏能显示和操作红心；接跑跑语音点歌（媒体会话命令 `com.paopao.music.VOICE_PLAY`：按歌名 / 歌手搜歌、放某个歌手的歌、我喜欢的音乐、每日推荐）
- 配色跟随系统日夜；VIP 歌曲和没版权的歌显示成灰色，播放时自动跳过

## 构建

需要 JDK 17+ 和 Android SDK（`compileSdk = 36`）。最低支持 Android 9（API 28）。

```bash
./gradlew :app:assembleRelease          # 网易云 → app/build/outputs/apk/release/app-release.apk
./gradlew :qqmusic:assembleRelease      # QQ 音乐 → qqmusic/build/outputs/apk/release/qqmusic-release.apk
./gradlew :kugoumusic:assembleRelease   # 酷狗 → kugoumusic/build/outputs/apk/release/kugoumusic-release.apk
./gradlew assembleRelease               # 三个一起打
```

Windows 上把 `./gradlew` 换成 `gradlew.bat`。

Release 包用正式签名，从根目录读 `keystore.properties` 和 `keystore/cloudmusic-release.jks`（这两个文件都不进仓库）。
**一定要备份这两个文件**：丢了就再也发不了能覆盖安装的更新。文件不存在时会自动改用 debug 签名。

## 调试

- `./gradlew assembleDebug` 打出三个 debug 包，手机、平板、模拟器都能直接装，也可以在 Android Studio 里直接 Run。
- 想不登录先看界面：启动时带 `--ez guest true`，例如
  `adb shell am start -n com.cloudmusic.car/.MainActivity --ez guest true`（只有 debug 包认这个参数）。
- 单元测试：`./gradlew testDebugUnitTest`。

## 技术栈

| 层面 | 技术 |
|------|------|
| 语言 | Kotlin 2.0.21（JVM 17） |
| UI | Jetpack Compose + Material 3（BOM 2024.09.03） |
| 播放器 | Media3 / ExoPlayer 1.4.1 + MediaSessionService，FLAC 软件解码（media3 decoder-flac + libflacJNI） |
| 网络 | OkHttp 4.12；网易云 weapi/eapi 加密（AES + RSA）自行实现 |
| 图片 | Coil 2.7 |
| 其他 | Palette（封面取色）、ZXing（登录二维码）、kotlinx-coroutines |
| 构建 | Gradle 8.x + AGP 8.7.3，Kotlin DSL |

## 自适应

界面按设计稿尺寸（宽屏基准宽 1440、窄分区基准宽 750）换算 density，不同分辨率和 DPI 的车机上
显示比例一致。宽屏是左列导航，窄分区是底部一排导航。

## 目录

```
app/          网易云音乐
qqmusic/      QQ 音乐
kugoumusic/   酷狗音乐
  └─ src/main/java/…/car/
       api/      接口、加密、数据模型
       player/   ExoPlayer 队列（播放地址按需解析）、MediaSessionService、淡入淡出、语音点歌
       data/     账号、红心、设置、缓存、搜索记录
       ui/       主题、导航、各页面
shared/
  nowplaying/  三个 App 共用的播放页
  flac/        FLAC 软件解码器源码和 libflacJNI
```

## 许可证

本项目以 GNU LGPL-3.0 发布。许可证正文见 [`LICENSE`](LICENSE)，其中引用的 GNU GPL-3.0 条款见 [`COPYING.GPL`](COPYING.GPL)。
