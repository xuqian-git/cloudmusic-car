import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.kugoumusic.car"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.kugoumusic.car"
        minSdk = 28
        targetSdk = 35
        versionCode = 202
        versionName = "2.0.2"
        // 只出车机用的两种架构：无损解码库只有这两种，别的架构留着反而会装上缺库的包
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    // 正式签名：读取工程根目录的 keystore.properties（不入库）；缺失时回退到 debug 签名
    val keystoreProps = Properties().apply {
        val f = rootProject.file("keystore.properties")
        if (f.exists()) f.inputStream().use(::load)
    }
    signingConfigs {
        if (keystoreProps.isNotEmpty()) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }
    buildFeatures {
        compose = true
    }
    // 三个功能包共用的播放页源码，编进各自的 DEX（打包脚本只收本模块的类）
    sourceSets {
        getByName("main").java.srcDir("../shared/nowplaying/src/main/java")
        getByName("main").java.srcDir("../shared/enginelink/src/main/java")
        // 无损软件解码器（media3 decoder-flac 源码 + libflacJNI）：车机自带的高通 FLAC 解码器解不出高码率文件
        getByName("main").java.srcDir("../shared/flac/src/main/java")
        getByName("main").jniLibs.srcDir("../shared/flac/jniLibs")
        getByName("test").java.srcDir("../shared/nowplaying/src/test/java")
    }
}

dependencies {
    // Must stay ABI-aligned with the Compose runtime supplied by Paopao Desktop.
    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")

    implementation("androidx.media3:media3-exoplayer:1.4.1")
    // shared/flac 的源码用到的注解，只在编译时要
    compileOnly("org.checkerframework:checker-qual:3.43.0")
    implementation("androidx.media3:media3-session:1.4.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.4.1")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.palette:palette-ktx:1.0.0")
    implementation("com.google.zxing:core:3.5.3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
