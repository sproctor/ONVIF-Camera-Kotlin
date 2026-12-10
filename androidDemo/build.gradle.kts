plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.jetbrains.compose)
    alias(libs.plugins.compose.compiler)
}

kotlin {
    jvmToolchain(17)
    dependencies {
        implementation(project(":demo"))
        coreLibraryDesugaring(libs.desugar.jdk.libs)

        implementation(libs.ktor.client.core)
        implementation(libs.ktor.client.auth)
        implementation(libs.ktor.client.logging)

        // Compose dependencies
        implementation(libs.compose.material3)
        implementation(libs.material.icons)

        implementation(libs.lifecycle.viewmodel.compose)

        // Logging
        implementation(libs.napier)

        // Android presentation components
        implementation(libs.androidx.activity.compose)
        implementation(libs.exoplayer)
        implementation(libs.exoplayer.rtsp)
        implementation(libs.media3.ui)
    }
}

android {
    namespace = "com.seanproctor.onvifdemo"
    compileSdk {
        version = release(37) {
            minorApiLevel  = 1
        }
    }
    defaultConfig {
        applicationId = "com.seanproctor.onvifdemo"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
    }
    // The library uses java.time, which is API 26,
    // and the demo runs on 23.
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
    }
}
