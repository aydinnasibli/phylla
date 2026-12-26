plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// CI sets BUILD_NUMBER to the GitHub Actions run number: it is the update
// number the app compares with the latest GitHub release.
val buildNumber = (System.getenv("BUILD_NUMBER") ?: "0").toInt()

android {
    namespace = "com.aydinnasibli.phylla"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.aydinnasibli.phylla"
        minSdk = 26
        targetSdk = 36
        versionCode = maxOf(1, buildNumber)
        versionName = if (buildNumber > 0) "1.0.$buildNumber" else "1.0.0"
        buildConfigField("int", "BUILD_NUMBER", buildNumber.toString())
        buildConfigField("String", "UPDATE_REPO", "\"aydinnasibli/phylla\"")
    }

    // The key is in the (public) repo on purpose: Android installs an update
    // only when it is signed with the same key as the installed app.
    signingConfigs {
        create("phyllaRelease") {
            storeFile = rootProject.file("../signing/release.keystore")
            storePassword = "phylla-release"
            keyAlias = "phylla"
            keyPassword = "phylla-release"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("phyllaRelease")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets {
        getByName("main") {
            // The book page, fonts and hyphenation patterns both apps ship.
            assets.directories.add("../../shared/assets")
        }
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // Listen mode's own voice needs a 64-bit ARM phone; others use the phone's voices (see Voices).
        jniLibs.excludes += listOf("lib/armeabi-v7a/libonnxruntime*.so", "lib/x86/libonnxruntime*.so", "lib/x86_64/libonnxruntime*.so")
        // Packed inside the APK, which every update downloads whole.
        jniLibs.useLegacyPackaging = true
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play)
    implementation(libs.googleid)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.onnxruntime)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
}
