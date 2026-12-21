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
        versionCode = 3
        versionName = "0.3.0"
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
    // 1~3단계는 외부 라이브러리 없이 안드로이드 기본 API만 사용합니다.
    // (Gemini 호출도 HttpURLConnection + org.json, JSON 해석도 org.json 사용)
    // (Kotlin 표준 라이브러리는 Kotlin 플러그인이 자동으로 넣어 줍니다.)
}
