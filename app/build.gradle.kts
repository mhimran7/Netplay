plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Cloud login/backup is optional at build time: the
// google-services plugin applies only when google-services.json
// is present (build.yml copies it from the repo root). Without
// it the app builds and runs offline with a "cloud not set up
// yet" login screen. See FIREBASE-SETUP.md.
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}

android {
    namespace = "com.wistream.app"
    // Play requires targetSdk 36 (Android 16) for new
    // apps in 2026; compileSdk matches (same AGP as
    // HisabNest, which already builds at 36 in CI).
    compileSdk = 36
    ndkVersion = "27.1.12297006"

    defaultConfig {
        applicationId = "com.wistream.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 153
        versionName = "1.0.7"
        // App UI is English only; strip library locales
        // (Firebase/Media3/Compose translations) from APK/AAB.
        resConfigs("en")
        vectorDrawables {
            useSupportLibrary = true
        }
        // Minimal FFmpeg legacy decoder is built for ARM only
        // (every phone); keeps the app small.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
        externalNativeBuild {
            cmake {
                arguments += "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // Play release signing: build.yml decodes the
    // KEYSTORE_BASE64 secret to a file and exports these
    // env vars. Until the secrets exist, release falls
    // back to the fixed debug key so test installs keep
    // working (install-over, data kept).
    val releaseKeystore = System.getenv(
        "WISTREAM_RELEASE_KEYSTORE"
    )?.takeIf { it.isNotBlank() }?.let { file(it) }
        ?.takeIf { it.exists() }

    signingConfigs {
        // Fixed DEBUG-ONLY signing key (debug.p12, password
        // "android", alias "androiddebugkey") committed with
        // the project so every GitHub test build has the SAME
        // signature: install-over works and the scanned
        // library is never wiped by an uninstall. This key is
        // public by design and must NEVER be used for Play
        // release; before Play, replace with a private upload
        // keystore + GitHub secrets (like MHUSIQ/HisabNest).
        getByName("debug") {
            storeFile = rootProject.file("debug.p12")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
            storeType = "PKCS12"
        }
        if (releaseKeystore != null) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = System.getenv(
                    "WISTREAM_KEYSTORE_PASSWORD"
                )
                keyAlias = System.getenv("WISTREAM_KEY_ALIAS")
                keyPassword = System.getenv(
                    "WISTREAM_KEY_PASSWORD"
                )
            }
        }
    }

    buildTypes {
        release {
            // Size (v0.7.111): R8 minify + resource shrink.
            // Keep rules in proguard-rules.pro (JNI, persisted
            // enum names). Signed with the private upload
            // key from GitHub secrets when present; until
            // then the fixed debug key, so the smaller
            // release APK installs over test builds.
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName(
                if (releaseKeystore != null) "release"
                else "debug"
            )
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/*.version"
            excludes += "/META-INF/*.kotlin_module"
            excludes += "/META-INF/LICENSE*"
            excludes += "/META-INF/NOTICE*"
            excludes += "/META-INF/DEPENDENCIES"
            excludes += "/META-INF/*.SF"
            excludes += "/META-INF/*.DSA"
            excludes += "/META-INF/*.RSA"
        }
    }

    lint {
        abortOnError = false
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.material3)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.media3.datasource)
    // Network streams: HLS/DASH/RTSP playback (hardware
    // first; minimal bundled FFmpeg only for legacy codecs).
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.exoplayer.dash)
    implementation(libs.media3.exoplayer.rtsp)
    implementation(libs.commons.net)

    // Cloud login + backup (optional until google-services.json
    // is added; see FIREBASE-SETUP.md).
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services)
    implementation(libs.googleid)

    testImplementation(libs.junit)
}
