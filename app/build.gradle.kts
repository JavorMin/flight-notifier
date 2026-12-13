import java.util.Properties

plugins {
    id("com.android.application") version "9.4.1"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.20"
}

// The release key stays out of the repository. Without it, assembleRelease gives an unsigned APK.
val signing = File(System.getProperty("user.home"), ".flight-notifier/signing.properties").takeIf { it.exists() }
    ?.let { f -> Properties().apply { f.inputStream().use(::load) } to f.parentFile }

android {
    namespace = "app.flightnotifier"
    compileSdk = 37
    defaultConfig {
        applicationId = "io.github.javormin.flightnotifier"
        minSdk = 23
        targetSdk = 37
        versionCode = 2
        versionName = "0.2"
    }
    signing?.let { (key, folder) ->
        signingConfigs.create("release") {
            storeFile = File(folder, key.getProperty("storeFile"))
            storePassword = key.getProperty("password")
            keyAlias = key.getProperty("alias")
            keyPassword = key.getProperty("password")
        }
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("release")
    }
    dependenciesInfo {
        includeInApk = false  // encrypted for Google Play only; F-Droid does not accept it
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core:1.19.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")  // Android's org.json is a stub in unit tests; the replay reads JSON
}
