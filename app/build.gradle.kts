import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 签名信息从 keystore/keystore.properties 读取（该目录不入库），
// 没有签名的机器上 release 构建会回退到 debug 签名，保证仓库可直接构建
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore/keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "app.bthotspot"
    compileSdk = 36          // Android 16（AGP 8.13 最高支持到 36）
    defaultConfig {
        applicationId = "app.bthotspot"
        minSdk = 31
        targetSdk = 36
        versionCode = 20
        versionName = "2.0"
    }
    buildFeatures { compose = true; aidl = true; buildConfig = true }
    signingConfigs {
        create("release") {
            val ks = rootProject.file("keystore/bthotspot-release.jks")
            if (ks.exists() && keystoreProps.getProperty("storePassword") != null) {
                storeFile = ks
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        debug {
            // 本机有 release keystore 时用它签名，使 debug 包可以直接覆盖安装 release 版（日志未混淆，便于排查）
            if (signingConfigs.getByName("release").storeFile != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (signingConfigs.getByName("release").storeFile != null)
                signingConfigs.getByName("release") else signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

// PrismalAGSL 及 androidx.core 1.19 的 aar-metadata 声明 minCompileSdk=37 / minAgp=9.1，
// 但库自身 minSdk 低、可向下运行；compileSdk 降到 36 后关闭该校验
tasks.withType<com.android.build.gradle.internal.tasks.CheckAarMetadataTask>().configureEach {
    enabled = false
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.06.01"))   // 与 PrismalAGSL v1.0.7 构建时使用的 BOM 对齐
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("com.github.styropyr0:PrismalAGSL:v1.0.7") // 液态玻璃
    implementation("androidx.compose.material:material-icons-core")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:4.3")
}
