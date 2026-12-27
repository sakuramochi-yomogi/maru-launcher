plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "jp.maruclaude.diagnostic"
    compileSdk = 35

    defaultConfig {
        applicationId = "jp.maruclaude.diagnostic"
        minSdk = 33
        targetSdk = 35
        versionCode = 19
        versionName = "2.1"
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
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
}

// 依存ライブラリなし (Android標準APIのみ)
dependencies {
}
