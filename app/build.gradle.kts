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
        versionCode = 7
        versionName = "0.5.0"
        // Maps key lives outside the repo (~/.gradle/gradle.properties MAPS_API_KEY). Missing: builds anyway, map hidden.
        val mapsKey = providers.gradleProperty("MAPS_API_KEY").orNull.orEmpty()
        manifestPlaceholders["MAPS_API_KEY"] = mapsKey
        buildConfigField("boolean", "MAPS", mapsKey.isNotEmpty().toString())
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

dependencies {
    implementation("com.google.android.gms:play-services-maps:20.1.0") // the only library: tasks/lessons.md
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}
