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
        versionCode = 19
        versionName = "0.6.2"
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
    // 4단계: Gemini Live API 실시간 WebSocket 스트리밍용 (OkHttp WebSocket, pingInterval 10초)
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // 4.3: 화면이 꺼진 잠금 상태에서도 OS 미디어 키·음량 API 로 유튜브 PIP·음악 플레이어를 조작합니다.
    // (WAKE_LOCK 은 안드로이드 기본 API, 추가 의존성 없음)
    // 4.2: 내려받은 새 버전 APK 를 안전하게 설치 화면으로 넘기는 FileProvider (androidx.core)
    implementation("androidx.core:core-ktx:1.13.1")
    // 1~3단계 기능은 안드로이드 기본 API + org.json 으로 동작합니다.
    // (Kotlin 표준 라이브러리는 Kotlin 플러그인이 자동으로 넣어 줍니다.)
}
