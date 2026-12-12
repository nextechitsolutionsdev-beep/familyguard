plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.familyguard.child"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.familyguard.child"
        minSdk = 26
        // TODO(P5): raise to the target SDK Google Play requires at submission time.
        targetSdk = 35
        // Every build gets a higher versionCode (minutes since 2026-01-01), so a new APK always installs
        // as an UPDATE over the previous one. Some phones (e.g. Samsung) refuse same-version reinstalls.
        versionCode = ((System.currentTimeMillis() / 60_000L) - 29_455_200L).toInt().coerceAtLeast(2)
        versionName = "0.11.0"
        // Only ship our languages (drops ~80 unused library translations). Add new languages here.
        resourceConfigurations += listOf("en", "ar")
        // The FamilyGuard server this app talks to by default (parent mode + child pairing).
        buildConfigField("String", "DEFAULT_SERVER_URL", "\"https://guard.nextechitsolutions.com\"")
    }

    signingConfigs {
        // Shared TEST key (Android's standard debug key, password "android"), kept in the repo so every
        // teammate's test APK installs as an update over the others. NEVER use it for Google Play:
        // the release key must be created separately and kept secret (see HANDOVER.md).
        getByName("debug") {
            storeFile = rootProject.file("keys/team-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            // Test builds talk to the local server over plain HTTP on the home Wi-Fi.
            manifestPlaceholders["cleartext"] = "true"
            applicationIdSuffix = ""
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            // Routers only speak plain HTTP on the home network. Cleartext is allowed by the platform, but the
            // app enforces it in code: the server URL is HTTPS, and OkRouterSession accepts only private LAN addresses.
            manifestPlaceholders["cleartext"] = "true"
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    androidResources { generateLocaleConfig = true }
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Google code scanner: scans QR codes WITHOUT the camera permission (Google Play services UI).
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    // Google sign-in for parent mode (Credential Manager; Google blocks its web sign-in inside WebViews).
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")

    testImplementation("junit:junit:4.13.2")
}
