# VoicePilot · 1단계 (앱 뼈대)

말로 폰을 조작하는 안드로이드 비서 앱 **VoicePilot**의 1단계 프로젝트입니다.
PC에 Android Studio를 설치하지 않아도, **GitHub에 올리면 GitHub Actions가 자동으로 APK를 만들어 줍니다.**

- 패키지 이름: `com.jihoon.voicepilot`
- 지원 안드로이드: **Android 13(API 33) 이상**
- 빌드: GitHub Actions (Java 17 + Gradle 8.10.2) → `gradle assembleDebug` → `app-debug.apk`

---

## 1단계에 들어 있는 기능

| 기능 | 파일 | 설명 |
|---|---|---|
| 권한 상태 확인 & 설정 이동, 테스트 버튼 | `MainActivity.kt` | 한국어·일본어·영어 UI 자동 전환 |
| 화면 읽기 + 터치/스와이프 | `VoicePilotAccessibilityService.kt` | `dumpUiTree()`, `clickAt()`, `swipe()`, `performGlobalHome()`, `performGlobalBack()` |
| 플로팅 컨트롤러 | `FloatingOverlayService.kt` | 드래그 가능한 작은 창 + "UI 스캔" 버튼 + 빨간 "정지" 버튼 |
| 화면 캡처 1회 테스트 | `ScreenCaptureService.kt` | MediaProjection + ImageReader로 1프레임 크기만 확인하고 종료 |
| 자동 APK 빌드 | `.github/workflows/build-apk.yml` | main 브랜치에 올리면 자동 실행 |

### 다국어 지원 (모든 언어)

- **앱 UI는 기기 언어에 맞춰 자동으로 바뀝니다.** 영어(`res/values/strings.xml`)가 기본값(전 세계 공용 폴백)이고, 한국어(`res/values-ko/strings.xml`)와 일본어(`res/values-ja/strings.xml`)가 들어 있습니다.
- 앞으로 다른 언어를 추가하고 싶으면 `res/values-{언어코드}/strings.xml` 파일 하나만 추가하면 됩니다. (예: 중국어 `values-zh`, 스페인어 `values-es`, 프랑스어 `values-fr`)
- 화면 읽기(`dumpUiTree()`)는 글자와 설명을 유니코드 원문 그대로 보존하므로 **한국어·일본어·영어뿐 아니라 어떤 언어의 앱 화면도** 읽을 수 있습니다.
- 3~4단계에서 연결할 **Gemini Live API는 별도 언어 제한 없이 한국어·일본어·영어 등 전 세계 언어를 자동 인식해 동작합니다.**

---

## 목차

1. [GitHub에 올리기](#1-github에-올리기)
2. [GitHub Actions로 APK 만들기](#2-github-actions로-apk-만들기)
3. [APK 내려받아 폰에 설치하기](#3-apk-내려받아-폰에-설치하기)
4. [권한 4가지 켜기](#4-권한-4가지-켜기)
5. [동작 확인하기](#5-동작-확인하기)
6. [안 될 때 해결 방법](#6-안-될-때-해결-방법)
7. [폴더 구조](#7-폴더-구조)

---

## 1. GitHub에 올리기

1. 컴퓨터에서 압축 파일 `android-voice-pilot-step1.zip`의 압축을 풉니다.
   → `android-voice-pilot` 폴더가 나옵니다.
2. [github.com](https://github.com)에 로그인하고 오른쪽 위 **+** → **New repository**를 누릅니다.
3. **Repository name**에 `android-voice-pilot`이라고 씁니다. (Public / Private 아무거나 괜찮습니다)
   **Create repository**를 누릅니다.
4. 새 저장소 화면에서 **uploading an existing file** 링크를 누릅니다.
5. `android-voice-pilot` 폴더를 열고, **안에 있는 파일과 폴더를 모두 선택**한 다음(Ctrl+A), GitHub 업로드 칸에 끌어다 놓습니다.
   → `app`, `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`, `README.md` 등
6. 맨 아래 **Commit changes** 버튼을 누릅니다.

> ⚠️ **숨김 폴더 `.github` 확인이 꼭 필요합니다!**
> GitHub 웹사이트에 끌어다 놓을 때 숨김 폴더(`.github`)가 빠질 수 있습니다.
> 저장소에 `.github/workflows/build-apk.yml` 파일이 보이지 않으면, GitHub 웹에서
> **Add file → Create new file**을 누르고, 파일 이름 칸에 아래처럼 입력하세요. (슬래시 `/`를 치면 폴더가 자동으로 만들어집니다)
>
> ```
> .github/workflows/build-apk.yml
> ```
>
> 그다음 이 프로젝트의 `.github/workflows/build-apk.yml` 파일 내용을 그대로 복사해서 붙여넣고 **Commit changes**를 누르면 됩니다.

---

## 2. GitHub Actions로 APK 만들기

1. 저장소 위쪽의 **Actions** 탭을 누릅니다.
2. 왼쪽에 **Build VoicePilot APK**가 보이면 클릭합니다. (안 보이면 Actions를 쓰도록 허용하는 버튼을 눌러 주세요)
3. 파일을 올리면 자동으로 빌드가 시작됩니다. 직접 다시 돌리고 싶으면 **Run workflow** → **Run workflow**를 누릅니다.
4. 노란색 동그라미(빌드 중) → 초록색 체크(성공)로 바뀌면 끝입니다. (보통 3~6분)
5. 빨간색 X(실패)가 나오면, 그 줄을 눌러 **build-apk → 디버그 APK 빌드** 단계의 빨간 줄 내용을 확인하세요. (아래 [6. 안 될 때 해결 방법](#6-안-될-때-해결-방법) 참고)

---

## 3. APK 내려받아 폰에 설치하기

1. 성공한 빌드 화면 맨 아래 **Artifacts** 칸에 있는 **VoicePilot-debug-apk**를 눌러 내려받습니다.
   → `VoicePilot-debug-apk.zip` 파일이 받아집니다.
2. 압축을 풀면 안에 있는 **`app-debug.apk`** 가 설치할 파일입니다.
   (이름이 `app-debug.apk`로 되어 있으니, 폰에 보내기 전에 파일 이름을 `VoicePilot-1단계.apk`처럼 바꿔 두면 찾기 쉽습니다)
3. 이 파일을 폰으로 옮깁니다. (카카오톡/드라이브/이메일/USB 등 편한 방법으로)
4. 폰의 **파일** 앱에서 APK를 눌러 설치합니다.
   - "출처를 알 수 없는 앱 설치"가 막혀 있으면 **설정 → 허용**을 눌러 주세요.
   - Play 프로텍트 경고가 나오면 **설치** 또는 **무시하고 설치**를 누르면 됩니다. (내가 직접 만든 디버그용 앱입니다)

> 폰 브라우저에서 GitHub에 로그인해 직접 내려받아도 됩니다. (Actions → 빌드 결과 → Artifacts)

---

## 4. 권한 4가지 켜기

폰에서 **VoicePilot** 앱을 엽니다. 위에서부터 4가지 카드가 있습니다. 카드마다 초록색 ✅가 나올 때까지 차례로 켜 주세요.

| 순서 | 권한 | 어떻게 켜나요 | 결과 |
|---|---|---|---|
| 1 | **다른 앱 위에 표시** | 카드의 "다른 앱 위에 표시 설정 열기" 버튼 → 목록에서 **VoicePilot**을 찾아 켜기 → 뒤로 가기 | 상태: 켜짐 ✅ |
| 2 | **접근성 서비스** | "접근성 설정 열기" 버튼 → **설치된 앱**(또는 사용 중인 서비스) → **VoicePilot 화면 읽기·터치** → 켜기 → 경고창에서 **허용** | 상태: 켜짐 ✅ |
| 3 | **마이크 · 알림** | "마이크 · 알림 권한 요청" 버튼 → 두 번 나오는 창에서 **허용** | 마이크: 허용 ✅  알림: 허용 ✅ |
| 4 | **화면 캡처** | "화면 캡처 1회 테스트" 버튼 → **전체 화면 공유**(또는 전체 화면) 선택 → **지금 시작** | 로그에 "화면 캡처 성공: 1080 x 2400 px …" |

> 화면 캡처는 안드로이드 보안 규칙 때문에 누를 때마다 매번 동의 창이 뜹니다. 정상입니다.
> 1단계에서는 첫 프레임 1장만 확인하고 바로 스스로 꺼집니다.

### VoicePilot 화면 위로 돌아오기

접근성 설정이나 다른 앱에 갔다가 돌아올 때는 최근 앱(왼쪽 아래 Ⅲ 또는 위로 밀기)에서 **VoicePilot**을 선택하면 됩니다.

---

## 5. 동작 확인하기

1. **접근성 UI 트리 읽기 테스트**: 메인 화면의 "지금 화면 UI 읽기" 버튼을 누릅니다.
   → "현재 화면 UI 요소: N개 (패키지: com.jihoon.voicepilot …)" 와 함께 버튼·글자·좌표 목록이 나오고, 아래 "실행 로그"에도 남습니다.
2. **플로팅 컨트롤러**: 메인 화면의 "플로팅 컨트롤러 시작"을 누르면 화면 위에 작은 창이 뜹니다.
   - 제목 부분(⠿ VoicePilot)을 끌면 위치를 옮길 수 있습니다.
   - 다른 앱(예: 설정, 크롬)을 연 상태에서 **UI 스캔**을 누르면 → 그 앱 화면의 버튼·글자 목록이 나오고 로그에도 저장됩니다. (메인 화면으로 돌아와 "새로고침"을 누르면 전체 로그를 볼 수 있습니다)
   - 빨간 **정지** 버튼을 누르면 플로팅 창과 화면 캡처가 모두 꺼집니다.
3. 로그는 폰에서 `adb logcat -s VoicePilot` 로도 볼 수 있습니다.

---

## 6. 안 될 때 해결 방법

| 증상 | 해결 방법 |
|---|---|
| Actions 탭에 **Build VoicePilot APK**가 없음 | `.github/workflows/build-apk.yml` 파일이 저장소에 없는 것입니다. 위 [1번의 ⚠️ 안내](#1-github에-올리기)대로 GitHub 웹에서 파일을 직접 만드세요. |
| Actions가 빨간 X로 실패 | 실패한 빌드 → **build-apk** → **디버그 APK 빌드** 단계를 펼쳐 빨간 글씨를 확인하세요. 대부분 `.github/workflows/build-apk.yml` 누락이거나, 파일 내용이 일부 빠진 경우입니다. |
| "Artifacts"가 안 보임 | 빌드가 아직 끝나지 않았거나 실패한 것입니다. 초록 체크가 뜬 빌드 화면 맨 아래를 확인하세요. |
| 앱 설치가 안 됨 | "출처를 알 수 없는 앱 설치"를 허용했는지 확인하세요. 이미 같은 앱을 설치했다면 삭제 후 다시 설치합니다. |
| 접근성 목록에 VoicePilot이 안 보임 | 앱을 한 번 실행했다가 다시 설정 → 접근성 → 설치된 앱에 들어가 보세요. 그래도 없으면 폰을 재부팅해 보세요. |
| 플로팅 창이 안 뜸 | 1번 "다른 앱 위에 표시"가 켜짐 ✅인지 확인하세요. 알림 권한(3번)이 꺼져 있으면 알림이 안 보일 수 있습니다. |
| 화면 캡처가 실패함 | 1번·3번 권한을 먼저 켜고, 동의 창에서 **전체 화면**을 고른 뒤 **지금 시작**을 누르세요. Android 14 이상은 매번 동의 창이 뜹니다. |
| UI 스캔 결과가 "접근성 서비스가 꺼져 있어…" | 2번 접근성 서비스가 켜짐 ✅인지 확인하고, 껐다가 다시 켜 보세요. |

---

## 7. 폴더 구조

```
android-voice-pilot/
├─ .github/workflows/build-apk.yml      ← GitHub Actions 자동 APK 빌드
├─ build.gradle.kts                     ← 플러그인 버전 (AGP 8.7.3, Kotlin 2.0.21)
├─ settings.gradle.kts
├─ gradle.properties
├─ README.md
└─ app/
   ├─ build.gradle.kts                  ← 패키지명, minSdk 33, targetSdk 35, compileSdk 35
   └─ src/main/
      ├─ AndroidManifest.xml            ← 권한 6개 + 서비스 3개 + MainActivity 등록
      ├─ java/com/jihoon/voicepilot/
      │  ├─ MainActivity.kt                     ← 권한 상태/테스트 버튼 화면
      │  ├─ VoicePilotAccessibilityService.kt   ← 화면 읽기(dumpUiTree) + 터치/스와이프
      │  ├─ FloatingOverlayService.kt           ← 드래그 플로팅 창 (UI 스캔 / 정지)
      │  ├─ ScreenCaptureService.kt             ← MediaProjection 1프레임 테스트
      │  └─ VoicePilotLog.kt                    ← 최근 로그 보관
      └─ res/
         ├─ layout/activity_main.xml, overlay_floating.xml
         ├─ values/strings.xml              ← 영어 (기본·전 세계 폴백)
         ├─ values-ko/strings.xml           ← 한국어
         ├─ values-ja/strings.xml           ← 일본어
         ├─ xml/accessibility_service_config.xml
         ├─ drawable/… , mipmap-anydpi-v26/ic_launcher.xml
         └─ values/colors.xml, themes.xml
```

### 다음 단계(2단계 예고)

- `VoicePilotAccessibilityService`의 `clickAt`, `swipe`, `performGlobalHome`, `performGlobalBack`은 이미 만들어져 있습니다.
- 2단계에서 플로팅 "정지" 버튼·로컬 소리 감지(박수 등)·음성 명령과 자동 조작을 연결합니다.
- 3단계: Gemini API 키 연결.
- 4단계: Gemini Live API(WebSocket)로 실시간 음성·화면 전송 + 자동 조작 루프 완성.
