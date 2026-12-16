import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.zeng133.piliplus.nativeapp"
    compileSdk = 36
    ndkVersion = "27.0.12077973"

    defaultConfig {
        applicationId = "com.zeng133.piliplus.nativeapp"
        minSdk = 24
        targetSdk = 28
        versionCode = 1
        versionName = "0.1.0"
        vectorDrawables.useSupportLibrary = true
        ndk {
            abiFilters.clear()
            abiFilters.add("armeabi-v7a")
        }
    }

    // Match the original PiliPlus APK packaging: compress native libraries in the APK.
    packagingOptions.jniLibs.useLegacyPackaging = true

    lint {
        // Keep targetSdk 28 intentionally for legacy Android behavior compatibility.
        // This application is not distributed through Google Play.
        disable += "ExpiredTargetSdkVersion"
    }

    buildTypes {
        release {
            // Release Flutter AAR uses AOT and a stripped Flutter engine.
            // R8 and resource shrinking remove unused host-side code/resources.
            isMinifyEnabled = true
            isShrinkResources = true

            // Test builds need to be installable without a private keystore.
            // Replace with a private signing config before public distribution.
            signingConfig = signingConfigs.getByName("debug")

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
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.viewpager2:viewpager2:1.1.0")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("androidx.fragment:fragment-ktx:1.8.6")
    debugImplementation("com.zeng133.piliplus_player:flutter_debug:1.0")
    releaseImplementation("com.zeng133.piliplus_player:flutter_release:1.0")
}
