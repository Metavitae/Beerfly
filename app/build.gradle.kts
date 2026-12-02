plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.metavitae.beerfly"
    compileSdk = 34
    defaultConfig {
        // Beerfly Lab 0.2: one phone (the 8T), one player, ten rounds (fewer, faster, a new wing type each round).
        applicationId = "com.metavitae.beerfly"
        minSdk = 29
        targetSdk = 34
        versionCode = 10
        versionName = "0.5.0"
    }
    // Test-only key (not a release key) kept in the repo so every CI build installs over the last one.
    signingConfigs {
        getByName("debug") {
            storeFile = file("beerfly-debug.jks")
            storePassword = "android"
            keyAlias = "beerfly"
            keyPassword = "android"
        }
    }
    buildTypes { getByName("debug") { signingConfig = signingConfigs.getByName("debug") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("com.google.ar:core:1.44.0")
    implementation("androidx.activity:activity-ktx:1.9.0")
}
