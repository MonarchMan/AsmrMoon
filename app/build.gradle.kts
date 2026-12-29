plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// 应用版本只维护这三个分量。次版本和修订号各占两位，避免不同版本产生相同的安装序号。
val major = 0
val minor = 4
val patch = 2
require(major >= 0 && minor in 0..99 && patch in 0..99) {
    "主版本不能为负，次版本和修订号必须在 0 到 99 之间"
}
val appVersionCode = major * 10_000L + minor * 100 + patch
require(appVersionCode in 1..Int.MAX_VALUE.toLong()) { "应用安装序号必须是正整数且不超过 Int 上限" }

// 独立的设备测试仅在显式启用时替换测试变体，保持日常 Debug 单测任务不变。
val smoke = providers.gradleProperty("uiSmoke").orNull == "true"

// 只在显式提供完整配置时签署本地 Release。普通开发和 CI 构建不读取本机密钥。
val releaseStorePath = providers.environmentVariable("ASMRMOON_KEYSTORE_PATH").orNull
val releaseStorePassword = providers.environmentVariable("ASMRMOON_KEYSTORE_PASSWORD").orNull
require((releaseStorePath == null && releaseStorePassword == null) ||
    (!releaseStorePath.isNullOrBlank() && !releaseStorePassword.isNullOrBlank())) {
    "正式签名需要同时指定密钥库路径和密码"
}
android {
    namespace = "dev.asmrmoon"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    defaultConfig {
        applicationId = "dev.asmrmoon"
        minSdk = 26
        targetSdk = 37
        versionCode = appVersionCode.toInt()
        versionName = "$major.$minor.$patch"
        if (smoke) testInstrumentationRunner = "dev.asmrmoon.NavigationSmoke"
    }
    buildFeatures { compose = true }
    // 仪器测试始终只安装到独立测试包，避免覆盖正在使用的播放器。
    if (smoke) {
        testBuildType = "uiSmoke"
        // 只给仪器测试包提供旧版建表语句，正常应用不打包历史结构。
        sourceSets.getByName("androidTest").assets.directories.add("schemas")
    }
    val releaseKey = releaseStorePath?.let { path ->
        signingConfigs.create("official") {
            storeFile = file(path)
            storeType = "PKCS12"
            storePassword = releaseStorePassword
            keyAlias = "asmrmoon"
            keyPassword = releaseStorePassword
        }
    }
    buildTypes {
        if (smoke) create("uiSmoke") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".uitest"
            matchingFallbacks += "debug"
        }
        release {
            signingConfig = releaseKey
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        create("staging") {
            // 真机验收沿用发布版压缩规则，使用本机调试签名覆盖测试包，保留应用数据。
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

androidComponents {
    onVariants(selector().all()) { variant ->
        if (variant.buildType !in setOf("debug", "uiSmoke")) return@onVariants
        // Keep the AndroidX native libraries intact for local debugging.
        variant.packaging.jniLibs.keepDebugSymbols.addAll(
            "**/libandroidx.graphics.path.so", "**/libdatastore_shared_counter.so"
        )
    }
}

ksp { arg("room.schemaLocation", file("schemas").absolutePath) }

val okhttpVersion = "5.5.1"

// Local tests run on the JVM, where the Android Log implementation is a stub.
configurations.matching { it.name.endsWith("UnitTestRuntimeClasspath") }.configureEach {
    resolutionStrategy.dependencySubstitution {
        substitute(module("com.squareup.okhttp3:okhttp"))
            .using(module("com.squareup.okhttp3:okhttp-jvm:$okhttpVersion"))
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.navigation:navigation-compose:2.10.2")
    implementation("androidx.activity:activity-compose:1.13.1")
    // Android 14 起走系统凭据提供方，旧系统沿用 Autofill，不强制依赖 Google Play 服务。
    implementation("androidx.credentials:credentials:1.6.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.squareup.retrofit2:retrofit:3.0.0")
    implementation("com.squareup.retrofit2:converter-gson:3.0.0")
    implementation("com.squareup.okhttp3:okhttp:$okhttpVersion")
    implementation("androidx.room:room-runtime:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")
    implementation("androidx.datastore:datastore-preferences:1.3.0")
    val media3 = "1.8.0"
    for (module in listOf("exoplayer", "exoplayer-hls", "session", "ui", "datasource-okhttp")) {
        implementation("androidx.media3:media3-$module:$media3")
    }
    implementation("io.coil-kt:coil-compose:2.7.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:$okhttpVersion")
}
