import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) {
        keystorePropsFile.inputStream().use { load(it) }
    }
}

android {
    namespace = "com.neonboox.ink"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.neonboox.ink"
        minSdk = 26
        targetSdk = 34
        versionCode = 9
        versionName = "0.1.2"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        if (keystorePropsFile.exists()) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (keystorePropsFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
            // The ONYX pen AAR ships consumer rules with -dontshrink and blanket keeps, which switch R8
            // shrinking off for the whole app. Ignore them; proguard-rules.pro carries what the SDK needs.
            optimization { keepRules { ignoreFrom("com.onyx.android.sdk:onyxsdk-pen") } }
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        // Release-grade code (R8, not debuggable) that installs beside the real app as com.neonboox.ink.perf,
        // signed with the debug key. Use it for pen-latency checks so they never touch the real notebooks.
        create("perf") {
            initWith(getByName("release"))
            applicationIdSuffix = ".perf"
            versionNameSuffix = "-perf"
            signingConfig = signingConfigs.getByName("debug")
            isProfileable = true
            matchingFallbacks += "release"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    // Room writes each schema version to app/schemas (tracked in git), so every future database change
    // can be checked against the version installed on the tablet; notebooks are upgraded in place.
    ksp {
        arg("room.schemaLocation", "$projectDir/schemas")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/org/joda/time/tz/data/**"
            excludes += "/org/apache/commons/codec/language/bm/**"
        }
        jniLibs {
            pickFirsts += "lib/**/libc++_shared.so"
        }
    }
}

dependencies {
    // ONYX BOOX Official Pen & Device SDKs (isolated behind com.neonboox.ink.epd adapters)
    implementation("com.onyx.android.sdk:onyxsdk-pen:1.4.11") {
        exclude(group = "com.android.support")
    }
    // onyxsdk-base (pulled in by the pen SDK) resolves this to 1.2.30, which is what ships.
    implementation("com.onyx.android.sdk:onyxsdk-device:1.2.30") {
        exclude(group = "com.android.support")
    }
    // Android blocks the reflection the ONYX SDK uses to reach the BOOX firmware (android.onyx.*).
    // Without this exemption library the SDK silently does nothing: no hardware ink, no refresh modes.
    // ONYX's own pen demo ships the same library. Used only in BooxEpdController.unlockOnyxFramework().
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:4.3")

    // Google ML Kit Digital Ink Recognition (on-device stroke recognition + offline models)
    implementation("com.google.mlkit:digital-ink-recognition:19.0.0")

    // Jetpack Compose (minimal paper chrome; drawing stays on native SurfaceInkView)
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")

    // Durable local persistence: Room + SQLite
    val roomVersion = "2.6.1"
    implementation("androidx.room:room-runtime:$roomVersion")
    implementation("androidx.room:room-ktx:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")

    // Keep cached WorkManager 2.9.1 to satisfy transitive AAR metadata cleanly
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    // Networking & SSE streaming to AI providers and the Mac gateway
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:okhttp-sse:4.12.0")

    // Coroutines & AndroidX Core / Security
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    // Unit tests (org.json is built into Android SDK; only needed on JVM test classpath)
    testImplementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
