plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "krd.kurdishai"
    compileSdk = 35

    defaultConfig {
        applicationId = "krd.kurdishai"
        minSdk = 26
        targetSdk = 35
        versionCode = 5
        versionName = "6.0"
        // the Kurdish voice runs on phone processors only (keeps the app smaller)
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

// One library: ONNX Runtime (Microsoft, MIT licence), to run the Kurdish voice models on the phone.
// Everything else is the Android platform and the Kotlin standard library.
dependencies {
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.27.0")
}
