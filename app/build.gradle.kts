plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.annguyen.staff"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.annguyen.staff"
        minSdk = 26
        targetSdk = 34
        versionCode = 960
        versionName = "9.6.0"
    }

    signingConfigs {
        create("release") {
            storeFile = file("../keystore/annguyen_staff_release.jks")
            storePassword = System.getenv("STAFF_KEYSTORE_PASS") ?: "AnNguyenStaff@2026"
            keyAlias = System.getenv("STAFF_KEY_ALIAS") ?: "annguyen_staff_key"
            keyPassword = System.getenv("STAFF_KEY_PASS") ?: "AnNguyenStaff@2026"
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs = freeCompilerArgs + listOf("-opt-in=androidx.camera.core.ExperimentalGetImage")
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.annotation:annotation-experimental:1.4.0")
    implementation("androidx.concurrent:concurrent-futures:1.1.0")

    val cameraxVersion = "1.3.3"
    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")
    implementation("com.google.mlkit:barcode-scanning:17.2.0")
}
