plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.luogen.filehub"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.luogen.filehub"
        minSdk = 24
        targetSdk = 34
        versionCode = 420
        versionName = "2.17.25"
        ndk {
            // libarchive 只带这两个 ABI 的原生库，避免包体白胖
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }

    ndkVersion = "26.3.11579264"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // jsch 与 bcprov 都带多版本 OSGI MANIFEST，打包会撞名
        resources.pickFirsts += "**/OSGI-INF/MANIFEST.MF"
        jniLibs {
            // 模拟器内核是预编译的第三方 .so，别让 AGP 再去 strip，避免改坏 ELF
            keepDebugSymbols += "**/libcore_*.so"
            // 压缩进 APK、安装时解压到 lib 目录：这样 dlopen 一定能按路径找到内核
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.browser:browser:1.8.0")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.appcompat:appcompat:1.7.0")

    val composeBom = platform("androidx.compose:compose-bom:2024.09.02")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")

    implementation("org.apache.commons:commons-compress:1.26.2")
    // 加密 zip（ZipCrypto / AES 加密）读取与解压
    implementation("net.lingala.zip4j:zip4j:2.11.5")
    // tar.zst / tar.lz4 / tar.br 真正解压所需；不做假解压
    // Android 版 zstd 纯 Java 解码（已替换 sun.misc.Unsafe 静态常量，适配安卓）
    implementation(files("libs/aircompressor-android.jar"))
    implementation("org.brotli:dec:0.1.2")
    implementation("org.tukaani:xz:1.9")
    implementation("com.github.junrar:junrar:7.5.5")
    // Shizuku：拿到 shell 权限后用 pm install 静默安装，彻底绕开未备案弹窗
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    // RAR4/RAR5 加密（含加密文件名）读取：junrar 只到 RAR4，RAR5 加密靠 libarchive
    implementation("me.zhanghai.android.libarchive:library:1.1.5")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("com.caverock:androidsvg-aar:1.4")
    // 远程存储：FTP/FTPS、SFTP、SMB
    implementation("commons-net:commons-net:3.11.1")
    implementation("com.github.mwiede:jsch:0.2.20")
    implementation("com.hierynomus:smbj:0.13.0")
    implementation("org.bouncycastle:bcprov-jdk18on:1.78.1")

    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
}
