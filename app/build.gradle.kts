import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.example.studentplanner"
    buildToolsVersion = "36.0.0"
    compileSdk {
        version = release(36) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "io.github.shritej.studentplanner"
        minSdk = 26
        targetSdk = 36
        // The on-device model library only exists for 64-bit ARM phones, so skip the rest.
        ndk { abiFilters += "arm64-v8a" }
        versionCode = 3
        versionName = "1.0.2"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    // Release signing: keystore.properties is kept out of git; without it the release build is simply unsigned.
    val keys = Properties().also { p -> rootProject.file("keystore.properties").takeIf { it.exists() }?.reader()?.use { p.load(it) } }
    signingConfigs {
        if (!keys.isEmpty) create("release") {
            storeFile = file(keys.getProperty("storeFile")); storePassword = keys.getProperty("storePassword")
            keyAlias = keys.getProperty("keyAlias"); keyPassword = keys.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }
    buildFeatures { compose = true }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.03.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    // Reads text from pictures on the phone (bundled model, works offline).
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // Runs a downloaded language model on the phone (optional, Settings > AI > On this phone).
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.21.0")

    testImplementation("junit:junit:4.13.2")
}
