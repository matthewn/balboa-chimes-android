plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "net.mahnamahna.balboachimes"
    compileSdk = 34

    defaultConfig {
        applicationId = "net.mahnamahna.balboachimes"
        minSdk = 24          // Android 7.0; covers ~98% of devices
        targetSdk = 34
        versionCode = 4
        versionName = "1.3"
    }

    signingConfigs {
        create("release") {
            storeFile = file(project.property("BALBOA_STORE_FILE") as String)
            storePassword = project.property("BALBOA_STORE_PASSWORD") as String
            keyAlias = project.property("BALBOA_KEY_ALIAS") as String
            keyPassword = project.property("BALBOA_KEY_PASSWORD") as String
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            // Distinct package so the debug build installs side-by-side with
            // the signed release build (different signing keys otherwise
            // block an in-place update). Independent settings/permissions.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("com.alexvasilkov:gesture-views:2.8.3")
}
