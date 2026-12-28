plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    // CHANGED: was "com.trasbd.qardioble". The package that generated classes (R, BuildConfig) go
    // in, so it has to match the package at the top of the Kotlin files.
    namespace = "com.trasbd.qardiobridge"
    // CHANGED: was 36. The Android version the code is built against; same as trasbd-lib.
    compileSdk = 37

    defaultConfig {
        // CHANGED: was "com.trasbd.qardioble". This is how Android tells apps apart, so a phone treats
        // QardioBridge as a new app: it installs beside QardioBLE and asks for permissions again.
        applicationId = "com.trasbd.qardiobridge"
        // CHANGED: was 26 (Android 8). trasbd-lib needs 34, so the app now needs Android 14 or newer.
        minSdk = 34
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11)
        }
    }

    buildFeatures {
        compose = true
        // CHANGED: removed "buildConfig = true". Its only use was showing the raw bytes in debug
        // builds, and those are now always in the console.
    }
}

dependencies {

    // NEW: the shared code. "project" means a module in this build, not a download.
    implementation(project(":trasbd-lib"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    // CHANGED: the libs names below that have "compose" or "v120alpha02" in them were renamed in
    // gradle/libs.versions.toml. They are the same libraries as before.
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.connect.client.v120alpha02)
    testImplementation(libs.junit)
    testImplementation(libs.json) // NEW: lets the tests read JSON. It is not part of the app.
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

}
