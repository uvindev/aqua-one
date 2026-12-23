plugins {
    id("com.android.application")
}

android {
    namespace = "com.iamuvin.copilot.link"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.iamuvin.copilot.link"
        minSdk = 34
        targetSdk = 37
        versionCode = 11
        versionName = "1.0.3"
        // Maps SDK key (1.0 Map tab), as the car's: SDK-only, restricted to our packages + release SHA-1; from
        // ~/.gradle/gradle.properties, never the repo. Empty when missing: the app builds and the Map tab says so.
        manifestPlaceholders["mapsKey"] = providers.gradleProperty("MAPS_SDK_KEY").getOrElse("")
    }

    // The car's release key, so the Maps key's Android restriction (package + SHA-1) holds for both apps (docs/LINK.md).
    // It lives outside the repo: ~/.gradle/gradle.properties holds AQUA_STORE_FILE etc. Missing: release builds unsigned.
    val store = providers.gradleProperty("AQUA_STORE_FILE").orNull
    signingConfigs {
        if (store != null) create("release") {
            storeFile = file(store)
            storePassword = providers.gradleProperty("AQUA_STORE_PASSWORD").get()
            keyAlias = providers.gradleProperty("AQUA_KEY_ALIAS").get()
            keyPassword = providers.gradleProperty("AQUA_KEY_PASSWORD").get()
        }
    }
    buildTypes {
        // The Pixel 8a only: Play services' native code for one ABI keeps the APK small. Never installed on ChromeOS.
        // ".debug" so the Guardian Eye test build (src/debug: the speed override) installs beside the release, keys kept.
        // The Maps key is restricted to the release package, so the debug build's Map tab stays blank.
        debug {
            applicationIdSuffix = ".debug"
            //noinspection ChromeOsAbiSupport
            ndk { abiFilters += "arm64-v8a" }
        }
        release {
            //noinspection ChromeOsAbiSupport
            ndk { abiFilters += "arm64-v8a" }
            // As in the car app. Our own code needs no rules (no reflection); MediaPipe does (proguard-rules.pro, 0.10).
            // Keep build/outputs/mapping/release/mapping.txt with each release APK to read its stack traces.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (store != null) signingConfig = signingConfigs.getByName("release")
        }
    }
    // YAMNet and EfficientDet-Lite0 are memory-mapped from the APK by MediaPipe: stored, never deflated.
    androidResources { noCompress += "tflite" }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Security release gate (0.8.2): these lint checks fail the build instead of warning.
    lint {
        error += setOf("ExportedService", "SetJavaScriptEnabled", "TrustAllX509TrustManager",
            "BadHostnameVerifier", "HardcodedDebugMode", "UnsafeProtectedBroadcastReceiver")
    }
}

dependencies {
    implementation("com.google.android.gms:play-services-maps:20.1.0") // the Map tab (lessons.md 2026-12-22: free, AndroidX comes with it)
    // 0.10 Pixel full power (tasks/todo.md › 0.9 → 0.11: the Link app may use these; the car app stays platform-only).
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation("androidx.camera:camera-view:1.7.0") // the parked Camera check's PreviewView
    implementation("com.google.mlkit:face-detection:16.1.7") // Guardian Eye, bundled model: no Play download
    implementation("com.google.mlkit:text-recognition:16.0.1") // Pixel Vision speed signs
    implementation("com.google.mediapipe:tasks-audio:1.5.0") // Siren Alert with the bundled assets/yamnet.tflite
    implementation("com.google.mediapipe:tasks-vision:1.5.0") // Pixel Vision objects: assets/efficientdet_lite0.tflite (int8)
    testImplementation("junit:junit:4.13.2") // JVM tests only; nothing ships in the APK
}
