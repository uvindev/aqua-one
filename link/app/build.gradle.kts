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
        versionCode = 6
        versionName = "0.9.2"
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
        release {
            // As in the car app. No app rules: no reflection, and the manifest's components are kept by AAPT2's rules.
            // Keep build/outputs/mapping/release/mapping.txt with each release APK to read its stack traces.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            if (store != null) signingConfig = signingConfigs.getByName("release")
        }
    }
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
    testImplementation("junit:junit:4.13.2") // JVM tests only; nothing ships in the APK
}
