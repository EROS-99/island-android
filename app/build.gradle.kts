plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.henoc.island"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.henoc.island"
        minSdk = 29
        targetSdk = 35
        versionCode = 11
        versionName = "2.0"
    }
    // Clé de signature permanente (ne JAMAIS la perdre : sans elle, plus de mises à jour possibles)
    val ks = rootProject.file("keystore/island.jks")
    signingConfigs {
        create("island") {
            storeFile = ks
            storePassword = System.getenv("ISLAND_KS_PASS") ?: "android"
            keyAlias = System.getenv("ISLAND_KEY_ALIAS") ?: "androiddebugkey"
            keyPassword = System.getenv("ISLAND_KEY_PASS") ?: "android"
        }
    }
    buildTypes {
        debug {
            if (ks.exists()) signingConfig = signingConfigs.getByName("island")
        }
        release {
            isMinifyEnabled = false
            signingConfig = if (ks.exists()) signingConfigs.getByName("island") else signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
