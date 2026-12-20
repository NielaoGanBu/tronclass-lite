# Keep JSON field names, generic types and all model constructors, including Kotlin defaults.
# Methods are still eligible for shrinking and obfuscation.
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*
-keep class top.nyqking.tronclasslite.data.** {
    <fields>;
    <init>(...);
}

# Manifest components and metadata-discovered initializers. Library consumer rules
# handle CameraX backends, ML Kit JNI, Compose runtime and coroutine internals.
-keep class top.nyqking.tronclasslite.** extends android.app.Service { public <init>(); }
-keep class androidx.core.content.FileProvider { public <init>(); }
-keep class com.google.mlkit.** implements com.google.firebase.components.ComponentRegistrar { public <init>(); }
-keep class androidx.camera.** implements androidx.camera.core.CameraXConfig$Provider { public <init>(); }
-keep class * implements kotlinx.coroutines.internal.MainDispatcherFactory { public <init>(); }

# Netty uses Atomic*FieldUpdater reflection for channel and buffer state.
-keepclassmembers,allowoptimization class io.netty.** {
    volatile <fields>;
}
# Netty selects a logger at runtime. No third-party logging backend is bundled.
-dontwarn org.slf4j.**
-dontwarn org.apache.log4j.**
-dontwarn org.apache.logging.log4j.**
# Compose compiler-generated calls are direct. Keep only app methods annotated
# for tooling, never the entire runtime or the dependency graph of all composables.
-keepclassmembers,allowoptimization class top.nyqking.tronclasslite.ui.** {
    @androidx.compose.ui.tooling.preview.Preview *** *(...);
}
