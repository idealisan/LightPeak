plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// 双架构：默认 arm64-v8a；x86_64 用 -Plightpeak.abi=x86_64
// PowerShell 里可用环境变量 ORG_GRADLE_PROJECT_lightpeak.abi=x86_64
val buildAbi = (findProperty("lightpeak.abi") as String?) ?: "arm64-v8a"
val supportedAbis = setOf("arm64-v8a", "x86_64")
require(buildAbi in supportedAbis) {
    "lightpeak.abi 必须是 $supportedAbis 之一，当前为 '$buildAbi'"
}

// 伪装包名/应用名：只改 applicationId 与 launcher 标签，代码和 namespace 保持不变。
// CI 用 -Plightpeak.applicationId=com.dotgears.flappybird -Plightpeak.appLabel="Flappy Bird"
// 额外构建一套 Flappy Bird 外观的 APK；不传参数时仍是正常的 LightPeak。
val appId = (findProperty("lightpeak.applicationId") as String?)
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?: "com.lightpeak.app"
val appLabel = (findProperty("lightpeak.appLabel") as String?)
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?: "LightPeak"
require(appId.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+"))) {
    "lightpeak.applicationId 不是合法包名：'$appId'"
}

android {
    namespace = "com.lightpeak.app"
    compileSdk = 36

    defaultConfig {
        applicationId = appId
        minSdk = 24
        targetSdk = 36
        versionCode = 17
        versionName = "0.9.0"

        manifestPlaceholders["appLabel"] = appLabel

        ndk {
            abiFilters += buildAbi
        }
    }

    signingConfigs {
        create("release") {
            val keystorePath = System.getenv("LP_KEYSTORE_FILE")
            if (!keystorePath.isNullOrBlank()) {
                storeFile = file(keystorePath)
                // GitHub Secrets 复制时可能带入首尾空白，统一 trim。
                storePassword = System.getenv("LP_KEYSTORE_PASSWORD")?.trim()
                keyAlias = System.getenv("LP_KEY_ALIAS")?.trim()
                keyPassword = System.getenv("LP_KEY_PASSWORD")?.trim()
                // minSdk 24，v2 方案已覆盖，无需 v1。
                enableV1Signing = false
                enableV2Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // 没有签名环境变量时仍可构建未签名 APK（本地验证用）。
            signingConfigs.findByName("release")?.takeIf { it.storeFile != null }?.let {
                signingConfig = it
            }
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
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    packaging {
        // true = 压缩 so、安装时解压到 app-private 目录；libgojni.so 较大，实测 APK 从 72MB 降到 29MB。
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)

    implementation(libs.kotlinx.serialization.json)

    // iOS 风格组件库（活跃 fork；POM 声明 Kotlin 2.2.10 / JetBrains Compose 1.9.3，见 libs.versions.toml）
    implementation(libs.cupertino)

    // 二维码扫描：成熟的 ZXing Android Embedded，自带相机预览与解码；
    // 相机权限在首次打开扫描页前由应用层申请。
    implementation(libs.zxing.embedded)
    implementation(libs.zxing.core)

    // xray-core engine built by gomobile; see gobridge/.
    val xrayAar = if (buildAbi == "x86_64") "libs/xray-x86_64.aar" else "libs/xray.aar"
    implementation(files(xrayAar))

    // Room（Kotlin 2.x 推荐 KSP，Room 2.7 要求 KSP2）
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.robolectric)
}


