import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.chaquo.python")
}

android {
    namespace = "com.videodl.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.hsu1106.ytdownloader"   // 和原版不同：兩個 App 可以同時裝
        minSdk = 29                 // Android 10+：可以免权限写入「下载」文件夹
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
        ndk {
            abiFilters += listOf("arm64-v8a")     // 手机基本都是 arm64，只打这一种，安装包小一半
        }
    }

    // 正式签名：密钥放在项目外层的「签名密钥」文件夹（不在 android 工程里，免得打包源码时带出去）。
    // 以后所有版本都必须用同一个密钥签名，朋友手机上才能直接覆盖升级。
    val keyProps = rootProject.file("../签名密钥/keystore.properties")
    signingConfigs {
        if (keyProps.exists()) {
            create("release") {
                val p = Properties().apply { keyProps.inputStream().use { load(it) } }
                storeFile = File(keyProps.parentFile, p.getProperty("storeFile"))
                storePassword = p.getProperty("storePassword")
                keyAlias = p.getProperty("keyAlias")
                keyPassword = p.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false      // Python 端按名字回调 Kotlin 方法，混淆会改名导致下载失败
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
    // MP3 編碼器（LAME，C 原始碼在 src/main/cpp）
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }
}

// 内置的解析内核版本：和电脑版一致；yt-dlp-ejs（YouTube 验证脚本）必须和 yt-dlp 配套，升级时两个一起改
val ytDlpVersion = "2026.11.23"
val ytDlpEjsVersion = "0.8.0"

// 解析核心直接复用电脑版源码：构建前把需要的文件同步进来（电脑版改了，手机版重新编译就会带上）
val syncPythonCore = tasks.register<Sync>("syncPythonCore") {
    from(rootProject.file("../app")) {
        include("__init__.py", "core.py", "extractors.py", "collection.py", "bilibili.py", "danmaku.py", "config.py",
            "history.py", "fastdl.py", "fastfd.py", "bili_lists.py", "core_update.py", "app_update.py", "gdrive.py", "cloud_guide.py", "secure_store.py", "runtime_update.py",
            "page_sniff.py", "sniffer.py", "browser.py", "comments.py", "comment_page.py",
            "fonts/VDSans-Regular.ttf", "fonts/VDSans-SemiBold.ttf", "fonts/VDSerif-Regular.ttf", "fonts/VDSerif-SemiBold.ttf",
            "fonts/OFL.txt")       // 评论存档网页里嵌的英文字体（SIL OFL）
    }
    into(layout.buildDirectory.dir("pycore/app"))
    // 内置内核的版本号：App 里在线更新内核时，只有比它新才会使用下载的版本
    inputs.property("ytDlpVersion", ytDlpVersion)
    inputs.property("ytDlpEjsVersion", ytDlpEjsVersion)
    doLast {
        layout.buildDirectory.file("pycore/app/_bundled.py").get().asFile.writeText(
            "# 构建时生成，不要手改\nYTDLP = '$ytDlpVersion'\nYTDLP_EJS = '$ytDlpEjsVersion'\n")
    }
}
tasks.named("preBuild") { dependsOn(syncPythonCore) }
tasks.matching { it.name.endsWith("PythonSources") }.configureEach { dependsOn(syncPythonCore) }

// 构建时用的 Python 3.13（只在打包时用来装 pip 依赖）：按顺序找
//   local.properties 里的 chaquopy.buildPython=… → 环境变量 CHAQUOPY_BUILD_PYTHON → 都没有就让 Chaquopy 自己找（py -3.13 / python3.13）
// 换电脑构建不用改这个文件（local.properties 不进 Git）
val buildPythonPath: String? = run {
    val local = rootProject.file("local.properties")
    val fromLocal = if (local.exists()) Properties().apply { local.inputStream().use { load(it) } }.getProperty("chaquopy.buildPython") else null
    (fromLocal ?: System.getenv("CHAQUOPY_BUILD_PYTHON"))?.trim()?.takeIf { it.isNotEmpty() }
}

chaquopy {
    defaultConfig {
        version = "3.13"
        buildPythonPath?.let { buildPython(it) }
        pip {
            install("yt-dlp==$ytDlpVersion")
            install("yt-dlp-ejs==$ytDlpEjsVersion")
            install("requests")
            install("segno")
        }
    }
    sourceSets {
        getByName("main") {
            srcDir("src/main/python")
            srcDir(layout.buildDirectory.dir("pycore").get().asFile)
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("io.coil-kt.coil3:coil-compose:3.6.3")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.6.3")
    // YouTube 的 JS 验证：借用系统 WebView 的 V8 引擎（手机上没有 Node.js）
    implementation("androidx.javascriptengine:javascriptengine:1.1.1")
}
