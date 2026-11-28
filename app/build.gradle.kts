plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "de.smartandroid.tabulator"
    compileSdk = 35

    defaultConfig {
        applicationId = "de.smartandroid.tabulator"
        minSdk = 26          // Android 8.0 – deckt praktisch alle Android-TV-Geräte ab
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    buildFeatures { compose = true }

    packaging {
        resources {
            // BouncyCastle-Jars bringen doppelte Metadaten mit
            excludes += setOf(
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                "META-INF/BCKEY.DSA",
                "META-INF/BCKEY.SF",
            )
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.savedstate:savedstate-ktx:1.2.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Eigene ADB-Verbindung (Wireless Debugging / ADB über Netzwerk)
    implementation("com.github.MuntashirAkon:libadb-android:3.1.1")
    // TLS 1.3 für Kopplung über Wireless Debugging (wird von libadb automatisch erkannt)
    implementation("org.conscrypt:conscrypt-android:2.5.3")
    // Selbstsigniertes Zertifikat für die ADB-Identität der App
    implementation("org.bouncycastle:bcpkix-jdk15to18:1.81")
}
