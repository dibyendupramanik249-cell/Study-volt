plugins {
    id("com.android.application")
    alias(libs.plugins.kotlin.compose)
}

val hasGoogleServicesJson = listOf(
    "google-services.json",
    "src/debug/google-services.json",
    "src/release/google-services.json"
).any { file(it).exists() }

if (hasGoogleServicesJson) {
    apply(plugin = "com.google.gms.google-services")
} else {
    logger.warn("google-services.json not found; skipping com.google.gms.google-services plugin.")
}

android {
    namespace = "com.example"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.aistudio.pulsehorizon.a8k9m2"
        minSdk = 26
        targetSdk = 37
        versionCode = 8
        versionName = "7.1"
    }

    // Release signing is applied ONLY when CI provides the keystore.
    // With no keystore the release output stays unsigned.
    val releaseStorePath: String? = System.getenv("RELEASE_STORE_FILE")
    val haveReleaseKey = releaseStorePath != null && file(releaseStorePath).exists()

    signingConfigs {
        create("debugConfig") {
            storeFile = file("${rootDir}/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (haveReleaseKey) {
            create("release") {
                storeFile = file(releaseStorePath!!)
                storePassword = System.getenv("RELEASE_STORE_PASSWORD")
                keyAlias = System.getenv("RELEASE_KEY_ALIAS")
                keyPassword = System.getenv("RELEASE_KEY_PASSWORD")
            }
        }
    }

    androidResources {
        // Keep only English resources. AppCompat otherwise ships ~80 unused
        // translations, which is a large part of the APK.
        localeFilters += listOf("en")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (haveReleaseKey) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            isDebuggable = true
            // R8 + resource shrinking on debug too. Without this the CI debug APK
            // ships all of gRPC/protobuf/Firebase AI unshrunk (~8 MB); with it ~3 MB.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("debugConfig")
        }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.biometric:biometric:1.1.0")
    // v33: document-start script registration (blob-revocation race fix)
    implementation("androidx.webkit:webkit:1.11.0")
    // v160: the QR scanner now calls Android's own camera (camera2, part of
    // the OS - zero bytes in the APK) and decodes with zxing:core, a single
    // pure-Java library of about 594 KB. No CameraX, no bundled ML Kit model,
    // no Play Services. Under 1 MB instead of about 11 MB.
    // v163: the tested camera library instead of my own camera2 code.
    // 149 KB, and it brings a preview that handles rotation, aspect, focus and
    // torch - plus getTransformedResultPoints(), which maps corner points into
    // view coordinates for us. zxing:core comes with it.
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.ai)
    // ParthaModelManager.kt reads model names from Firebase Remote Config.
    implementation("com.google.firebase:firebase-config")
    implementation(libs.firebase.firestore)
    implementation(libs.firebase.auth)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services)
    implementation(libs.googleid)
    implementation(libs.firebase.appcheck.recaptcha)
    implementation(libs.firebase.appcheck.debug)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.lottie)
    // Pulse Beam (Compose + CameraX + DataStore + Lifecycle)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    testImplementation(libs.junit)
}
