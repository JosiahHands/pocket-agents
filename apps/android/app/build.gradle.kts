plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Release signing comes from CI secrets (see .github/workflows/pocket-android.yml).
// Without them the release build is signed with the debug key so it still installs.
val releaseKeystore: String? = System.getenv("POCKET_KEYSTORE")?.takeIf { it.isNotBlank() }

android {
    namespace = "dev.pocketagents.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.pocketagents.app"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("POCKET_VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("POCKET_VERSION_NAME") ?: "0.1.0-dev"
        buildConfigField(
            "String",
            "SETUP_GUIDE_URL",
            "\"https://github.com/${System.getenv("GITHUB_REPOSITORY") ?: "JosiahHands/pocket-agents"}#install-on-your-pixel\"",
        )
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = System.getenv("POCKET_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("POCKET_KEY_ALIAS") ?: "pocket"
                keyPassword = System.getenv("POCKET_KEY_PASSWORD")
                storeType = "pkcs12"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig =
                if (releaseKeystore != null) signingConfigs.getByName("release")
                else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        buildConfig = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}
