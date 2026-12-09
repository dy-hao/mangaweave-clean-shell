import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 版本号唯一来源：根目录 version.properties 的 versionName（MAJOR.MINOR.PATCH）。
// versionCode 由 versionName 按固定规则派生，避免两者脱节：
//   versionCode = MAJOR * 10000 + MINOR * 100 + PATCH
// 例：1.0.10 -> 10010。
val versionProps = Properties().apply {
    val f = rootProject.file("version.properties")
    check(f.exists()) { "缺少版本号唯一来源文件 version.properties" }
    f.inputStream().use { load(it) }
}

val appVersionName: String = requireNotNull(versionProps.getProperty("versionName")) {
    "version.properties 缺少 versionName"
}.trim()

val versionSegments = appVersionName.split(".")
require(versionSegments.size == 3 && versionSegments.all { it.toIntOrNull() != null }) {
    "versionName 必须为 MAJOR.MINOR.PATCH 且每段为非负整数，当前为 $appVersionName"
}
val versionMajor = versionSegments[0].toInt()
val versionMinor = versionSegments[1].toInt()
val versionPatch = versionSegments[2].toInt()
require(versionMinor < 100 && versionPatch < 100) {
    "versionName 的 MINOR/PATCH 必须小于 100，才能保证派生 versionCode 唯一，当前为 $appVersionName"
}
val appVersionCode: Int = versionMajor * 10_000 + versionMinor * 100 + versionPatch

// 签名信息从 local.properties（已被 .gitignore 排除）或环境变量读取，不落库。
// local.properties 键名：mangaweave.keystore / mangaweave.keystore.password /
//                    mangaweave.key.alias / mangaweave.key.password
// 环境变量：MW_KEYSTORE_FILE / MW_KEYSTORE_PASSWORD / MW_KEY_ALIAS / MW_KEY_PASSWORD
val signingProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

fun signingProp(key: String, env: String): String? =
    signingProps.getProperty(key)?.takeIf { it.isNotBlank() }
        ?: System.getenv(env)?.takeIf { it.isNotBlank() }

// CI 或未配置签名时仍可完成 assembleRelease（产出未签名 APK），
// 只有密钥、别名、密码齐全且文件存在时才启用 release 签名。
val releaseKeystorePath = signingProp("mangaweave.keystore", "MW_KEYSTORE_FILE")
val hasReleaseSigning = !releaseKeystorePath.isNullOrBlank() &&
    !signingProp("mangaweave.keystore.password", "MW_KEYSTORE_PASSWORD").isNullOrBlank() &&
    !signingProp("mangaweave.key.alias", "MW_KEY_ALIAS").isNullOrBlank() &&
    !signingProp("mangaweave.key.password", "MW_KEY_PASSWORD").isNullOrBlank() &&
    rootProject.file(releaseKeystorePath).exists()

android {
    namespace = "app.mangaweave"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.mangaweave"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }

    lint {
        // 冻结存量问题；本次改动新增的 lint 错误仍会让 CI 失败。
        baseline = file("lint-baseline.xml")
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                // 沿用历史 debug 证书，保证老用户可覆盖升级、不丢数据。
                storeFile = rootProject.file(releaseKeystorePath!!)
                storePassword = signingProp("mangaweave.keystore.password", "MW_KEYSTORE_PASSWORD")
                keyAlias = signingProp("mangaweave.key.alias", "MW_KEY_ALIAS")
                keyPassword = signingProp("mangaweave.key.password", "MW_KEY_PASSWORD")
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // 未配置签名（如 CI）时保持未签名，assembleRelease 仍可成功执行。
            signingConfig = signingConfigs.findByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    // 产物文件名带版本号与 versionCode，便于区分覆盖安装包。
    applicationVariants.all {
        outputs.all {
            (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl).outputFileName =
                "MangaWeave-$appVersionName-$appVersionCode.apk"
        }
    }
}

dependencies {
    implementation(project(":source-rule"))

    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.8.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    testImplementation("junit:junit:4.13.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
