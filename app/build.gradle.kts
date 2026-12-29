plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.wordbubble.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.wordbubble.app"
        minSdk = 26
        targetSdk = 33
        versionCode = 21
        versionName = "2.9.2"
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file("wordlet-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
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

    kotlinOptions {
        jvmTarget = "17"
    }
}
