package com.jihoon.voicepilot

import android.app.Application

/**
 * DaonVoice 0.7.0: 앱 프로세스가 시작될 때 가장 먼저 로컬 오류 기록기([CrashLogger])를 설치합니다.
 * (패키지 이름 `com.jihoon.voicepilot` 은 덮어쓰기 설치 호환을 위해 그대로 두었습니다.)
 */
class DaonVoiceApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLogger.install(this)
    }
}
