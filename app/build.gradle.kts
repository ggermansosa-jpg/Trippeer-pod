plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "ar.nuezco.tripper.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "ar.nuezco.tripper"
        minSdk = 26
        targetSdk = 35
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionName = "0.1.${System.getenv("GITHUB_RUN_NUMBER") ?: "0"}"
    }

    signingConfigs {
        // Throwaway key committed on purpose: this app is only sideloaded, and a fixed key lets every CI build
        // install over the previous one (keeping settings and the pod pairing). Never use it for a Play Store app.
        create("sideload") {
            storeFile = file("tripper-sideload.keystore")
            storePassword = "tripperplus"
            keyAlias = "tripper"
            keyPassword = "tripperplus"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("sideload")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation(project(":protocol"))
    implementation("androidx.core:core:1.13.1")
    // On-device text recognition to read the odometer from a photo (no account needed).
    // Uses the model from Google Play services (downloaded on first use) to keep the APK small.
    implementation("com.google.android.gms:play-services-mlkit-text-recognition:19.0.1")
}
