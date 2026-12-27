plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "jp.maruclaude.diagnostic"
    compileSdk = 35

    defaultConfig {
        applicationId = "jp.sakuramochi.marulauncher"
        minSdk = 33
        targetSdk = 35
        versionCode = 21
        versionName = "2.3"
    }

    signingConfigs {
        create("release") {
            val ksPath = System.getenv("KEYSTORE_FILE")
            if (!ksPath.isNullOrBlank()) {
                storeFile = file(ksPath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            if (!System.getenv("KEYSTORE_FILE").isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("release")
            }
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
    namespace = "jp.maruclaude.diagnostic"
    compileSdk = 35

    defaultConfig {
        applicationId = "jp.maruclaude.diagnostic"
        minSdk = 33
        targetSdk = 35
        versionCode = 20
        versionName = "2.2"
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
