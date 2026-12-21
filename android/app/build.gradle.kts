plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "app.attune"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.attune"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"

        // MediaPipe Tasks Audio ships its native library for arm64 only.
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    androidResources {
        // MediaPipe memory-maps the model; it must stay uncompressed inside the APK.
        noCompress += "tflite"
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// libsodium for JVM unit tests. lazysodium-android and the JNA aar only carry Android native
// libraries, so unit tests swap them for lazysodium-java (same com.goterl.lazysodium API) and the
// desktop JNA jar.
val jvmSodium: Configuration by configurations.creating

configurations.matching { it.name.contains("UnitTest") }.configureEach {
    exclude(group = "com.goterl", module = "lazysodium-android")
    exclude(group = "net.java.dev.jna", module = "jna")
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.09.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.work:work-runtime-ktx:2.10.5")

    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    implementation("com.goterl:lazysodium-android:5.2.0@aar")
    implementation("net.java.dev.jna:jna:5.17.0@aar")

    implementation("com.google.mediapipe:tasks-audio:0.10.26")

    jvmSodium("com.goterl:lazysodium-java:5.2.0")
    testCompileOnly(files(jvmSodium))
    testRuntimeOnly(files(jvmSodium))
    testImplementation("junit:junit:4.13.2")
}


