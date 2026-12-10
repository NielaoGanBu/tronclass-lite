plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 签名证书路径：优先读取环境变量 TRONCLASS_KEYSTORE，其次 Gradle property `tronclass.keystore`，
// 均未设置时回退到仓库同级目录下的 ../work/resign.keystore（worktree 构建时请通过环境变量传入）。
val releaseKeystore = (
    System.getenv("TRONCLASS_KEYSTORE")?.takeIf { it.isNotBlank() }
        ?: (findProperty("tronclass.keystore") as String?)?.takeIf { it.isNotBlank() }
)?.let { rootProject.file(it) } ?: rootProject.file("../work/resign.keystore")

android {
    namespace = "top.nyqking.tronclasslite"
    compileSdk = 37

    defaultConfig {
        applicationId = "top.nyqking.tronclasslite"
        minSdk = 26
        targetSdk = 36
        versionCode = 201
        versionName = "2.0.1"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    signingConfigs {
        if (releaseKeystore.exists()) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = "123456"
                keyAlias = "key"
                keyPassword = "123456"
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = false
            if (releaseKeystore.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation(platform("androidx.compose:compose-bom:2025.10.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")

    implementation("androidx.camera:camera-camera2:1.6.1")
    implementation("androidx.camera:camera-lifecycle:1.6.1")
    implementation("androidx.camera:camera-view:1.6.1")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")

    implementation("com.google.code.gson:gson:2.14.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}
