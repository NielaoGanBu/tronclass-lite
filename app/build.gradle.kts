plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 独立的 API 35 原生渲染回归套件。常规单测无需下载 Android 运行时镜像。
val campusUiTests = providers.gradleProperty("campusUiTests").orNull == "true"

// The endpoint itself is provisioned on the phone, never compiled into the APK.
// 本地交接构建无需查询任何私有配置。正式构建仍可注入校外配置摘要。
val unsignedCampusBeta = providers.gradleProperty("unsignedCampusBeta").orNull == "true"
val includeRelayDigest = !unsignedCampusBeta || providers.gradleProperty("includeCampusRelayDigest").orNull == "true"
val relayDigest = if (includeRelayDigest) providers.environmentVariable("USST_RELAY_DIGEST").orNull.orEmpty() else ""
require(relayDigest.isEmpty() || relayDigest.matches(Regex("[0-9a-f]{64}")))
if (unsignedCampusBeta && includeRelayDigest) require(relayDigest.isNotEmpty()) { "Missing relay profile digest" }

// Release credentials must be provisioned outside the checkout, never inferred from nearby files.
fun signingValue(env: String, property: String): String? {
    if (unsignedCampusBeta) return null
    return providers.environmentVariable(env).orNull?.takeIf { it.isNotBlank() }
        ?: providers.gradleProperty("tronclass.$property").orNull?.takeIf { it.isNotBlank() }
}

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
        versionCode = 318
        versionName = "3.0.5"
        buildConfigField("String", "USST_RELAY_DIGEST", "\"\"")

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
            versionNameSuffix = "-beta.1"
            buildConfigField("String", "USST_RELAY_DIGEST", "\"$relayDigest\"")
            isDebuggable = false
            // Beta 保持类名，便于回归排错。
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro", "proguard-beta.pro")
            matchingFallbacks += listOf("release")
        }
        debug {
            applicationIdSuffix = ".debug"
            // 调试包也可校验正式版同一份 .usst 配置，仍不内置地址或授权。
            buildConfigField("String", "USST_RELAY_DIGEST", "\"$relayDigest\"")
            // API 35 模拟器使用 x86_64。发行包继续只含 arm64-v8a。
            ndk.abiFilters += listOf("x86_64")
        }
        release {
            buildConfigField("String", "USST_RELAY_DIGEST", "\"$relayDigest\"")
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
    // 独立 JAR 的类路径索引在合并的 Android DEX 中无效。
    packaging.resources.excludes += "META-INF/INDEX.LIST"
    packaging.resources.excludes += "META-INF/services/reactor.blockhound.integration.BlockHoundIntegration"

    // 可选协议联调只连接由测试进程启动的临时 Python 回环服务。
    if (providers.gradleProperty("noticeInterop").orNull == "true") {
        sourceSets.getByName("test").kotlin.directories.add("src/noticeTest/java")
        testOptions.unitTests.all {
            it.systemProperty("notice.fixture", rootProject.file("deploy/notices/android_fixture.py").absolutePath)
            it.systemProperty("notice.python", rootProject.file(
                if (File.separatorChar == '\\') "build/notice-venv/Scripts/python.exe" else "build/notice-venv/bin/python"
            ).absolutePath)
        }
    }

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
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    if (campusUiTests) {
        testImplementation("org.robolectric:robolectric:4.16.1")
        testImplementation("androidx.compose.ui:ui-test-junit4")
        debugImplementation("androidx.compose.ui:ui-test-manifest")
    }
}
