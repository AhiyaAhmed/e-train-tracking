plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.gms.google-services")
    id("com.google.devtools.ksp") version "1.9.22-1.0.17"
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

android {
    namespace = "com.etrain.tracking"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.etrain.tracking"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
        buildConfigField("String", "API_BASE", "\"https://etrain-tracking.REPLACE-WITH-DEPLOYED-SUBDOMAIN.workers.dev\"")
        // TODO (build #24 follow-up): the Worker is built but NOT deployed yet
        // — deploying needs a Cloudflare API token with Workers Scripts:Edit
        // (the saved token is Workers-AI-only). After the deploy, replace
        // REPLACE-WITH-DEPLOYED-SUBDOMAIN with the real workers.dev subdomain
        // and rebuild. Do NOT release an APK with this placeholder URL.
    }
    signingConfigs {
        // Stable debug keystore (build #23): Gradle's default debug keystore
        // (~/.android/debug.keystore) is auto-created and WIPED on every VM
        // replacement, so each rebuild signed with a NEW cert and the
        // restricted Android API key blocked the app (v1.12.1 -> v1.14.0).
        // This file lives in the repo; its SHA-1 is on the key allowlist.
        // Standard debug passwords ("android") — a debug key is not secret.
        // NOTE: AGP auto-creates a "debug" signing config, so configure the
        // existing one with getByName — create("debug") fails the build.
        getByName("debug") {
            // Path is relative to android/app/ -> ../../ = project root.
            storeFile = file("../../debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        create("release") {
            val ksPath = System.getenv("KEYSTORE_PATH") ?: "../release.keystore"
            storeFile = file(ksPath)
            storePassword = System.getenv("KEYSTORE_PASSWORD") ?: ""
            keyAlias = System.getenv("KEY_ALIAS") ?: ""
            keyPassword = System.getenv("KEY_PASSWORD") ?: ""
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            applicationIdSuffix = ".debug"
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures { compose = true; buildConfig = true }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.8" }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.02.00")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.7.0")
    implementation("androidx.navigation:navigation-compose:2.7.7")

    // MapLibre — free/open-source, no mandatory paid service
    implementation("org.maplibre.gl:android-sdk:11.1.0")

    // Firebase
    implementation(platform("com.google.firebase:firebase-bom:32.7.2"))
    implementation("com.google.firebase:firebase-auth-ktx")
    implementation("com.google.firebase:firebase-firestore-ktx")
    implementation("com.google.firebase:firebase-messaging-ktx")
    implementation("com.google.firebase:firebase-functions-ktx")

    // Offline
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // NOTE (2026-11-29, crash fix): the GTFS-Realtime adapter + full protobuf
    // runtime were REMOVED. GtfsRtAdapter was dead code (nothing ever called
    // it), but its protobuf-java:3.22.3 forced the FULL com.google.protobuf
    // .Timestamp (extends GeneratedMessage) into the APK while excluding
    // Firebase's protolite-well-known-types (the LITE Timestamp, extends
    // GeneratedMessageLite). Firestore 24.10.1 was compiled against the LITE
    // Timestamp, so ART rejected WriteResponse.mergeCommitTime at verification
    // ("register v1 has type Timestamp but expected GeneratedMessageLite")
    // and the app crashed on launch the moment Firebase initialized. With
    // the full runtime gone, Firebase's own lite runtime + lite well-known
    // types resolve normally — DO NOT re-add protobuf-java or the global
    // protobuf exclusions. If GTFS-RT is ever needed again, it must use a
    // lite-compatible binding or a relocated (shaded) protobuf runtime.
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.7.3")
    implementation("androidx.work:work-runtime-ktx:2.9.0")

    // Android 12 SplashScreen API (build #24): system splash at launch
    implementation("androidx.core:core-splashscreen:1.0.1")

    // Coil — image loading (Lost & Found item photos, when a photoUrl exists)
    implementation("io.coil-kt:coil-compose:2.6.0")

    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.0.4")
}
