plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}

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
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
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
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}
