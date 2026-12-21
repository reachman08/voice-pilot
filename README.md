# VoicePilot · 3단계 (Gemini API 연결 + 화면을 보고 말로 묻고 답하기 + 1회 액션 실행)

말로 폰을 조작하는 안드로이드 비서 앱 **VoicePilot**의 3단계 프로젝트입니다.
PC에 Android Studio를 설치하지 않아도, **GitHub에 올리면 GitHub Actions가 자동으로 APK를 만들어 줍니다.**

- 패키지 이름: `com.jihoon.voicepilot`
- 지원 안드로이드: **Android 13(API 33) 이상**
- 빌드: GitHub Actions (Java 17 + Gradle 8.10.2) → `gradle assembleDebug` → `app-debug.apk`
- 최신 APK 바로 받기: [releases/VoicePilot-app-debug.apk](https://github.com/reachman08/voice-pilot/raw/main/releases/VoicePilot-app-debug.apk)

---

## 3단계에서 새로 들어간 기능

| 기능 | 파일 | 설명 |
|---|---|---|
| Gemini 설정 저장 | `GeminiPrefs.kt` | API 키(비밀번호 마스킹 입력칸)와 모델(기본 `gemini-3.5-flash-lite`)을 이 폰의 `SharedPreferences` 에만 저장. 키는 코드에 절대 하드코딩하지 않음 |
| Gemini 멀티모달 클라이언트 | `GeminiClient.kt` | 외부 라이브러리 없이 `HttpURLConnection` 으로 `generateContent` 호출. ① 음성 오디오(`audio/wav`, 언어 고정 없음 — 한국어·일본어·영어·혼용을 Gemini 가 직접 알아들음) 또는 텍스트 질문, ② 화면 스크린샷(`image/jpeg`), ③ UI 트리 텍스트를 함께 전송. `responseMimeType: application/json` + 백틱/누락 필드에도 안 죽는 방어적 파싱 |
| 화면 캡처 세션 유지 | `ScreenCaptureService.kt` | 기존 1회성 테스트 외에 **Keep-alive 세션** 추가. `MediaProjection`·`VirtualDisplay`·`ImageReader` 를 서비스에 유지하고 `captureJpeg()` 요청 때마다 최신 프레임 1장을 JPEG(품질 70, 긴 변 1024px 이하)로 반환. 토큰 만료·권한 취소 시 크래시 없이 `null` 반환 |
| 음성 질문 녹음 | `VoiceQueryRecorder.kt` | 16kHz 16-bit 모노 `AudioRecord` → 버튼을 다시 누르면(또는 8초 자동 종료) 메모리에 WAV(RIFF) 바이트로 인코딩. 파일 저장 없음 |
| 음성 읽기(TTS) | `TtsSpeaker.kt` | 싱글톤. 앱 시작 시 `TextToSpeech` 미리 준비(`ready`). 응답 `lang`(ko/ja/en…)에 맞춰 `Locale.forLanguageTag` 동적 적용, 미지원 시 `Locale.US` 폴백 |
| 플로팅 패널 Ask AI | `FloatingOverlayService.kt`, `overlay_floating.xml` | 펼친 패널에 **🎤 Ask AI** 버튼 + 답변 자막 영역. 녹음 중(보라 점) → 생각 중(노랑 점) → 자막 표시 + TTS + `action` 이 있으면 `ActionExecutor.executeAction()` 으로 **1회 자동 실행**. 녹음 중에는 박수 감지를 잠시 멈췄다가 끝나면 복귀 |
| 3단계 테스트 카드 | `MainActivity.kt`, `activity_main.xml` | 맨 위 **Gemini API 설정** 카드(키 입력·모델·저장·API 연결 테스트·상태) + **3단계 Gemini 테스트** 카드(화면 캡처 세션 시작·텍스트로 질문·답변) |
| 다국어 | `values/strings.xml`(en), `values-ko`, `values-ja` | 새 문자열까지 세 파일 100% 동기화 (누락·미사용 0개) |
| 자동 APK 빌드 | `.github/workflows/build-apk.yml` | main 브랜치에 올리면 자동 실행 |

### 3단계 동작 요약

- **Gemini API 키 관리 (`GeminiPrefs` / `MainActivity`)**:
  - 화면 맨 위 카드에서 API 키(비밀번호 마스킹)와 모델(기본 `gemini-3.5-flash-lite`, 바꾸고 싶으면 `gemini-2.5-flash` 등)을 입력하고 **API 키 저장**을 누릅니다.
  - **API 연결 테스트** 버튼은 아주 짧은 질문을 Gemini 로 보내 키·모델·인터넷 연결·JSON 응답 파싱까지 한 번에 확인합니다.
- **Gemini 요청 (`GeminiClient`)**:
  - `POST https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent?key={apiKey}`
  - 시스템 프롬프트: 질문과 같은 언어로 짧고 친절하게 답하고, **JSON 한 개로만** 답하라:
    ```json
    {"lang":"ko|ja|en|...","speech":"음성으로 읽을 짧은 답","action":null}
    ```
    액션이 필요할 때만 `"action"` 에 아래 중 하나를 넣습니다.
    ```json
    {"type":"click","x":540,"y":1200}
    {"type":"scroll_down"}
    {"type":"scroll_up"}
    {"type":"type","text":"안녕하세요"}
    {"type":"back"}
    {"type":"home"}
    {"type":"launch_app","app":"YouTube"}
    {"type":"swipe","x1":540,"y1":1600,"x2":540,"y2":600,"duration_ms":300}
    ```
  - 응답은 ```` ```json ... ``` ```` 백틱이나 앞뒤 설명 글, 빠진 필드가 있어도 정규식 정제 + `optString` / `optJSONObject` 로 안전하게 읽습니다.
- **상시 화면 캡처 (`ScreenCaptureService`)**:
  - `화면 캡처 세션 시작` → 전체 화면 공유 동의 → 세션 유지 캡처 시작. `captureJpeg()` 는 최신 프레임을 긴 변 1024px 이하로 줄여 JPEG 품질 70으로 돌려줍니다.
  - Android 14+ 에서 공유 토큰이 만료되거나 권한이 취소되면 `onStop` 콜백으로 조용히 세션을 정리하고, 그 뒤로는 **스크린샷 없이 UI 트리 글자만으로** Gemini 가 답합니다. (로그에 안내가 남습니다)
- **음성 질문 + TTS (`VoiceQueryRecorder` / `TtsSpeaker`)**:
  - 플로팅 패널의 **🎤 Ask AI** 를 누르면 녹음 시작(상태 점 보라색), 다시 누르면 전송(또는 8초가 되면 자동 종료 후 전송).
  - 16kHz 16-bit 모노로 메모리에만 녹음해 WAV 바이트로 Gemini 에 보냅니다. 언어를 고정하지 않으므로 한국어·일본어·영어·섞어 말하기 모두 Gemini 가 직접 알아듣습니다.
  - 답변은 패널의 자막 영역에 표시되고, 응답의 `lang` 에 맞는 목소리(TTS)로 읽어 줍니다. 지원하지 않는 언어면 영어(`Locale.US`)로 읽습니다.
  - 의미상 실행할 동작이 분명할 때만 Gemini 가 `action` 을 하나 보내며, 앱은 이를 **딱 한 번** `ActionExecutor.executeAction()` 으로 실행합니다.
  - 녹음 중에는 박수 스크롤(`AudioTriggerEngine`)이 잠시 멈추고, 질문이 끝나면 원래대로 다시 켜집니다.
- **1·2단계 기능 유지**: 스크롤·입력·앱 열기·박수 스크롤·UI 스캔·1회성 화면 캡처 테스트는 그대로 들어 있습니다.

### 다국어 지원 (모든 언어)

- 앱 UI는 기기 언어에 맞춰 자동으로 바뀝니다. 영어(`res/values/strings.xml`)가 기본값(전 세계 공용 폴백)이고, 한국어(`res/values-ko/strings.xml`)와 일본어(`res/values-ja/strings.xml`)가 들어 있습니다. 세 파일의 문자열 이름이 100% 같고, 미사용 문자열이 없습니다.
- 앞으로 다른 언어를 추가하고 싶으면 `res/values-{언어코드}/strings.xml` 파일 하나만 추가하면 됩니다. (예: 중국어 `values-zh`, 스페인어 `values-es`)
- 화면 읽기(`dumpUiTree()`)는 글자와 설명을 유니코드 원문 그대로 보존하므로 **어떤 언어의 앱 화면도** 읽을 수 있고, Gemini 도 별도 언어 설정 없이 질문 언어를 알아듣고 같은 언어로 답합니다.

---

## 1. 최신 APK 내려받기

1. 폰 브라우저에서 [releases/VoicePilot-app-debug.apk](https://github.com/reachman08/voice-pilot/raw/main/releases/VoicePilot-app-debug.apk) 를 엽니다.
2. 파일이 내려받아지면 **파일** 앱에서 눌러 설치합니다.
   - "출처를 알 수 없는 앱 설치"가 막혀 있으면 **설정 → 허용**을 누릅니다.
   - Play 프로텍트 경고가 나오면 **설치** 또는 **무시하고 설치**를 누릅니다. (내가 직접 만든 디버그용 앱입니다)
3. GitHub Actions의 빌드 결과에서도 받을 수 있습니다: **Actions → 최신 성공 빌드 → Artifacts → VoicePilot-debug-apk**.

> 이전 단계 앱이 이미 설치되어 있으면 그대로 덮어 설치하면 됩니다. (versionCode 3 / versionName 0.3.0)

---

## 2. 권한 4가지 켜기 (1단계와 동일)

폰에서 **VoicePilot** 앱을 엽니다. 4가지 권한 카드마다 초록색 ✅가 나올 때까지 차례로 켜 주세요.

| 순서 | 권한 | 어떻게 켜나요 | 결과 |
|---|---|---|---|
| 1 | **다른 앱 위에 표시** | 카드의 "다른 앱 위에 표시 설정 열기" 버튼 → 목록에서 **VoicePilot**을 찾아 켜기 → 뒤로 가기 | 상태: 켜짐 ✅ |
| 2 | **접근성 서비스** | "접근성 설정 열기" 버튼 → **설치된 앱** → **VoicePilot 화면 읽기·터치** → 켜기 → 경고창에서 **허용** | 상태: 켜짐 ✅ |
| 3 | **마이크 · 알림** | "마이크 · 알림 권한 요청" 버튼 → 창에서 **허용** | 마이크: 허용 ✅  알림: 허용 ✅ |
| 4 | **화면 캡처** (3단계에서 사용) | 3단계 테스트 카드의 **화면 캡처 세션 시작** → **전체 화면 공유** → **지금 시작** | 화면 캡처 세션: 켜짐 ✅ |

> 3단계의 음성 질문·화면 보고 답하기에는 **1·2·3** 권한이 필요하고, 스크린샷까지 보내려면 **4(화면 캡처 세션)** 를 켜 두면 됩니다. 세션이 꺼져 있어도 UI 트리 글자만으로 Gemini 가 답합니다.

---

## 3. 3단계 Gemini 테스트 해 보기

### 3-1. API 키 저장과 연결 테스트

1. Gemini API 키를 준비합니다 (Google AI Studio 에서 발급받은 `AIza…` 로 시작하는 키).
2. 메인 화면 맨 위 **"3단계 · Gemini API 설정"** 카드의 API 키 칸에 붙여넣습니다. (입력칸은 비밀번호처럼 •••• 로 가려집니다)
3. 모델 칸은 기본 `gemini-3.5-flash-lite` 그대로 두거나, 원하면 `gemini-2.5-flash` 등으로 바꿉니다.
4. **API 키 저장** → 상태 줄에 `API 키 저장됨: ••••abcd   모델: gemini-3.5-flash-lite` 이 표시됩니다.
5. **API 연결 테스트** → 상태 줄에 `연결 성공 ✅ (모델: …, 답: …)` 이 나오면 준비 완료입니다. 실패하면 상태 줄과 아래 로그에 이유(`HTTP 400 · API_KEY_INVALID: …` 등)가 남습니다.

> 키는 앱 코드에 들어 있지 않고 이 폰의 비공개 저장소(`SharedPreferences`)에만 저장됩니다. 질문할 때만 음성·화면·UI 트리 텍스트가 Google Gemini API 로 전송됩니다.

### 3-2. 텍스트로 질문하기 (조용한 환경용)

1. 3단계 테스트 카드의 **화면 캡처 세션 시작** 을 눌러 전체 화면 공유를 허용합니다. (선택: 스크린샷 없이도 됩니다)
2. 질문 칸에 예: `이 화면에서 뭘 누르면 돼?`, `What is on this screen?` 을 적고 **텍스트로 질문**을 누릅니다.
3. 답변이 아래에 표시되고 TTS 로 읽어 줍니다. 화면 조작이 필요하면 앱이 그 동작을 **1회** 실행하고 `[동작] 실행 성공 ✅` 같은 줄을 덧붙입니다. (로그에도 `Gemini 답변 [ko]: …`, `Gemini 액션 → …` 이 남습니다)

### 3-3. 플로팅 패널에서 말로 묻기 (🎤 Ask AI)

1. 2단계 카드의 **박수 스크롤** 을 켜거나 5번 카드의 **플로팅 컨트롤러 시작** 을 눌러 **VP** 버블을 띄웁니다.
2. **VP** 버블을 눌러 패널을 펼치면 자막 영역 아래에 **🎤 Ask AI** 버튼이 있습니다.
3. **🎤 Ask AI** 를 한 번 누르고 → 질문을 말합니다 (예: "지금 화면에 뭐 있어?", "下のボタンを押して", "Open YouTube"). 녹음 중에는 상태 점이 **보라색**이고 `녹음 중… n.n초 (다시 누르면 전송)` 이 표시됩니다.
4. 다시 누르면 전송됩니다. 8초가 지나면 자동으로 끝나고 전송됩니다. 상태 점이 **노란색(생각 중)** 으로 바뀝니다.
5. 답변이 도착하면 자막 영역에 보이고 TTS 로 읽어 줍니다. `action` 이 있으면 그 동작을 한 번 실행합니다.
   - 예: "아래로 스크롤해 줘" → `scroll_down` 1회 실행
   - 예: "유튜브 열어줘" → `launch_app` 1회 실행
6. 질문이 끝나면 녹음 중 잠시 멈췄던 박수 감지(마이크 소리 감지)가 자동으로 다시 켜집니다. **정지**를 누르면 버블·마이크 감지·화면 캡처 세션이 모두 꺼집니다.

### 3-4. 2단계 로컬 테스트 (그대로 사용 가능)

메인 화면 아래쪽의 **"2단계 로컬 동작 테스트"** 카드도 그대로 있습니다: 즉시/3초 후 스크롤 ↓, 스크롤 ↑, 박수 스크롤 ON/OFF, 앱 열기 테스트, 입력 테스트, 실시간 마이크 상태, UI 트리 읽기, 실행 로그.

로그는 폰에서 `adb logcat -s VoicePilot` 로도 볼 수 있습니다.

---

## 4. 안 될 때 해결 방법

| 증상 | 해결 방법 |
|---|---|
| API 연결 테스트가 실패함 | 상태 줄과 로그의 `HTTP …` 메시지를 확인하세요. `API_KEY_INVALID` 면 키를 다시 붙여넣고, `NOT_FOUND` 면 모델 이름을 `gemini-2.5-flash` 등으로 바꿔 보세요. 폰 인터넷 연결도 확인하세요. |
| `API 키가 없습니다` 안내 | 맨 위 Gemini API 설정 카드에서 키를 입력하고 **API 키 저장**을 누르세요. |
| Ask AI 를 눌러도 반응이 없음 | 마이크 권한(3번)이 허용됐는지, API 키가 저장됐는지 확인하세요. 패널 상태 줄에 이유가 표시됩니다. |
| 답변 소리가 안 남 | 폰의 미디어 음량과 TTS 엔진(설정 → 언어 및 입력 → 텍스트 음성 변환)을 확인하세요. 엔진이 없으면 답변은 자막으로만 보입니다. |
| 스크린샷이 안 보내짐 (`화면 캡처 세션이 꺼져 있어…`) | 3단계 테스트 카드의 **화면 캡처 세션 시작** → 전체 화면 공유 → 지금 시작을 누르세요. Android 14+ 에서는 공유 권한이 만료되면(로그: `화면 공유 권한이 끝났습니다…`) 세션을 다시 시작해야 합니다. 세션이 없어도 UI 트리 글자만으로 Gemini 가 답합니다. |
| 화면 캡처가 검게 나옴 | 은행 앱 등 화면 캡처를 막는(FLAG_SECURE) 앱에서는 스크린샷이 비어 있을 수 있습니다. UI 트리로 답하게 됩니다. |
| 답변이 질문과 다른 언어로 옴 | Gemini 가 질문 언어를 판단합니다. 같은 언어로 다시 말하거나 텍스트 질문으로 시도해 보세요. |
| 말이 잘 안 알아들어짐 | 폰을 입에서 20~30cm 정도 두고, 8초 안에 짧게 말하세요. 녹음이 너무 짧으면(0.3초 미만) 보내지 않습니다. |
| 스크롤·입력·앱 열기·액션 실행이 안 됨 | 2번 **접근성 서비스**가 켜짐 ✅인지 확인하세요. 로그에 "접근성 서비스가 꺼져 있어…"가 남습니다. |
| 박수 스크롤을 눌렀는데 "마이크 권한" 안내가 나옴 | 3번 **마이크** 권한을 허용한 뒤 다시 눌러 주세요. |
| 박수가 잘 안 잡힘 | 휴대폰에서 30~50cm 정도 거리에서 손바닥을 세워 또렷하게 한 번 치세요. 너무 멀거나 지속되는 소리(말소리·음악)는 박수로 인정하지 않습니다. |
| 플로팅 버블이 안 뜸 | 1번 "다른 앱 위에 표시"가 켜짐 ✅인지 확인하세요. |
| 앱 열기에서 "찾지 못했습니다" | 패키지명 일부(예: `settings`, `chrome`)로 시도해 보세요. |
| 입력이 안 됨 | 결과 칸을 먼저 눌러 커서를 둔 뒤 버튼을 누르세요. |
| Actions가 빨간 X로 실패 | 실패한 빌드 → **build-apk** → **디버그 APK 빌드** 단계를 펼쳐 빨간 글씨를 확인하세요. |
| 앱 설치가 안 됨 | "출처를 알 수 없는 앱 설치"를 허용했는지 확인하세요. 이미 같은 앱을 설치했다면 그대로 덮어설치하거나 삭제 후 다시 설치합니다. |
| 접근성 목록에 VoicePilot이 안 보임 | 앱을 한 번 실행했다가 다시 설정 → 접근성 → 설치된 앱에 들어가 보세요. 그래도 없으면 폰을 재부팅해 보세요. |

---

## 5. 폴더 구조

```
android-voice-pilot/
├─ .github/workflows/build-apk.yml      ← GitHub Actions 자동 APK 빌드
├─ build.gradle.kts                     ← 플러그인 버전 (AGP 8.7.3, Kotlin 2.0.21)
├─ settings.gradle.kts
├─ gradle.properties
├─ README.md
└─ app/
   ├─ build.gradle.kts                  ← 패키지명, minSdk 33, targetSdk 35, compileSdk 35, version 0.3.0
   └─ src/main/
      ├─ AndroidManifest.xml            ← 권한 + <queries>(런처·TTS) + 서비스 3개 + MainActivity
      ├─ java/com/jihoon/voicepilot/
      │  ├─ MainActivity.kt                     ← 권한 상태 + Gemini API 설정·3단계 테스트 + 2단계 로컬 테스트
      │  ├─ GeminiPrefs.kt                      ← API 키·모델 SharedPreferences 저장
      │  ├─ GeminiClient.kt                     ← generateContent(멀티모달: 오디오/텍스트+스크린샷+UI 트리), 방어적 JSON 파싱
      │  ├─ VoiceQueryRecorder.kt               ← 16kHz WAV 녹음(메모리, 8초 자동 종료)
      │  ├─ TtsSpeaker.kt                       ← TextToSpeech 싱글톤, lang 별 언어 적용
      │  ├─ ActionExecutor.kt                   ← 스크롤·입력·앱 열기·JSON 액션 실행
      │  ├─ VoicePilotAccessibilityService.kt   ← 화면 읽기(dumpUiTree) + 터치/스와이프 + 입력 칸 찾기
      │  ├─ AudioTriggerEngine.kt               ← 16kHz 마이크 박수 감지 + 소리 레벨/VAD
      │  ├─ FloatingOverlayService.kt           ← 접기/펼치기 VP 버블 + Ask AI(녹음→Gemini→TTS→1회 액션)
      │  ├─ ScreenCaptureService.kt             ← MediaProjection 1회 테스트 + 세션 유지 캡처(captureJpeg)
      │  └─ VoicePilotLog.kt                    ← 최근 로그 보관
      └─ res/
         ├─ layout/activity_main.xml, overlay_floating.xml
         ├─ values/strings.xml              ← 영어 (기본·전 세계 폴백)
         ├─ values-ko/strings.xml           ← 한국어
         ├─ values-ja/strings.xml           ← 일본어
         ├─ xml/accessibility_service_config.xml
         ├─ drawable/… (bg_overlay_bubble, bg_status_dot, bg_ai_answer 등)
         ├─ mipmap-anydpi-v26/ic_launcher.xml
         └─ values/colors.xml, themes.xml
```

### 다음 단계 예고

- 4단계: Gemini Live API(WebSocket)로 실시간 음성·화면 전송 + `ActionExecutor.executeAction(json)` 자동 조작 루프 완성. `AudioTriggerEngine`의 소리 감지(VAD) 콜백이 Barge-in에 바로 쓰입니다.
