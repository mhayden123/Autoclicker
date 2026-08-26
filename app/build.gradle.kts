plugins {
    alias(libs.plugins.android.application)
    // No kotlin-android plugin: AGP 9 has built-in Kotlin and applying it fails.
    alias(libs.plugins.compose.compiler)
}

// Release signing activates only when a keystore is actually present, so a
// plain `assembleRelease` still works on a machine without secrets.
val releaseKeystore = rootProject.file("release-keystore.jks")

android {
    namespace = "dev.mhayden.autoclicker"
    compileSdk = 37

    defaultConfig {
        applicationId = "dev.mhayden.autoclicker"
        minSdk = 30
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
    }

    signingConfigs {
        if (releaseKeystore.exists()) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = providers.environmentVariable("KEYSTORE_PASSWORD").orNull
                keyAlias = providers.environmentVariable("KEY_ALIAS").orNull
                keyPassword = providers.environmentVariable("KEY_PASSWORD").orNull
            }
        }
    }

    buildTypes {
        release {
            // R8 is deliberately off: this is a personal sideload build, and the
            // only thing shrinking would buy is a smaller APK in exchange for
            // serialization keep-rules that are easy to get subtly wrong.
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)

    val composeBom = platform(libs.compose.bom)
    implementation(composeBom)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
}
