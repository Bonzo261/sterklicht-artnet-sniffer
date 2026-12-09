plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "nl.sterklicht.sniffer"
    compileSdk = 35

    defaultConfig {
        applicationId = "nl.sterklicht.sniffer"
        minSdk = 26
        targetSdk = 35
        // Op GitHub Actions telt de versiecode op met elke run, zodat een nieuwe APK
        // over de oude heen installeert.
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "1.0." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
    }

    // Vaste sleutel in de repository: elke build is met dezelfde sleutel ondertekend,
    // dus updates installeren zonder eerst de-installeren. Alleen bedoeld voor deze testapp.
    signingConfigs {
        create("vast") {
            storeFile = file("sterklicht-sniffer.keystore")
            storePassword = "sterklicht"
            keyAlias = "monitor"
            keyPassword = "sterklicht"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("vast")
        }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("vast")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
