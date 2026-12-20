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
        versionCode = 1
        versionName = "0.8.1"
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
