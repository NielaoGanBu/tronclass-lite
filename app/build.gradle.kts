plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 独立的 API 35 原生渲染回归套件。常规单测无需下载 Android 运行时镜像。
val campusUiTests = providers.gradleProperty("campusUiTests").orNull == "true"

// 可选的个人版接入点，只接受公网域名与 IPv4 的字面字符。密钥、证书、配对码均不进入构建。
val relayHost = providers.environmentVariable("USST_RELAY_HOST").orNull.orEmpty().trim().lowercase()
val relayIp = providers.environmentVariable("USST_RELAY_IP").orNull.orEmpty().trim()
require(relayHost.isEmpty() == relayIp.isEmpty()) { "USST_RELAY_HOST 和 USST_RELAY_IP 需同时设置或同时留空" }
require(relayHost.length <= 253 && relayHost.matches(Regex("[a-z0-9.-]*")) &&
    relayIp.length <= 15 && relayIp.matches(Regex("[0-9.]*"))) { "私有接入地址格式无效" }

// Release credentials must be provisioned outside the checkout, never inferred from nearby files.
fun signingValue(env: String, property: String): String? =
    providers.environmentVariable(env).orNull?.takeIf { it.isNotBlank() }
        ?: providers.gradleProperty("tronclass.$property").orNull?.takeIf { it.isNotBlank() }

val releaseKeystore = signingValue("TRONCLASS_KEYSTORE", "keystore")?.let { rootProject.file(it) }
val releaseStorePassword = signingValue("TRONCLASS_STORE_PASSWORD", "storePassword")
val releaseKeyAlias = signingValue("TRONCLASS_KEY_ALIAS", "keyAlias")
val releaseKeyPassword = signingValue("TRONCLASS_KEY_PASSWORD", "keyPassword")
val canSignRelease = releaseKeystore?.isFile == true &&
    releaseStorePassword != null && releaseKeyAlias != null && releaseKeyPassword != null

android {
    namespace = "top.nyqking.tronclasslite"
    compileSdk = 37

    defaultConfig {
        applicationId = "top.nyqking.tronclasslite"
        minSdk = 26
        // Release contract targets Android 16 until the next platform migration.
        //noinspection OldTargetApi
        targetSdk = 36
        versionCode = 305
        versionName = "3.0.0"
        buildConfigField("String", "USST_RELAY_HOST", "\"\"")
        buildConfigField("String", "USST_RELAY_IP", "\"\"")

        ndk {
            // This distribution ships only to arm64 phones, not ChromeOS.
            //noinspection ChromeOsAbiSupport
            abiFilters += listOf("arm64-v8a")
        }
    }

    signingConfigs {
        if (canSignRelease) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        create("beta") {
            applicationIdSuffix = ".beta"
            versionNameSuffix = "-beta.6"
            buildConfigField("String", "USST_RELAY_HOST", "\"$relayHost\"")
            buildConfigField("String", "USST_RELAY_IP", "\"$relayIp\"")
            isDebuggable = false
            // 移除未使用的 Netty 服务端 TLS 探测代码及其示例私钥。Beta 保持类名，便于回归排错。
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro", "proguard-beta.pro")
            matchingFallbacks += listOf("release")
        }
        debug {
            applicationIdSuffix = ".debug"
            // API 35 模拟器使用 x86_64。发行包继续只含 arm64-v8a。
            ndk.abiFilters += listOf("x86_64")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (canSignRelease) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }
    packaging.resources.merges += "META-INF/io.netty.versions.properties"
    // 独立 JAR 的类路径索引在合并的 Android DEX 中无效。
    packaging.resources.excludes += "META-INF/INDEX.LIST"
    packaging.resources.excludes += "META-INF/services/reactor.blockhound.integration.BlockHoundIntegration"

    if (campusUiTests) {
        sourceSets.getByName("test").kotlin.directories.add("src/campusTest/java")
        testOptions.unitTests.isIncludeAndroidResources = true
        testOptions.unitTests.all {
            it.maxHeapSize = "3g"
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

// Debug, lint and unit tests need no signing secrets. Never silently assemble an unsigned release.
if (!canSignRelease) {
    val requireReleaseSigning = tasks.register("requireReleaseSigning") {
        doLast { error("Release signing is not configured. See README.md / 正式发布.") }
    }
    tasks.matching { it.name == "packageRelease" || it.name == "bundleRelease" }.configureEach {
        dependsOn(requireReleaseSigning)
    }
}

dependencies {
    implementation(project(":schedule"))
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    // The 2026.12 BOM requires SDK 37.1. CI and local builds use 37.0.
    //noinspection GradleDependency
    implementation(platform("androidx.compose:compose-bom:2025.10.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")

    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation("androidx.camera:camera-view:1.7.0")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")

    implementation("com.google.code.gson:gson:2.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    if (campusUiTests) {
        testImplementation("org.robolectric:robolectric:4.16.1")
        testImplementation("androidx.compose.ui:ui-test-junit4")
        debugImplementation("androidx.compose.ui:ui-test-manifest")
    }
}
