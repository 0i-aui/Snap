plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Primary release/debug target is arm64-v8a. Set -Ppulsemedia.allAbis=true to include
// armeabi-v7a and x86_64 once corresponding Rust/FFmpeg .so binaries are built.
val includeAllAbis = providers.gradleProperty("pulsemedia.allAbis").orNull == "true"
val targetAbis = if (includeAllAbis) {
    listOf("arm64-v8a", "armeabi-v7a", "x86_64")
} else {
    listOf("arm64-v8a")
}

// Optional release signing loaded strictly from environment variables (never hardcode secrets).
val releaseStoreFile = System.getenv("PULSEMEDIA_KEYSTORE_PATH")
val releaseStorePassword = System.getenv("PULSEMEDIA_KEYSTORE_PASSWORD")
val releaseKeyAlias = System.getenv("PULSEMEDIA_KEY_ALIAS")
val releaseKeyPassword = System.getenv("PULSEMEDIA_KEY_PASSWORD")
val hasReleaseSigning = !releaseStoreFile.isNullOrBlank() &&
    !releaseStorePassword.isNullOrBlank() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrBlank()

// Optional prebuilt FFmpeg directory (produced by scripts/build-ffmpeg-android.sh).
val ffmpegBuildRoot = file("../ffmpeg-build")

android {
    namespace = "com.aistudio.pulsemedia.rust"
    compileSdk = 35
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "com.aistudio.pulsemedia.rust"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"

        ndk {
            abiFilters.addAll(targetAbis)
        }

        val enableMp3Lame = if (
            providers.gradleProperty("pulsemedia.enableMp3Lame").orNull == "true" ||
            System.getenv("ENABLE_MP3LAME") == "1"
        ) "1" else "0"

        externalNativeBuild {
            cmake {
                arguments(
                    "-DANDROID_STL=c++_shared",
                    "-DPULSEMEDIA_FFMPEG_ROOT=${ffmpegBuildRoot.absolutePath}",
                    "-DPULSEMEDIA_ENABLE_MP3LAME=$enableMp3Lame"
                )
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    sourceSets {
        getByName("main") {
            jniLibs.srcDirs("src/main/jniLibs")
        }
    }

    packaging {
        jniLibs {
            // Keep .so uncompressed and 16 KB page-aligned for Android 15+ compliance.
            useLegacyPackaging = false
            pickFirsts.add("lib/**/libc++_shared.so")
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.media:media:1.7.0")
    implementation("androidx.annotation:annotation:1.9.1")
}
