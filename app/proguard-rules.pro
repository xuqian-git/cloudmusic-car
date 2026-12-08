# org.json / OkHttp / Media3 ship their own consumer rules.
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Loaded reflectively from a signed .ppmusic bundle by Paopao Desktop.
-keep class com.cloudmusic.car.plugin.CloudMusicPlugin { public *; }

# 无损软件解码器：播放器按类名反射加载，libflacJNI 按名字和签名回调这几个类。
-keep class androidx.media3.decoder.flac.** { *; }
-keep class androidx.media3.extractor.FlacStreamMetadata { *; }
-keep class androidx.media3.extractor.metadata.flac.PictureFrame { *; }
