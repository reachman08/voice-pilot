plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.jihoon.voicepilot"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.jihoon.voicepilot"
        minSdk = 33
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0"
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

dependencies {
    // 1~2단계는 외부 라이브러리 없이 안드로이드 기본 API만 사용합니다.
    // (Kotlin 표준 라이브러리는 Kotlin 플러그인이 자동으로 넣어 줍니다.)
}
