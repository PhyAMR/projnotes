plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "org.phuniverse.projnotes.boox"
    compileSdk = 35

    defaultConfig {
        applicationId = "org.phuniverse.projnotes.boox"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
        ndk { abiFilters += listOf("arm64-v8a") }   // the Boox (Snapdragon 636)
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
    kotlinOptions {
        jvmTarget = "17"
    }
    packaging {
        jniLibs {
            pickFirsts += setOf("**/libc++_shared.so")
        }
    }
}

dependencies {
    // PDF rendering, outline, links and text (Pdfium, Apache-2.0)
    implementation("io.legere:pdfiumandroid:1.0.32")
    // Onyx pen SDK: fast ink on Boox screens (see android/README in the repo's README).
    // transitive = false: onyxsdk-base's POM names artifacts no public repository has.
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:4.3")
    implementation("com.onyx.android.sdk:onyxsdk-pen:1.4.12") { isTransitive = false }
    implementation("com.onyx.android.sdk:onyxsdk-base:1.7.7") { isTransitive = false }
    implementation("com.onyx.android.sdk:onyxsdk-device:1.2.31") { isTransitive = false }
    implementation("io.reactivex.rxjava2:rxjava:2.2.21")
    implementation("io.reactivex.rxjava2:rxandroid:2.1.1")
}
