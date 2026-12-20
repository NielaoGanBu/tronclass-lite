plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}

val campusUiTests = providers.gradleProperty("campusUiTests").orNull == "true"
val walletSdk = providers.gradleProperty("walletSdk").orNull == "true"

// 只集成上理版。应用 ID、版本、签名、启动图标和更新均由 :app 负责。
android {
    namespace = "top.nyqking.kb"
    compileSdk = 37
    resourcePrefix = "kb_"

    defaultConfig {
        minSdk = 26
        buildConfigField("String", "SITE_ORIGIN", "\"https://kb.nyqking.top\"")
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
    if (campusUiTests) {
        testOptions.unitTests.isIncludeAndroidResources = true
        testOptions.unitTests.all {
            it.maxHeapSize = "2g"
            // Robolectric 会在进程内变更 JCA 提供者顺序。混跑时将原生界面与真实 TLS 回环隔离。
            it.forkEvery = 1
            it.jvmArgs("--add-opens=java.base/java.io=ALL-UNNAMED")
            it.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
            it.systemProperty("campus.artifacts", layout.buildDirectory.dir("reports/campus").get().asFile.path)
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

androidComponents.onVariants { variant ->
    variant.sources.kotlin?.addStaticSourceDirectory(
        if (walletSdk) "src/walletSdk/java" else "src/walletLocal/java"
    )
    if (!campusUiTests) return@onVariants
    variant.hostTests.values.forEach {
        it.sources.kotlin?.addStaticSourceDirectory("src/campusTest/java")
        if (walletSdk) it.sources.kotlin?.addStaticSourceDirectory("src/walletCampusTest/java")
    }
}

dependencies {
    if (walletSdk) api(project(":wallet-sdk"))
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime:2.11.1")
    implementation(platform("androidx.compose:compose-bom:2025.10.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("com.google.zxing:core:3.5.3")
    // 使用宿主已有的严格流式 JSON 解析器，避免 Android JSONObject 的宽松语法和类型转换。
    implementation("com.google.code.gson:gson:2.15.0")
    // 两层独立的系统 SSLEngine，HTTP 仅在通过校方主机名验证的内层发送。
    implementation("io.netty:netty-codec-http:4.1.142.Final")
    implementation("io.netty:netty-handler:4.1.142.Final")
    // 内置中文模型，用户选择的住理余额截图无需上传或临时下载模型。
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    // 回环测试即时生成测试证书，不读取设备、用户或其他仓库的证书文件。
    testImplementation("org.bouncycastle:bcpkix-jdk18on:1.80.2")
    // 客户端同时在 JDK TLS 与 Android 同源的 Conscrypt 引擎上跑双层回环。
    testImplementation("org.conscrypt:conscrypt-openjdk-uber:2.5.2")
    testImplementation("org.json:json:20250517")
    if (campusUiTests) {
        testImplementation("org.robolectric:robolectric:4.16.1")
        testImplementation("androidx.compose.ui:ui-test-junit4")
        debugImplementation("androidx.compose.ui:ui-test-manifest")
    }
}
