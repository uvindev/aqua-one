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
        versionCode = 6
        versionName = "0.4.0"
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
        release {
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
    buildFeatures { buildConfig = true }
    androidResources { noCompress += "webp" }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}
