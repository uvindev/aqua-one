plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.iamuvin.copilot"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.iamuvin.copilot"
        minSdk = 26
        targetSdk = 34
        versionCode = 44
        versionName = "1.1.6"
        // The start of the build day (UTC): a wall clock before it is wrong (RTC lost), so trips wait for a fix or network time.
        // Maps SDK key (1.0 live map): SDK-only, restricted to our packages + release SHA-1; from ~/.gradle/gradle.properties,
        // never the repo. Empty when missing: the app builds and the map stays blank.
        val mapsKey = providers.gradleProperty("MAPS_SDK_KEY").getOrElse("")
        manifestPlaceholders["mapsKey"] = mapsKey
        // Only whether a key is there, never the key: verify.sh allows it in the manifest and nowhere else in the APK.
        buildConfigField("boolean", "HAS_MAPS_KEY", (mapsKey.isNotBlank()).toString())
        buildConfigField("long", "BUILD_TIME", "${System.currentTimeMillis() / 86_400_000L * 86_400_000L}L")
    }

    // Release key lives outside the repo: ~/.gradle/gradle.properties holds AQUA_STORE_FILE etc.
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
        // Native code (Vosk, JNA): the player is 32-bit (armeabi-v7a, HARDWARE.md); debug adds arm64 for the emulator.
        debug { ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") } }
        release {
            ndk { abiFilters += "armeabi-v7a" }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (store != null) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { buildConfig = true }
    androidResources { noCompress += "webp" }
    // Security release gate (0.8.2): these lint checks fail the build instead of warning.
    lint {
        error += setOf("ExportedService", "SetJavaScriptEnabled", "TrustAllX509TrustManager",
            "BadHostnameVerifier", "HardcodedDebugMode", "UnsafeProtectedBroadcastReceiver")
    }
}

dependencies {
    // Offline speech (tasks/lessons.md, 2026-12-01): Google's recognizer is disabled below Android 12 on the player.
    implementation("com.alphacephei:vosk-android:0.3.75")
    implementation("com.google.android.gms:play-services-maps:20.1.0") // the live map (lessons.md 2026-12-22: free, AndroidX comes with it)
    testImplementation("junit:junit:4.13.2") // JVM tests only; nothing ships in the APK
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}
