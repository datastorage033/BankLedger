plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val dynamicVersionCode = (project.findProperty("appVersionCode") as String?)?.toIntOrNull() ?: 101

android {
    namespace = "com.personal.bankledger"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.personal.bankledger"
        minSdk = 26
        targetSdk = 34
        versionCode = dynamicVersionCode
        versionName = "2.1"
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        create("persistent") {
            val ks = file("release.jks")
            if (ks.exists()) {
                storeFile = ks
                storePassword = System.getenv("KEYSTORE_PASS") ?: "bankledger2026"
                keyAlias = "bankledger"
                keyPassword = System.getenv("KEYSTORE_PASS") ?: "bankledger2026"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            val ks = file("release.jks")
            if (ks.exists()) {
                signingConfig = signingConfigs.getByName("persistent")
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
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.work:work-runtime-ktx:2.9.0")
}
