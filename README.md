# VoicePilot · 2단계 (로컬 자동 조작 + 박수·소리 감지 + 미니 플로팅 버블)

말로 폰을 조작하는 안드로이드 비서 앱 **VoicePilot**의 2단계 프로젝트입니다.
PC에 Android Studio를 설치하지 않아도, **GitHub에 올리면 GitHub Actions가 자동으로 APK를 만들어 줍니다.**

- 패키지 이름: `com.jihoon.voicepilot`
- 지원 안드로이드: **Android 13(API 33) 이상**
- 빌드: GitHub Actions (Java 17 + Gradle 8.10.2) → `gradle assembleDebug` → `app-debug.apk`
- 최신 APK 바로 받기: [releases/VoicePilot-app-debug.apk](https://github.com/reachman08/voice-pilot/raw/main/releases/VoicePilot-app-debug.apk)

---

## 2단계에서 새로 들어간 기능

| 기능 | 파일 | 설명 |
|---|---|---|
| 동작 실행기 | `ActionExecutor.kt` | `clickAt`, `swipe`, `scrollDown`, `scrollUp`, `typeText`, `performGlobalBack`, `performGlobalHome`, `launchAppByNameOrPackage`, `executeAction(json)` |
| 화면 읽기 + 손 | `VoicePilotAccessibilityService.kt` | `dumpUiTree()` 에 더해 `getScreenSize()`, `findEditableNode()` 추가 |
| 박수·소리 감지 | `AudioTriggerEngine.kt` | 16kHz 16-bit PCM `AudioRecord` 백그라운드 스레드, 박수(Rise→Decay) 감지 + 600ms 쿨다운, 소리 레벨/VAD 콜백 |
| 접기/펼치기 플로팅 버블 | `FloatingOverlayService.kt`, `overlay_floating.xml` | 작은 원형 **VP** 버블(상태 점 색) → 누르면 컴팩트 패널(박수 토글·스크롤 ↓/↑·UI 스캔·접기·정지) |
| 2단계 테스트 카드 | `MainActivity.kt`, `activity_main.xml` | 3초 후/즉시 스크롤, 박수 스크롤 ON/OFF, 앱 열기, 입력 테스트, 실시간 마이크 상태 |
| 다국어 | `values/strings.xml`(en), `values-ko`, `values-ja` | 모든 글자를 리소스로 관리 (영어·한국어·일본어 100%) |
| 자동 APK 빌드 | `.github/workflows/build-apk.yml` | main 브랜치에 올리면 자동 실행 |

### 2단계 동작 요약

- **스크롤 ↓ / ↑**: 현재 화면 크기의 가운데(50%)에서 세로 72% ↔ 28% 구간을 안전하게 스와이프합니다.
- **입력(`typeText`)**: 포커스된 글자 입력 칸에 `ACTION_SET_TEXT` 를 먼저 시도하고, 실패하면 **클립보드 복사 + `ACTION_PASTE`** 로 대신 입력합니다.
- **앱 열기(`launchAppByNameOrPackage`)**: 설치된 런처 앱 목록에서 앱 이름(한국어·일본어·영어 별칭)이나 패키지명 부분 일치로 찾아 실행합니다. (`AndroidManifest.xml`의 `<queries>` 선언 사용)
- **JSON 액션(`executeAction`)**: 3~4단계 Gemini Live API가 보내는 아래 JSON을 그대로 실행할 수 있습니다.
  ```json
  {"action":"click","x":540,"y":1200}
  {"action":"swipe","x1":540,"y1":1600,"x2":540,"y2":600,"duration_ms":300}
  {"action":"scroll_down"}
  {"action":"scroll_up"}
  {"action":"type","text":"안녕하세요"}
  {"action":"back"}
  {"action":"home"}
  {"action":"launch_app","app":"YouTube"}
  ```
- **박수 감지**: 단순히 큰 소리가 아니라, ① 10ms 프레임에서 에너지가 급격히 올라가고(Rise) ② 곧바로 빠르게 떨어지는(Decay) 모양을 확인한 뒤 ③ 600ms 쿨다운을 지켜야 박수로 인정합니다. 말소리·음악·환경 소리처럼 오래 이어지는 소리는 박수로 보지 않습니다. 소리는 실시간 분석만 하고 **어디에도 녹음·저장하지 않습니다.**
- **소리 감지 표시**: 플로팅 버블의 상태 점 색으로 보여 줍니다. 회색=마이크 꺼짐, 파랑=소리 대기, 초록=소리 감지, 주황=박수 감지. 메인 화면의 "마이크 감지" 줄에는 0~100% 레벨이 실시간으로 표시됩니다. (4단계 Barge-in 준비)
- **접기/펼치기 플로팅 버블**:
  - 접힌 상태: 작은 원형 **VP** 버블 + 상태 점. 끌면 이동하고 화면 밖으로 나가지 않게 가둡니다(Clamping). 짧게 누르면 패널이 펼쳐집니다.
  - 펼친 상태: `박수 스크롤 ON/OFF`, `스크롤 ↓`, `스크롤 ↑`, `UI 스캔`, `접기 —`, 빨간 `정지`.
  - `정지` 또는 서비스 종료 시 `AudioTriggerEngine`을 멈추고 `removeViewImmediate`로 창을 안전하게 치웁니다.

### 다국어 지원 (모든 언어)

- 앱 UI는 기기 언어에 맞춰 자동으로 바뀝니다. 영어(`res/values/strings.xml`)가 기본값(전 세계 공용 폴백)이고, 한국어(`res/values-ko/strings.xml`)와 일본어(`res/values-ja/strings.xml`)가 들어 있습니다. 세 파일의 문자열 이름이 100% 같고, 미사용 문자열이 없습니다.
- 앞으로 다른 언어를 추가하고 싶으면 `res/values-{언어코드}/strings.xml` 파일 하나만 추가하면 됩니다. (예: 중국어 `values-zh`, 스페인어 `values-es`)
- 화면 읽기(`dumpUiTree()`)는 글자와 설명을 유니코드 원문 그대로 보존하므로 **어떤 언어의 앱 화면도** 읽을 수 있습니다.
- 3~4단계에서 연결할 **Gemini Live API는 별도 언어 제한 없이 한국어·일본어·영어 등 전 세계 언어를 자동 인식해 동작합니다.**

---

## 1. 최신 APK 내려받기

1. 폰 브라우저에서 [releases/VoicePilot-app-debug.apk](https://github.com/reachman08/voice-pilot/raw/main/releases/VoicePilot-app-debug.apk) 를 엽니다.
2. 파일이 내려받아지면 **파일** 앱에서 눌러 설치합니다.
   - "출처를 알 수 없는 앱 설치"가 막혀 있으면 **설정 → 허용**을 누릅니다.
   - Play 프로텍트 경고가 나오면 **설치** 또는 **무시하고 설치**를 누릅니다. (내가 직접 만든 디버그용 앱입니다)
3. GitHub Actions의 빌드 결과에서도 받을 수 있습니다: **Actions → 최신 성공 빌드 → Artifacts → VoicePilot-debug-apk**.

> 1단계 앱이 이미 설치되어 있으면 버전이 올라가도록 그대로 덮어 설치하면 됩니다. (versionCode 2 / versionName 0.2.0)

---

## 2. 권한 4가지 켜기 (1단계와 동일)

폰에서 **VoicePilot** 앱을 엽니다. 위에서부터 4가지 카드가 있습니다. 카드마다 초록색 ✅가 나올 때까지 차례로 켜 주세요.

| 순서 | 권한 | 어떻게 켜나요 | 결과 |
|---|---|---|---|
| 1 | **다른 앱 위에 표시** | 카드의 "다른 앱 위에 표시 설정 열기" 버튼 → 목록에서 **VoicePilot**을 찾아 켜기 → 뒤로 가기 | 상태: 켜짐 ✅ |
| 2 | **접근성 서비스** | "접근성 설정 열기" 버튼 → **설치된 앱** → **VoicePilot 화면 읽기·터치** → 켜기 → 경고창에서 **허용** | 상태: 켜짐 ✅ |
| 3 | **마이크 · 알림** | "마이크 · 알림 권한 요청" 버튼 → 창에서 **허용** | 마이크: 허용 ✅  알림: 허용 ✅ |
| 4 | **화면 캡처** (선택) | "화면 캡처 1회 테스트" 버튼 → **전체 화면 공유** → **지금 시작** | 로그에 "화면 캡처 성공: …" |

> 2단계의 박수 감지·스크롤·앱 열기·입력에는 **1(다른 앱 위에 표시), 2(접근성 서비스), 3(마이크)** 만 있으면 됩니다. 화면 캡처는 4단계에서 화면을 Gemini에게 보낼 때 본격적으로 씁니다.

---

## 3. 2단계 로컬 테스트 해 보기

메인 화면 아래쪽의 **"2단계 로컬 동작 테스트"** 카드를 사용합니다.

1. **지금 스크롤 ↓ / 지금 스크롤 ↑**
   - 메인 화면이 바로 스크롤되는지 확인합니다. (로그에 "스와이프 …", "아래로 스크롤 ↓ 실행" 이 남습니다)
2. **3초 후 스크롤 ↓**
   - 이 버튼을 누르고 3초 안에 다른 앱(예: 설정의 긴 목록, 크롬 웹페이지)으로 이동합니다.
   - 3초 뒤 그 화면이 아래로 스크롤됩니다.
3. **박수 스크롤 ON/OFF**
   - 한 번 누르면 **켜짐**이 되고, 플로팅 **VP** 버블이 화면에 뜹니다(아직 없으면 자동으로 시작).
   - 다른 앱을 연 상태에서 휴대폰 가까이(30~50cm)에서 **손뼉을 한 번** 칩니다.
   - 버블의 상태 점이 주황색으로 반짝이면서 화면이 아래로 스크롤됩니다. (로그: "박수 감지 → 아래로 스크롤 ↓")
   - 다시 누르면 꺼집니다. (플로팅 버블은 계속 떠 있고, 패널에서도 켜고 끌 수 있습니다)
   - 600ms 안에 연달아 치는 박수는 한 번으로 셉니다.
4. **앱 열기 테스트**
   - 입력 칸에 `YouTube`, `유튜브`, `설정`, `設定`, `com.android.settings` 처럼 앱 이름(한/일/영) 또는 패키지명을 넣고 **앱 열기**를 누릅니다.
5. **입력 테스트**
   - 먼저 "여기를 눌러 커서를 둔 뒤…" 결과 칸을 눌러 커서를 둡니다.
   - 위 "입력할 글자" 칸의 글자를 바꾸고 **입력 테스트**를 누르면, 결과 칸에 글이 입력됩니다.
   - 로그에 `ACTION_SET_TEXT` 또는 `클립보드 붙여넣기` 중 어느 방법으로 들어갔는지 표시됩니다.
6. **플로팅 버블 사용법**
   - **VP** 버블을 누르면 패널이 펼쳐집니다: `박수 스크롤 ON/OFF`, `스크롤 ↓`, `스크롤 ↑`, `UI 스캔`, `접기 —`, 빨간 `정지`.
   - 버블(또는 패널의 ⠿ VoicePilot 제목)을 끌면 위치를 옮길 수 있습니다. 화면 밖으로는 나가지 않습니다.
   - `정지`를 누르면 플로팅 버블과 마이크 감지가 모두 꺼집니다.
   - 다른 앱을 연 상태에서 `UI 스캔`을 누르면 그 앱 화면의 버튼·글자 목록이 나오고 로그에도 저장됩니다.
7. **마이크 상태 줄**
   - `마이크 감지: 켜짐 ✅ — 소리 대기 중 (레벨 12%)` → 말하거나 소리를 내면 `소리 감지 중 🟢` 으로 바뀝니다.
8. 로그는 폰에서 `adb logcat -s VoicePilot` 로도 볼 수 있습니다.

---

## 4. 안 될 때 해결 방법

| 증상 | 해결 방법 |
|---|---|
| 스크롤·입력·앱 열기가 안 됨 | 2번 **접근성 서비스**가 켜짐 ✅인지 확인하세요. 로그에 "접근성 서비스가 꺼져 있어…"가 남습니다. |
| 박수 스크롤을 눌렀는데 "마이크 권한" 안내가 나옴 | 3번 **마이크** 권한을 허용한 뒤 다시 눌러 주세요. |
| 박수가 잘 안 잡힘 | 휴대폰에서 30~50cm 정도 거리에서 손바닥을 세워 또렷하게 한 번 치세요. 너무 멀거나 지속되는 소리(말소리·음악)는 박수로 인정하지 않습니다. 로그와 메인 화면의 "마이크 감지" 레벨을 확인해 보세요. |
| 박수 스크롤을 눌렀는데 아무 일도 안 일어남 | 1번 **다른 앱 위에 표시** 권한이 켜져 있어야 플로팅 컨트롤러가 뜹니다. 권한을 켠 뒤 다시 눌러 주세요. |
| 플로팅 버블이 안 뜸 | 1번 "다른 앱 위에 표시"가 켜짐 ✅인지 확인하세요. |
| 버블이 화면 밖으로 나감 | 버블을 끌면 화면 안으로 자동으로 가둡니다. 다시 끌어서 안쪽으로 옮겨 주세요. |
| 앱 열기에서 "찾지 못했습니다" | 앱을 삭제 후 다시 설치했거나 이름이 다를 수 있습니다. 패키지명 일부(예: `settings`, `chrome`)로 시도해 보세요. |
| 입력이 안 됨 | 결과 칸을 먼저 눌러 커서를 둔 뒤 버튼을 누르세요. |
| Actions 탭에 **Build VoicePilot APK**가 없음 | `.github/workflows/` 파일이 저장소에 없는 것입니다. 1단계 안내대로 GitHub 웹에서 파일을 직접 만드세요. |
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
   ├─ build.gradle.kts                  ← 패키지명, minSdk 33, targetSdk 35, compileSdk 35, version 0.2.0
   └─ src/main/
      ├─ AndroidManifest.xml            ← 권한 8개 + <queries> + 서비스 3개 + MainActivity
      ├─ java/com/jihoon/voicepilot/
      │  ├─ MainActivity.kt                     ← 권한 상태 + 2단계 로컬 테스트 카드
      │  ├─ ActionExecutor.kt                   ← 스크롤·입력·앱 열기·JSON 액션 실행
      │  ├─ VoicePilotAccessibilityService.kt   ← 화면 읽기(dumpUiTree) + 터치/스와이프 + 입력 칸 찾기
      │  ├─ AudioTriggerEngine.kt               ← 16kHz 마이크 박수 감지 + 소리 레벨/VAD
      │  ├─ FloatingOverlayService.kt           ← 접기/펼치기 VP 버블 + 패널 (specialUse|microphone)
      │  ├─ ScreenCaptureService.kt             ← MediaProjection 1프레임 테스트
      │  └─ VoicePilotLog.kt                    ← 최근 로그 보관
      └─ res/
         ├─ layout/activity_main.xml, overlay_floating.xml
         ├─ values/strings.xml              ← 영어 (기본·전 세계 폴백)
         ├─ values-ko/strings.xml           ← 한국어
         ├─ values-ja/strings.xml           ← 일본어
         ├─ xml/accessibility_service_config.xml
         ├─ drawable/… (bg_overlay_bubble, bg_status_dot 등)
         ├─ mipmap-anydpi-v26/ic_launcher.xml
         └─ values/colors.xml, themes.xml
```

### 다음 단계 예고

- 3단계: Gemini API 키 연결.
- 4단계: Gemini Live API(WebSocket)로 실시간 음성·화면 전송 + `ActionExecutor.executeAction(json)` 자동 조작 루프 완성. `AudioTriggerEngine`의 소리 감지(VAD) 콜백이 Barge-in에 바로 쓰입니다.
