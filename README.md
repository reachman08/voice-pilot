# DaonVoice · 0.7.2 (호출어 1탭 토글 · 8초 명령 대기 · 오타 보정 · 미래형 아이콘)

말로 폰을 조작하는 안드로이드 비서 앱 **DaonVoice**(예전 이름 NoahVoice·VoicePilot)입니다.
**0.7.2**에서는 ① 메인 화면 맨 위에 **호출어 1탭 ON/OFF 버튼**(`호출어("다온") 없이 바로 듣기` ↔ `"다온" 부를 때만 듣기`)을 넣어 설정 스위치와 양방향 동기화하고 기본값은 호출어 없이 바로 듣기(OFF)로 유지합니다. 호출어 모드 때문에 무시된 말은 알약에 `메인 화면 버튼으로 호출어 모드 끄기` 안내를 띄우고, 사용자가 설정에서 켜 둔 값은 강제로 바꾸지 않습니다. ② **호출어 8초 명령 대기(무장)**: `다온아`처럼 호출어만 말하고 멈춰도 조용히 버리지 않고(WAKE_WORD_ONLY) 초록 알약 `🟢 듣는 중 — 말씀하세요 (8초)`를 띄운 뒤, 8초 안에 말한 다음 명령을 호출어 모드에서도 그대로 받습니다(로그 `호출어 감지 → 8초간 명령 대기 (들린 말: 다온아)`). ③ **Whisper 한국어 끝음절 오인식 보정**: `유튜브 열어중/열어죠/열어주/열러줘/여려줘/여로줘` → `열어줘`, `틀어중/틀어죠` → `틀어줘`, `꺼중/꺼죠` → `꺼줘`, `켜중/켜죠` → `켜줘`, `해중/해죠` → `해줘`, `보여중/보여죠` → `보여줘`를 문장 끝의 안전한 명령 어미에서만 보수적으로 고쳐 `유튜브 열어중`이 YouTube를 바로 열게 했습니다. 앱 열기 실패는 친절한 안내로 바뀌고 앱은 종료되지 않습니다. ④ **미래형 앱 아이콘**: 두꺼운 흰 테두리를 없애고 깊은 흑요석-인디고 라디얼 배경(#060A18→#0F1A38) 위에 시안→일렉트릭 바이올렛 홀로그램 궤도 링과 빛나는 음성 파형 코어를 올린 풀블리드 적응형 아이콘으로 바꿨습니다. ⑤ **APK 파일 이름에 버전 표시**: `releases/DaonVoice-v0.7.2.apk`로 배포하고 자동 업데이트 주소도 이 파일을 가리킵니다(예전 `DaonVoice-app-debug.apk` 등 링크도 같은 바이트로 유지).
**0.7.1**에서는 ① 메인 화면 맨 위에 **음성 출력 1탭 ON/OFF 버튼**(`🔊 음성 출력 켜짐 / 🔇 음성 출력 꺼짐 (무음)`)을 넣어 한 번 누르면 모든 소리(TTS·Live 오디오·안내·오류 알림)를 끄거나 켜고, 끄는 순간 읽던 소리를 즉시 멈춥니다(플로팅 패널에도 같은 버튼, 설정 스위치와 양방향 동기화, 기본값 꺼짐 유지). ② 실제 폰 로그에서 Whisper 가 **"유튜브 홈으로,"** 를 정확히 받아썼는데도 미디어 재생 중이라는 이유로 '배경 미디어/잡음'으로 버리던 버그를 고쳤습니다 — 끝 문장부호를 떼고 단일 명령을 먼저 확인, `<앱> 홈으로` 전용 `app_home` 동작 추가(앱 안이면 홈 탭 클릭, 아니면 앱 열기), '명령처럼 생긴 말'은 미디어 중에도 AI 로 넘김, 무시 이유 코드(`MEDIA_SPEECH`/`NO_WAKE_WORD`)를 로그·알약에 표시. ③ Whisper 힌트에 호출어 '다온' 계열과 짧은 명령을 추가하고, '다운·다원·타온' 오인식 호출어(뒤에 알려진 명령이 올 때만)를 인정하며, VAD 끝 무음 500→750ms·소음 배수 완화·조용한 짧은 발화가 '클릭'으로 버려지지 않게 조정했습니다. ④ '들린 말: …'과 소리를 버린 이유를 실행 로그와 상단 알약/메인 화면에 바로 보여 줍니다. ⑤ 10분 자동 종료가 말을 듣거나 처리하는 중에 겹치면 그 턴이 끝난 뒤로 미룹니다.
**0.7.0**에서는 앱 이름을 **DaonVoice** 로 바꾸고(화면·알림·런처 이름·프롬프트 전부, 패키지 `com.jihoon.voicepilot`·서명 키·저장된 API 키·설정은 그대로라 덮어쓰기 설치됩니다) 예전 NoahVoice v0.6.5에서 이어서 네 가지를 더했습니다. ① **호출어 '다온'**: `다온`·`다온아`·`다온님`·`다온보이스`·`헤이 다온`·`오케이 다온`, `Daon`·`Hey Daon`·`OK Daon`·`DaonVoice`, `ダオン`·`ねえダオン`·`ダオンボイス` 를 새 기본 호출어로 넣고, 예전 호출어 `노아`·`노아야`·`노아님`·`노아보이스`·`헤이 노아`·`오케이 노아`, `Noah`·`Hey Noah`·`OK Noah`·`NoahVoice`, `ノア`·`ねえノア`·`ノアボイス` 도 근육 기억이 끊기지 않게 보조로 계속 인정합니다. 설정 토글·안내·AI 지시문도 '다온'으로 바꿨습니다. ② **KaiVoice 인계 수신기 (`NOAHVOICE-2` 계약 v1)**: `com.jihoon.voicepilot.action.HANDOFF` 브로드캐스트를 받아 `app_name`(String)·`reason`(`인식 실패`/`매칭 실패`/`오류`)·`heard_text`(trim 후 200자 이하로 제한) 필수 extras를 엄격히 검사하고, 선택 extras `timestamp_ms`(지금과 5초 이내일 때만)·`lang`(`ko`/`ja`/`en`/`auto`)·`handoff_id`(최근 64개 LRU 로 같은 인계의 무한 왕복을 막음)를 확인합니다. 받아들인 인계는 **5초 쿨다운**을 두고 실행 로그·최근 인계 1건 저장·알림으로 남깁니다. 보낸 앱은 Android 14(API 34)+ 에서 `getSentFromUid()`/`getSentFromPackage()` 로 `com.kaivoice.app` allowlist 를 검사합니다(Android 13 은 시스템이 보낸 앱을 알려 주지 않아 extras 계약 검사만 적용되는 한계가 있습니다). ③ **로컬 오류 기록**: 앱이 처리되지 않은 예외로 닫히기 직전에 `files/last_crash.txt` 에 시각·버전·기기·스레드·스택을 **이 기기 안에만** 저장하고 원래 기본 처리기로 그대로 넘깁니다. 설정 화면의 **"로컬 오류 기록 (최근 1건)"** 카드에서 **복사**하거나 다른 앱으로 **공유·내보내기** 할 수 있으며 어디로도 자동 전송하지 않습니다. ④ 0.6.5의 4겹 소음·유튜브 대화 차단, 15칸 도트 이퀄라이저 알약, Gemini·Groq 번갈아 쓰기, 잠금화면 미디어 제어, 앱별 프로필은 그대로입니다.

0.6.5에서는 지훈님의 요청("주변 소음과 유튜브에서 나오는 대화·말소리 청취 차단")에 맞춰 **4겹 소음·유튜브 대화 차단 센서**를 넣었습니다. ① **하드웨어 소음 억제(NoiseSuppressor)·에코 제거(AcousticEchoCanceler)**를 `주변 소음 · 유튜브 대화 차단`(기본 켜짐)일 때 `AudioRecord.audioSessionId` 에 붙이고, 실제 연결 결과(`NS=on/off, AEC=on/off, AGC=on/off`)를 실행 로그에 남깁니다. ② **적응형 소음 바닥 + 근접 발화 게이트**: 비발화 구간에서 소음 바닥을 천천히 올리고 적당히 빠르게 내리며 따라가고, `AudioManager.isMusicActive` 가 켜져 있으면 발화 임계값을 `max(기본, 소음 바닥×2.2)` 로 올려 멀리서 나는 스피커 소리는 못 넘고 가까운 목소리만 통과시킵니다(미디어 없을 때 ×1.65). 평평한 팬·모터 소리는 crest(peak/mean) 검사로, 똑똑/쿵 하고 짧게 튀는 소리는 활성 프레임 수로 걸러 Whisper 로 보내지 않고, 미디어 재생 중에는 최대 발화 길이를 **3.5초**로 제한합니다. ③ **호출어 게이트 + 유튜브 대사 필터**: 받아쓴 말이 호출어(노아·노아야·노아님·노아보이스·헤이 노아·오케이 노아·Noah·Hey Noah·OK Noah·NoahVoice·ノア·ねえノア·ノアボイス)로 시작하면 호출어를 떼어 내고 단일 명령은 즉답·자유 발화는 AI로 넘기며, 호출어 없이도 일시정지·재생·멈춰·뒤로 가·스킵·다음 곡·이전 곡·스크롤·앱 열기 같은 알려진 단일 명령은 유튜브 소리 위에서도 즉답합니다. 미디어 재생 중(또는 `호출어("노아")로만 실행` 설정이 켜짐)인데 호출어도 없고 알려진 명령도 아니면 **Gemini/Groq AI를 부르지 않고 말풍선·소리·액션 없이 조용히 버린 뒤 0.8초 보정 대기 없이 바로 다시 듣습니다**. ④ **설정 2개**: 메인 화면 4단계 카드에 `주변 소음 · 유튜브 대화 차단`(기본 켜짐)과 `호출어("노아")로만 실행`(기본 꺼짐 — 미디어가 없어도 호출어로 시작하는 말만 AI로 전달)을 en/ko/ja 로 추가했습니다. v0.6.4와 같은 로컬 디버그 서명 키로 빌드해 그대로 덮어쓰기 설치됩니다.

0.6.4에서는 세 가지를 정밀하게 다듬었습니다. **다이나믹 아일랜드 응답 알약**은 0.6.1의 30dp(조금 두꺼움)와 0.6.2의 24dp(조금 얇음) 사이의 **27.5dp** 로 맞춰 위아래 5dp·좌우 11dp·상태 점 5.5dp·본문 11.5sp·제공자 표시 9sp 로 살짝 두툼해졌습니다(최대 폭 88%·최대 2줄·카메라 구멍 아래 +2dp·순수 피치 블랙 #000000 유지). **음성 반응속도**는 VAD 종료 무음 기준을 750ms → **500ms** 로 줄이고(내장 기본값 1200ms → 500ms, `releases/config.json` 의 `vadSilenceMs` 750 → 500), 발화 피크 급하강 종료 700ms → 450ms·최소 발화 180ms → 140ms·최소 길이 300ms → 240ms·응답 후 에코 여유 350ms → 250ms·자율 루프 재확인 450ms → 350ms·말풍선 읽기 여유 0.8~2.6초 → 0.6~2.0초로 다듬었으며 Groq Whisper 받아쓰기 연결 타임아웃을 15초 → 5초·읽기 30초 → 15초 로 줄여 더 빠르게 즉답합니다. **떠 있는 직사각형 이퀄라이저 아이콘**은 66×58dp → **54×48dp**(약 18% 작게, 모서리 19dp → 16dp, 상태 점 3.8dp → 3.2dp)로 줄이면서 15열 초록 점 행렬·세로 애니메이션·아래 반사·오른쪽 위 4색 상태 점·48dp 터치 영역은 그대로 유지했습니다.

0.6.3에서는 **휴대폰이 잠겨 있거나 화면이 꺼져 있어도** 유튜브 PIP·음악 플레이어를 말로 조작할 수 있도록 `KeyguardManager.isKeyguardLocked` / `PowerManager.isInteractive` 를 먼저 확인합니다. 잠금·화면 꺼짐 상태에서는 앱 프로필(쇼츠·릴스·틱톡 가운데 탭, 위/아래 스와이프 등)과 상관없이 **항상 OS 미디어 키**(`AudioManager.dispatchMediaKeyEvent`)와 OS 음량(`AudioManager.adjustStreamVolume`)만 보내고, 잠금 화면에서 화면 탭·스와이프는 절대 시도하지 않습니다. 핸즈프리 중에는 화면 꺼짐·잠금 해제 알림을 감시해 `PARTIAL_WAKE_LOCK` 을 계속 유지합니다. 또한 **"뒤로 가" 음성 인식**을 강화해 `뒤로`, `뒤로 가`, `뒤로가`, `뒤로 가줘`, `뒤로 가기`, `뒤로가기`, `뒤로 돌아가`, `이전 화면`, `전 화면`, `이전으로`, `back`, `go back`, `back please`, `戻って`, `戻る`, `前の画面`, `ひとつ戻る` 를 모두 `{"type":"back"}`(이전 화면)으로 즉답하고, `이전 곡·이전 노래·이전 음악·이전 영상·전 곡·전 영상·previous·prev·前の曲·前の動画` 는 `{"type":"media_previous"}`(이전 곡/영상), `다음 곡·다음 노래·다음 음악·다음 영상·넘겨·next·next song·next video` 는 `{"type":"media_next"}` 로 분명하게 나눕니다. Groq Whisper 힌트(ko·auto·ja)와 Gemini·Groq 프롬프트에도 같은 구분 규칙을 넣었습니다. 참고로 YouTube 의 PIP·백그라운드 재생 자체는 YouTube Premium(또는 YouTube 백그라운드 재생 허용)이 필요하며, NoahVoice 는 잠금 상태에서도 OS 재생/일시정지/다음/이전 명령을 깨끗하게 보냅니다.

0.6.2에서는 **앱마다 특성에 맞게 동작**하도록 `AppContextProfile` 이 지금 화면의 앱을 자동으로 분류합니다. **YouTube Shorts·Instagram Reels·TikTok**(세로 숏폼 피드)에서는 "일시정지"·"재생"이 영상 가운데를 직접 탭하고(누르는 자리에 커서 표시), "다음 영상"은 위로 스와이프, "이전 영상"은 아래로 스와이프하며, "광고 건너뛰기"는 화면의 건너뛰기/Skip 버튼을 먼저 찾아 누릅니다. **일반 YouTube 동영상**은 OS 미디어 키로 재생/일시정지하고 광고 건너뛰기는 "건너뛰기·Skip·スキップ" 버튼을 먼저 찾아 누르며(없으면 10초 빨리감기), **Spotify·YouTube Music·Apple Music·Samsung Music·MelOn·Genie·LINE Music·팟캐스트**는 OS 미디어 키로 재생/일시정지·다음/이전을 하고(화면 꺼짐도 동작), 그 밖의 앱은 화면에 맞는 일반 동작을 하며 AI 프롬프트에 `[AppProfile: GENERAL_APP]` 안내를 붙입니다. 또한 Gemini·Groq 모드와 상관없이 **Groq Whisper 로 먼저 받아써** "일시정지"·"쇼츠 멈춰"·"스킵" 같은 단순 명령을 0.5초 안팎에 즉시 실행하고(받아쓴 말이 명령이 아니면 Gemini/Groq 로 그대로 전달), 다이나믹 아일랜드 응답 알약은 한 줄 **24dp** · 화면 폭 **88%** · **11sp** · 최대 **2줄** · 순수 피치 블랙(#000000) · 카메라 구멍 아래 끝 + 2dp 로 더 얇아졌습니다. 앱·알림·접근성 서비스 이름은 모두 **NoahVoice** 이고, APK 파일 이름도 `NoahVoice-app-debug.apk` 로 제공합니다(기존 `VoicePilot-app-debug.apk` 링크도 계속 유효).
0.6.1에서는 화면 맨 위 응답 말풍선인 **다이나믹 아일랜드 알약을 아이폰처럼 초슬림**으로 다듬었습니다. 순수 피치 블랙(#000000) 몸통에 눈에 띄지 않을 만큼 옅은 헤어라인(#14FFFFFF)만 남기고, 전면 카메라 펀치홀 **바로 아래(구멍 아래 끝 + 2.5dp)**에 상태 표시줄과 나란히 바짝 붙입니다. 한 줄 답변은 높이 30dp 안팎의 납작한 반원 알약(좌우 여백 12dp · 6dp 상태 점 · 아주 작은 한 글자 제공자 표시 G/Q · 12sp 흰색 글자)이고, 두세 줄 답변은 화면 폭 84%까지 부드럽게 넓어지며 위아래 6dp 여백만 남기고 꼭 필요한 만큼만 커집니다(최대 3줄). 카메라 구멍 점에서 알약으로 감속 스프링처럼 쏙 커지고, 닫힐 때는 카메라 구멍 쪽으로 빨려 들어갑니다(프레임마다 레이아웃 갱신 없이 다시 그리기만).

0.6.0에서는 오브시디언→미드나이트 인디고 유리 배경에 아이스 화이트→시안→틸(#38BDF8→#2DD4BF)의 **빛나는 보이스 오브 링 + 음성 파형 리본**을 올린 새 적응형 런처 아이콘으로 완전히 바꾸고, 명령 언어 auto 일 때 Whisper 가 **한국어·일본어·영어·중국어·스페인어 등 어떤 언어든 자동 감지**해 그 언어 그대로 받아쓰고 답하게 했습니다(유튜브 재생 중에도 다른 언어·섞인 말 명령을 실행, 발화 중 미디어 duck 은 20초 자동 해제). 카메라로 비춘 **간판·메뉴·가게가 맛집인지 확인**(`check_place` Google Search 그라운딩 → 다이나믹 아일랜드 말풍선에 '가게명 · 평점/평판 요약', 실패 시 `search_map` 으로 Google Maps 자동 대체, `search_map` 은 geo: 인텐트 → 웹 지도 → 구글 검색 폴백)하고, 자율 재확인 루프를 **3턴→6턴**으로 늘려 Joyride 식 다단계 흐름(카메라→간판→지도→가게 확인 / 편집→필터→보정→저장 / 새 프로젝트→최근 영상 불러오기→자막 추가→잘라내기→재생)을 끝까지 마칩니다. 새 미세 조작 액션 `drag_pct`(350ms 정규화 좌표 드래그), `pinch_zoom`(두 손가락 핀치 인/아웃), `clipboard_copy`/`clipboard_paste`, `split_screen`, `screen_capture`, `open_camera`, `take_photo`, `open_gallery`, `open_map` 과 로컬 즉답 명령(분할 화면·화면 캡처·카메라 열어·구글 맵 열어·복사해·붙여넣어·줌인·줌아웃)을 추가했습니다.

0.5.8에서는 유튜브에서 영상을 지나치지 않도록 **조금만 내리고 조금만 올리는 스크롤**(`scroll_down_small`·`scroll_up_small`, 화면 높이의 약 30%를 360ms 동안 천천히)을 더했고, 유튜브에서 **광고를 피해 일반 영상만 클릭**하도록 UI 트리의 스폰서 카드에 `[AD-SKIP]` 표시를 붙이고 Gemini·Groq 규칙을 강화했습니다. 앱 아이콘도 깊은 차콜 바탕에 에메랄드 점 행렬 이퀄라이저와 상태 점이 빛나는 적응형 벡터 아이콘으로 바꿨습니다.

0.5.7에서는 말로 지시하면 누르는 자리로 **순간이동하는 커서**가 나타나고, 한국어·영어·일본어 음성 명령 인식을 한층 더 다듬었습니다. 화면을 조작할 때마다 작고 또렷한(세로 약 23dp) 흰색 화살표 커서가 목표 위치로 즉시 이동해 클릭 리플(14→32dp, 280ms)을 보여 주고, 스크롤("아래로 내려"·"위로 올려")은 시작점에서 손가락이 움직이는 방향을 따라 초록 궤적과 화살촉으로 미끄러져 방향을 한눈에 확인할 수 있습니다. 커서 창은 `FLAG_NOT_TOUCHABLE` 에 투명도 0.78 인 오버레이라 실제 터치나 접근성 제스처를 절대 가로막지 않고, 약 1.8초 뒤 부드럽게 사라집니다. 음성은 Groq Whisper 받아쓰기에 한국어 명령 힌트(유튜브·재생·일시정지·아래로 내려·위로 올려 등)를 넣어 더 정확해졌고, 받아쓴 말이 단순한 명령 하나와 정확히 맞으면 AI 채팅 호출 없이 즉시 실행합니다(예: "유튜브 열어"→앱 열기, "아래로 내려"→`scroll_down`, "위로 올려"→`scroll_up`, "일시정지/멈춰/정지해"→`media_pause`, "재생해/틀어줘/계속 재생"→`media_play`). "유튜브 열어서 아래로 내려" 같은 복합 명령은 AI가 2턴으로 끝까지 처리하도록 규칙을 강화했습니다.

0.5.6에서는 말로 지시했을 때 **기본은 소리로 대답하지 않고**(주변에 피해를 주지 않도록), 화면 맨 위 전면 카메라 구멍에 최대한 붙는 **다이나믹 아일랜드 스타일의 검은 응답 알약**에 글로만 답합니다. 알약은 카메라 구멍에서 쏙 나타났다가 구멍 속으로 빨려 들어가듯 사라지고, 8초(긴 글은 최대 12초) 뒤 자동으로 닫히며 탭하면 바로 닫힙니다. 앞쪽 상태 점은 듣기=초록 · 처리·응답=파랑 · 경고=주황 · 정지=빨강, 헤더에 `Gemini`/`Groq` 라벨, 본문은 흰색 14sp 최대 4줄입니다. 소리로도 듣고 싶을 때만 메인 화면 4단계 카드의 **"음성으로 대답하기 (기본 꺼짐)"** 스위치를 켜세요. 접힌 NV 버블의 15열 점 행렬 이퀄라이저도 **세로로 쭉쭉 위아래로** 출렁이도록 키웠습니다(위 8줄 · 아래 6줄 거울 반사, 작은 목소리도 최대 8줄까지, 듣기=숨쉬는 리플 · 생각·동작=흐르는 세로 물결 · 꺼짐=잔잔한 기본 물결).

5.0에서는 특정 앱·스크롤 명령에 묶이지 않는 **진정한 범용 폰 제어 에이전트**가 됩니다. "앞에 보이는 영상 화면 크게 해줘"처럼 한 번의 명령으로 끝나지 않는 일은 AI가 **동작 → 화면 다시 확인 → 다음 동작**을 스스로 반복(최대 3턴)합니다. 버튼은 글자·설명으로 찾아 누르고(`click_text`), 좌표는 0~1000 비율(`click_pct`)로 계산해 스크린샷 해상도와 상관없이 정확합니다. 설정 화면(`open_settings`)과 웹사이트·검색(`open_url`)도 말로 바로 엽니다. 패널을 접어 NV 버블만 떠 있어도 AI가 대답하면 **화면 맨 위 카메라 펀치홀 아래 다이나믹 아일랜드 알약**에 질문과 대답이 글로 나타납니다.

4.3에서는 **화면이 꺼진 잠금 상태에서도** 말만으로 유튜브 PIP·음악 플레이어를 조작(재생·일시정지·다음/이전 곡·소리 키우기/줄이기/음소거)할 수 있고, 4단계 카드의 **호출어 모드**를 켜면 말 앞에 **"노아"** 를 붙인 명령에만 반응합니다. 핸즈프리 중에는 CPU·마이크가 꺼지지 않도록 `PARTIAL_WAKE_LOCK` 을 유지하고, 메인 화면에서 **배터리 제한 없음 설정**으로 바로 갈 수 있습니다.

4.2에서는 **앱을 다시 설치하지 않아도** GitHub의 `releases/config.json` 으로 Gemini 규칙·앱 별칭·VAD 기본값을 원격 업데이트하고, 앱 안에서 새 버전을 확인해 바로 내려받아 설치할 수 있습니다.
한 번 핸즈프리 모드를 켜 두면 **버튼을 또 누르지 않아도 말만 하면** 알아듣고, 화면을 보고,
폰을 조작(터치·스크롤·입력·앱 실행·뒤로·홈)하며 말로 대답합니다.

PC에 Android Studio를 설치하지 않아도, **GitHub에 올리면 GitHub Actions가 자동으로 APK를 만들어 줍니다.**

- 패키지 이름: `com.jihoon.voicepilot`
- 지원 안드로이드: **Android 13(API 33) 이상**
- 빌드: GitHub Actions (Java 17 + Gradle 8.10.2) → `gradle assembleDebug` → `app-debug.apk`
- 버전: **versionCode 25 / versionName 0.7.2**
- 앱 이름: **DaonVoice** (예전 이름 NoahVoice·VoicePilot · 패키지 이름은 `com.jihoon.voicepilot` 그대로 · 최신 APK는 `releases/DaonVoice-v0.7.2.apk` 이고 `releases/DaonVoice-app-debug.apk`·`releases/NoahVoice-app-debug.apk`·`releases/VoicePilot-app-debug.apk` 도 같은 파일로 계속 제공)
- 최신 APK 바로 받기: [releases/DaonVoice-v0.7.2.apk](https://github.com/reachman08/voice-pilot/raw/main/releases/DaonVoice-v0.7.2.apk) · [releases/DaonVoice-app-debug.apk](https://github.com/reachman08/voice-pilot/raw/main/releases/DaonVoice-app-debug.apk) · [releases/NoahVoice-app-debug.apk](https://github.com/reachman08/voice-pilot/raw/main/releases/NoahVoice-app-debug.apk) · [releases/VoicePilot-app-debug.apk](https://github.com/reachman08/voice-pilot/raw/main/releases/VoicePilot-app-debug.apk) (모두 같은 파일)
- 원격 규칙·설정(앱이 시작할 때 자동으로 읽음): [releases/config.json](https://github.com/reachman08/voice-pilot/raw/main/releases/config.json)

---

## 0.7.2 변경 사항 (호출어 1탭 토글 · 8초 명령 대기 · 오타 보정 · 미래형 아이콘)

| 항목 | 파일 | 내용 |
|---|---|---|
| 호출어 1탭 ON/OFF 버튼 (메인 화면) | `activity_main.xml`, `MainActivity.kt`, `values*/strings.xml` | 음성 출력 버튼 바로 아래에 큰 `btnWakeWordOnlyToggle`(>=56dp) 추가. 꺼짐(기본) 초록 `호출어("다온") 없이 바로 듣기`, 켜짐 주황 `"다온" 부를 때만 듣기`. 설정의 `호출어("다온")로만 실행` 스위치와 같은 `wake_word_only_enabled` 값을 양방향 공유하고 `onResume` 에서도 다시 맞춤. 기본값은 꺼짐(호출어 없이 바로 듣기)이고 사용자가 켜 둔 값은 강제로 바꾸지 않습니다. |
| 호출어 8초 명령 대기(무장) | `LocalCommandMatcher.kt`(`WakeWordArm`, `VoiceDecision.ArmWake`), `AiRouter.kt`, `HandsFreeSessionManager.kt`, `GeminiClient.kt`, `FloatingOverlayService.kt` | `다온`·`다온아`·`다온님`·`Daon`·`ダオン`처럼 호출어만 말하고 멈추면 `Ignore(wake_only)` 대신 `ArmWake` → 8초 무장 창(`WINDOW_MS 8000`). 초록 알약 `🟢 듣는 중 — 말씀하세요 (8초)`, 로그 `호출어 감지 → 8초간 명령 대기 (들린 말: 다온아)`. 무장 중 다음 말은 `wake_word_only_enabled` 게이트와 미디어 대화 게이트를 건너뛰고 실행되며, 명령을 처리하거나 8초가 지나면 창을 닫고 상태 점을 원래 대기 색으로 되돌립니다. TTS 무음 유지. |
| Whisper 한국어 끝음절 보정 | `LocalCommandMatcher.kt`, `GroqClient.kt` | `normalize()` 에서 문장 맨 끝의 안전한 명령 어미만 보수적으로 교정: `열어중/열어주/열어죠/열어줘요/열러줘/여려줘/여로줘`→`열어줘`, `틀어중/틀어죠`→`틀어줘`, `꺼중/꺼죠`→`꺼줘`, `켜중/켜죠`→`켜줘`, `해중/해죠`→`해줘`, `보여중/보여죠`→`보여줘`. Whisper 힌트(ko/auto)에 `유튜브 열어줘` 추가. |
| 앱 열기 오류 안내 | `HandsFreeSessionManager.kt`, `values*/strings.xml` | `launch_app`/`app_home` 실행이 실패하면 `앱을 열지 못했어요. 앱 이름을 다시 말씀해 주세요.` 로 친절하게 안내하고 예외는 잡아 앱이 죽지 않습니다. |
| 호출어 모드 안내 | `HandsFreeSessionManager.kt`, `values*/strings.xml` | 호출어 모드 때문에 무시된 말(`NO_WAKE_WORD`)은 알약에 `메인 화면 버튼으로 호출어 모드 끄기`를 덧붙이고 세션당 한 번 팁 로그를 남깁니다. |
| 미래형 적응형 아이콘 | `mipmap-*/ic_launcher*.png`, `mipmap-anydpi-v26/ic_launcher*.xml`, `drawable/ic_launcher_monochrome.xml`, `values/colors.xml` | 흰 테두리 없이 풀블리드 흑요석-인디고 라디얼 배경(#060A18→#0F1A38) + 시안→일렉트릭 바이올렛 궤도 링 2겹 + 노드 + 빛나는 음성 파형 코어. 적응형 아이콘은 색 배경 + 고해상도 PNG 전경(mdpi~xxxhdpi), 레거시·원형 PNG도 함께 제공. 미리보기 `downloads/daonvoice-icon.png`(512×512). |
| 버전·배포 | `app/build.gradle.kts`, `releases/config.json`, `releases/DaonVoice-v0.7.2.apk` | `versionCode 25`, `versionName "0.7.2"`. `apkUrl` → `releases/DaonVoice-v0.7.2.apk`, `latestVersionCode 25`, `latestVersionName "0.7.2"`. 같은 로컬 디버그 서명 키(SHA-256 `c9d343f0…313ca`)로 덮어쓰기 설치. |
| 단위 검사 | `tmp_gate_test`(JVM harness) | 기존 402개 중 호출어만 말할 때의 동작 5건을 새 `ArmWake` 규칙으로 갱신 + 신규 47 = **449/449 통과**. 정확한 2단계(`다온아` → 8초 무장 → `유튜브 열어중` → `launch_app youtube`) 포함. |

---

## 0.7.1 변경 사항 (음성 출력 1탭 ON/OFF · 음성 인식 개선 · '유튜브 홈으로,' 버그 수정 · 인식 진단)

| 항목 | 파일 | 내용 |
|---|---|---|
| 음성 출력 1탭 ON/OFF (메인 화면 맨 위) | `activity_main.xml`, `MainActivity.kt`, `colors.xml`, `values*/strings.xml` | 제목·부제 바로 아래에 큰 `btnVoiceOutputToggle`(>=56dp 터치) 추가. 켜짐 초록 `🔊 음성 출력 켜짐 — 누르면 끄기`, 꺼짐 회색 `🔇 음성 출력 꺼짐 (무음) — 누르면 켜기`. 설정의 `음성으로 대답하기` 스위치와 같은 `voice_reply_enabled` 값을 양방향으로 공유하고 `onResume` 에서도 다시 맞춥니다. 기본값은 꺼짐(무음) 그대로, 덮어쓰기 설치 시 기존 선택 유지. |
| 음성 출력 1탭 ON/OFF (플로팅 패널) | `overlay_floating.xml`, `FloatingOverlayService.kt` | 패널에 `btnOverlayVoiceOutput`(>=48dp) 추가 — 핸즈프리 중에도 한 번에 끄고 켭니다. 패널을 펼칠 때마다 지금 설정으로 글자·색 갱신. |
| 모든 소리 즉시 차단 | `TtsSpeaker.kt`, `GeminiLiveClient.kt` | `TtsSpeaker.setVoiceOutputEnabled()` 가 설정 저장 + 끄는 순간 `stop()`. `speak()` 는 앱 Context 를 모르면 fail-closed. Live 모드 `AudioTrack` 재생 루프도 매 청크마다 설정을 확인해 꺼져 있으면 대기열을 비우고 즉시 무음. (답변·자율 턴·오류 알림·안내·종료 인사 모두 같은 게이트를 통과) |
| '유튜브 홈으로,' 오인식 차단 버그 수정 | `LocalCommandMatcher.kt`, `AiRouter.kt`, `GeminiClient.kt`, `HandsFreeSessionManager.kt` | 0.7.0 은 미디어 재생 중(`isMusicActive`)이고 단일 명령 표에 없으면 무조건 `Ignore(media-dialogue)` 했습니다. 이제 ① 끝 문장부호(`cleanTranscript`)를 떼고 단일 명령 확인 ② `<앱> 홈으로/홈화면/홈` → `app_home` 즉답 ③ `isCommandLike`(강한 명령 어미·목적지 ~로·앱 이름+동작·영어/일본어 명령)이면 미디어 중에도 `Freeform` 으로 AI 전달 ④ 무시 이유를 `MEDIA_SPEECH`/`NO_WAKE_WORD`/`WAKE_WORD_ONLY`/`EMPTY` 로 남김. `다음`·`이전` 단독 명령도 추가. |
| `app_home` 동작 | `ActionExecutor.kt`, `values*/strings.xml`, `releases/config.json` | 그 앱이 이미 화면에 있으면 앱 안의 `홈`/`Home`/`ホーム` 탭을 누르고, 아니면 앱을 엽니다. `extraPromptRules` 에 AI 용 `app_home` 규칙도 추가. |
| Whisper 힌트·호출어 오인식 | `GroqClient.kt`, `LocalCommandMatcher.kt` | 힌트에 `다온·다온아·다온보이스·다온님·헤이 다온`, `멈춰·일시정지·재생·다음·이전·뒤로·위로·아래로·열기·꺼·홈으로·유튜브 홈으로` 추가(ko/ja/auto). `다운·다원·타온·단온·당온`(+아/님)은 **구분 뒤에 알려진 명령이 올 때만** 호출어로 인정 — `다운로드 열어` 같은 말은 건드리지 않습니다. |
| VAD·게이트 완화 | `HandsFreeSessionManager.kt`, `AmbientSpeechGate.kt`, `RemoteConfigManager.kt`, `releases/config.json` | `vadSilenceMs` 기본 500→750ms, 상대 종료 450→600ms, 민감도 높음 400→550ms. 소음 배수 주변 1.65→1.55·미디어 2.2→1.9, 평평한 소음 crest 1.35→1.25. 활성 프레임 2개 이하라도 6프레임 초과 + 피크가 임계값 3배 미만이면 조용한 발화로 통과. 삼성 `VOICE_RECOGNITION` 소스에서는 하드웨어 `NoiseSuppressor`·`AEC` 를 건너뛰고(`NS=off(VR)` 로그) MIC 폴백에만 붙입니다. |
| 인식 진단 로그·알약 | `AiRouter.kt`, `HandsFreeSessionManager.kt`, `values*/strings.xml` | Whisper 성공 직후 `들린 말: … · [Whisper]` 로그. 버린 소리는 `소리 버림: <이유> (활성/전체 ms)` 로그 + 150ms 이상이면 `⚠ <이유> — 다시 말해 주세요` 를 알약·메인 화면에 잠깐 표시. 무시한 말은 `🔇 들린 말: … · 무시됨 (이유)` 로그·알약. |
| 10분 자동 종료 레이스 수정 | `HandsFreeSessionManager.kt` | 듣기·생각·말하기 중이면 10분 자동 종료를 5초씩 최대 6번(30초) 미루고 `10분 자동 종료 대기` 로그를 남깁니다. (실제 폰 로그 18:01:28 'Speech detected' 직후 종료가 겹쳐 방금 한 말이 버려지던 문제) |
| 단위 검사 | `tmp_gate_test`(JVM harness) | 기존 313 + 신규 89 = **402/402 통과** — `"유튜브 홈으로,"`(쉼표 포함)가 미디어 중에도 `Command(app_home)` 로 매칭·무시되지 않음, 문장부호 명령, 명령형 게이트, 대화 문장 여전히 무시, 오인식 호출어, 게이트 완화·`discardReason` 포함. |
| 버전·배포 | `app/build.gradle.kts`, `releases/config.json`, `releases/DaonVoice-app-debug.apk` | `versionCode 24`, `versionName "0.7.1"`. 같은 로컬 디버그 서명 키(SHA-256 `c9d343f0…313ca`)로 덮어쓰기 설치. lint 0 errors. |

---

## 0.7.0 변경 사항 (이름 변경 NoahVoice→DaonVoice · 호출어 '다온' · KaiVoice 인계 수신기 · 로컬 오류 기록)

| 항목 | 파일 | 내용 |
|---|---|---|
| 이름 변경 (보이는 이름만) | `values*/strings.xml`, `GeminiClient.kt`, `GeminiLiveClient.kt`, `GroqClient.kt`, `ActionExecutor.kt`, `AppUpdater.kt`, `IslandReplyOverlay.kt`, `CursorOverlay.kt` | 화면·알림·런처 라벨·접근성 서비스 이름·AI 시스템 프롬프트·앱 별칭(다온보이스·daonvoice·ダオンボイス)을 `NoahVoice` → **`DaonVoice`** 로 바꿨습니다. 패키지 `com.jihoon.voicepilot`, action `com.jihoon.voicepilot.action.HANDOFF`, SharedPreferences 이름, 로컬 디버그 서명 키는 **그대로**라 덮어쓰기 설치되고 저장된 Gemini·Groq 키와 설정이 유지됩니다. "다온보이스 꺼/종료", "daon voice off", "ダオンボイス終了" 도 핸즈프리 종료로 인정합니다. |
| 호출어 '다온' (예전 '노아' 보조 유지) | `LocalCommandMatcher.kt`, `GeminiPrefs.kt`, `values*/strings.xml`, `activity_main.xml` | `WAKE_PREFIX_COMPACT` 에 다온·다온아·다온님·다온보이스·헤이 다온·오케이 다온 / Daon·Hey Daon·OK Daon·DaonVoice·Daon voice / ダオン·ダオンや·ダオンさん·ダオンボイス·ねえダオン·ヘイダオン 을 새 기본 호출어로 추가하고, 노아·노아야·노아님·노아보이스·헤이 노아·오케이 노아 / Noah·Hey Noah·OK Noah·NoahVoice / ノア·ねえノア·ノアボイス 는 보조로 남겼습니다. 호출어 뒤 단일 명령은 즉답·자유 발화는 AI로 넘기는 `classifyVoice()` 흐름은 그대로입니다. 설정 토글·힌트·상태 문구와 Gemini/Groq/Live 호출어 지시문도 '다온'을 먼저 말합니다. |
| KaiVoice 인계 수신기 (계약 v1) | `HandoffContract.kt`(신규, 순수 Kotlin), `HandoffReceiver.kt`(신규), `AndroidManifest.xml` | `com.jihoon.voicepilot.action.HANDOFF` 를 받는 `<receiver android:exported="true">` 를 추가했습니다. `HandoffContract.validate()` 가 필수 extras `app_name`(빈 값 거부, 100자 상한)·`reason`(인식 실패/매칭 실패/오류만)·`heard_text`(trim 후 200자 상한, '인식 실패'일 때만 빈 값 허용)와 선택 extras `timestamp_ms`(±5초 이내)·`lang`(ko/ja/en/auto, 없으면 auto)·`handoff_id`(128자 상한, 빈 값은 없음으로 처리)를 검사합니다. `HandoffGuard` 가 **5초 쿨다운**과 **최근 64개 handoff_id LRU 루프 가드**를 지키고, 통과한 인계는 실행 로그(`log_handoff_accepted_fmt`)·최근 인계 1건 SharedPreferences(`voicepilot_handoff`)·알림(채널 `voicepilot_handoff`)으로 남기며, 거부는 사유 코드와 함께 로그(`log_handoff_rejected_fmt`)에 남깁니다. 보낸 앱은 Android 14+ 에서만 `getSentFromUid()`/`getSentFromPackage()` 로 `com.kaivoice.app` allowlist 확인이 가능하고, Android 13 은 시스템이 보낸 앱을 알려 주지 않아 extras 계약 검사만 적용됩니다. `adb shell am broadcast` 로 시험하면 shell UID 라 API 34+ 에서 거부됩니다. |
| 로컬 오류 기록 (복사·공유/내보내기) | `CrashLogger.kt`(신규), `DaonVoiceApp.kt`(신규), `MainActivity.kt`, `activity_main.xml`, `values*/strings.xml`, `AndroidManifest.xml` | `Application` 서브클래스 `DaonVoiceApp` 이 시작 시 `CrashLogger.install()` 로 기본 미처리 예외 처리기를 감싸, 예외가 나면 `files/last_crash.txt` 에 시각·앱 버전·기기·스레드·스택을 **로컬에만** 적고 원래 처리기로 그대로 넘깁니다(기록 실패도 원래 처리를 막지 않음). 설정 화면 아래 **"로컬 오류 기록 (최근 1건)"** 카드에 상태 줄과 **오류 기록 복사**(클립보드) · **오류 기록 공유·내보내기**(`ACTION_SEND` text/plain 선택창) 버튼을 넣었습니다. 자동 전송은 없습니다. |
| 버전·배포 | `app/build.gradle.kts`, `releases/config.json`, `releases/DaonVoice-app-debug.apk`(신규) | `versionCode 23`, `versionName "0.7.0"`. `latestVersionCode 23`·`latestVersionName "0.7.0"`·`apkUrl` 을 `releases/DaonVoice-app-debug.apk` 로 바꾸고 `releaseNotes` 갱신. `vadSilenceMs 500`·`fallbackModels`·`extraPromptRules` 유지. 예전 링크용 `releases/NoahVoice-app-debug.apk`·`releases/VoicePilot-app-debug.apk` 도 같은 바이트로 갱신했습니다. v0.6.5와 같은 로컬 디버그 서명 키(SHA-256 `c9d343f0…313ca`)라 그대로 덮어쓰기 설치됩니다. |

---

## 0.6.5 변경 사항 (주변 소음·유튜브 대화 차단 센서 4겹 · 호출어 게이트 · 새 설정 2개)

| 항목 | 파일 | 내용 |
|---|---|---|
| 하드웨어 소음 억제·에코 제거 | `HandsFreeSessionManager.kt` | `NoiseSuppressor.isAvailable()`·`AcousticEchoCanceler.isAvailable()` 이면 `audioSessionId` 에 붙여 켭니다(설정 켜짐일 때). 생성·활성화는 모두 try/catch 로 감싸 OEM 이 `VOICE_RECOGNITION` 소스에서 거부해도 죽지 않습니다. `detach/stop`·루프 종료 시 AGC 와 함께 해제하고, 시작할 때 `NS=on/off, AEC=on/off, AGC=on/off` 결과를 실행 로그(`log_hf_acoustic_effects_fmt`)에 남깁니다. |
| 적응형 소음 바닥·근접 발화 게이트 | `HandsFreeSessionManager.kt`, `AmbientSpeechGate.kt`(신규) | `AudioManager.isMusicActive` 와 차단 설정을 300ms 마다 갱신합니다. 차단이 켜지면 비발화 구간 소음 바닥 EMA 를 천천히 올리고(`NOISE_FLOOR_RISE_ALPHA` 0.03) 적당히 빠르게 내리며(`NOISE_FLOOR_DECAY_ALPHA` 0.12) 따라가고, 임계값을 `max(기본, 소음 바닥×배수)` 로 올립니다(미디어 재생 중 `MEDIA_NOISE_MULTIPLIER` 2.2, 그 외 `AMBIENT_NOISE_MULTIPLIER` 1.65). 녹음 프레임별 RMS 로 평평한 팬·모터 소리(`FLAT_HUM`, crest<1.35)와 짧게 튀는 소리(`TRANSIENT_CLICK`, 활성 프레임 ≤2)를 걸러 Whisper 로 보내지 않습니다. 미디어 재생 중 최대 발화 길이 `MAX_UTTERANCE_MEDIA_MS` **3.5초**(일반 7초 유지), 더블탭 강제 듣기는 그대로 통과. |
| 호출어 떼어 내기·음성 분류 | `LocalCommandMatcher.kt` | `stripWakeWord(text)`·`hasWakeWord(text)` — 노아·노아야·노아님·노아보이스·헤이 노아·오케이 노아·Noah·Hey Noah·OK Noah·NoahVoice·ノア·ねえノア·ノアボイス(+히라가나/축약형·앞 문장부호·대소문자·띄어쓰기 무시)를 떼어 내고 나머지 명령을 돌려줍니다. `classifyVoice()` — ①호출어로 시작 → 떼고 단일 명령이면 Command, 아니면 Freeform ②호출어 없이도 알려진 단일 명령이면 Command ③`wakeWordOnly` 또는 `noiseIsolation && mediaActive` 이면 Ignore ④조용한 환경이면 Freeform. |
| 유튜브 대사 필터(LLM 호출 없음) | `AiRouter.kt`, `HandsFreeSessionManager.kt`, `GeminiClient.kt` | Whisper 받아쓴 말을 `classifyVoice()` 로 분류해 Command → 로컬 즉답, Ignore → `silentIgnoreReply`(`silentIgnore=true`, 모델 "소음 차단")로 즉시 반환합니다. `handleVadTurn` 은 `reply.silentIgnore` 를 받으면 말풍선·TTS·액션 없이 `log_hf_media_ignored_fmt` 로그만 남기고 `finishVadAfter(0, skipCalibration=true)` 로 0.8초 보정 대기 없이 바로 다시 듣습니다. Whisper 를 거치지 않은 응답(Gemini 직접 오디오 등)도 `reply.heard` 로 한 번 더 게이트합니다. Gemini/Groq/Live 프롬프트에 `noiseIsolationInstruction` 도 추가. |
| 새 설정 2개 (en/ko/ja) | `GeminiPrefs.kt`, `MainActivity.kt`, `activity_main.xml`, `values*/strings.xml` | `noise_isolation_enabled`(기본 **true**) `주변 소음 · 유튜브 대화 차단`, `wake_word_only_enabled`(기본 **false**) `호출어("노아")로만 실행`. 메인 화면 4단계 카드에 스위치·상태·힌트를 추가하고 켜고 끌 때마다 로그·토스트로 알립니다. |
| 버전·배포 | `app/build.gradle.kts`, `releases/config.json` | `versionCode 22`, `versionName "0.6.5"`. `latestVersionCode 22`·`latestVersionName "0.6.5"`·`releaseNotes` 갱신, `vadSilenceMs 500`·`fallbackModels` 유지. v0.6.4와 같은 로컬 디버그 서명 키(SHA-256 `c9d343f0…313ca`)라 그대로 덮어쓰기 설치됩니다. |

---

## 0.6.4 변경 사항 (다이나믹 아일랜드 두께 밸런스 · 음성 반응속도 향상 · 떠 있는 직사각형 이퀄라이저 아이콘 축소)

| 항목 | 파일 | 내용 |
|---|---|---|
| 다이나믹 아일랜드 응답 알약 두께 밸런스 | `IslandReplyOverlay.kt` | 한 줄 높이 `COMPACT_HEIGHT_DP` 24f → **27.5f** (0.6.1 30dp ↔ 0.6.2 24dp 사이 중간값), 위아래 여백 `PAD_V_DP` 3.5f → **5f**, 좌우 여백 `PAD_H_DP` 10f → **11f**, 상태 점 `DOT_DP` 5f → **5.5f**, 점 간격 `DOT_GAP_DP` 5f → **5.5f**, 본문 `TEXT_SP` 11f → **11.5f**, 제공자 한 글자 표시 `GLYPH_SP` 8.5f → **9f**. 최대 폭 88%·최대 2줄 말줄임·카메라 구멍 아래 +2dp·순수 피치 블랙(#000000)·옅은 헤어라인 유지. |
| VAD 종료 무음 단축 | `HandsFreeSessionManager.kt`, `RemoteConfigManager.kt` | `END_SILENCE_MS` 1200 → **500** (0.6.4), `DEFAULT_VAD_SILENCE_MS` 1200 → **500**, 원격 `releases/config.json` 의 `vadSilenceMs` 750 → **500**. 발화 피크 대비 급하강 종료 `RELATIVE_END_SILENCE_MS` 700 → **450**, 최소 발화 `MIN_ACTIVE_MS` 180 → **140**, 최소 길이 `MIN_UTTERANCE_MS` 300 → **240**, 응답 후 에코 여유 `ECHO_GRACE_MS` 350 → **250**, 말풍선 읽기 여유 `silentLingerMs` 800+40/자, 최대 2600ms → **600+32/자, 최대 2000ms**, 자율 루프 재확인 `RECHECK_DELAY_MS` 450 → **350** (빈 응답 대기 450 → 300ms). 민감도 직접 설정: 낮음 1400 → **1200**, 보통 500(`DEFAULT_VAD_SILENCE_MS`), 높음 1000 → **400**. |
| Groq Whisper 빠른 타임아웃 | `GroqClient.kt` | 받아쓰기 전용 `TRANSCRIBE_CONNECT_TIMEOUT_MS` **5초**·`TRANSCRIBE_READ_TIMEOUT_MS` **15초**(연결 15초·읽기 30초에서 단축), 채팅 연결 타임아웃 15초 → 8초, 받아쓰기 요청 `useCaches=false`. 받아쓰기 직후 곧바로 `LocalCommandMatcher` 즉답으로 이어져 불필요한 대기 없이 실행됩니다. |
| AI 프롬프트 대기 시간 표기 | `GeminiClient.kt`, `releases/config.json` | 자율 루프 재확인 대기 안내 "약 0.45초" → "약 0.35초" 로 실제 값과 맞춤. |
| 떠 있는 직사각형 이퀄라이저 아이콘 축소 | `overlay_floating.xml`, `bg_overlay_bubble.xml`, `EqualizerBadgeView.kt` | `overlayBubble` 크기 66×58dp → **54×48dp**(약 18% 축소), 스쿼클 모서리 19dp → **16dp**, 오른쪽 위 상태 점 반지름 3.8dp → **3.2dp**, 위치 `w-7.5dp, 8.5dp` → **`w-6.2dp, 7.0dp`**. 15열 초록 점 행렬·세로 물결·거울 반사·4색 상태 점·48dp 터치 영역은 그대로입니다. |
| 버전·배포 | `app/build.gradle.kts`, `releases/config.json` | `versionCode 21`, `versionName "0.6.4"`. v0.6.3과 같은 로컬 디버그 서명 키라 그대로 덮어쓰기 설치됩니다. `vadSilenceMs` 500·`fallbackModels` 유지, `releaseNotes` 갱신. |

---

## 0.6.3 변경 사항 (잠금화면 미디어 제어 보장 · "뒤로 가" 음성 인식 강화 · 이전 곡/영상 구분)

| 항목 | 파일 | 내용 |
|---|---|---|
| 잠금·화면 꺼짐 감지 | `ActionExecutor.kt` | `isScreenLockedOrOff()` — `KeyguardManager.isKeyguardLocked` 또는 `PowerManager.isInteractive == false` 이면 잠금·화면 꺼짐으로 판단합니다. |
| OS 미디어 키 전용 라우팅 | `ActionExecutor.kt` | `media_play` / `media_pause` / `media_toggle` / `media_next` / `media_previous` 는 **잠금·화면 꺼짐일 때 `AppContextProfile` 과 상관없이 항상 `AudioManager.dispatchMediaKeyEvent()`** 로 보냅니다(쇼츠·릴스·틱톡 가운데 탭·스와이프 금지). 잠금 해제 상태에서는 기존 프로필별 똑똑한 라우팅(숏폼 가운데 탭, YouTube skip 버튼, 음악 앱 OS 키)을 그대로 유지합니다. `skip_ad` 도 잠금·화면 꺼짐이면 버튼 찾기·두 번 탭 없이 `KEYCODE_MEDIA_NEXT` 로 대체합니다. 음량(`volume_up`/`volume_down`/`volume_mute`)은 원래부터 `AudioManager.adjustStreamVolume` 만 써서 잠금 상태에서도 화면 조작 없이 동작합니다. |
| 화면 꺼짐·잠금 전환 유지 | `HandsFreeSessionManager.kt` | 핸즈프리 시작 시 `ACTION_SCREEN_OFF` / `ACTION_SCREEN_ON` / `ACTION_USER_PRESENT` 수신기를 등록(`Context.RECEIVER_NOT_EXPORTED`)하고, 화면이 꺼지거나 잠겨도 세션·VAD·미디어 명령을 멈추지 않으며 `PARTIAL_WAKE_LOCK` 이 풀려 있으면 다시 잡습니다(`ensureWakeLockHeld()`). 세션 종료 시 수신기를 해지합니다. |
| "뒤로 가" 로컬 즉답 확장 | `LocalCommandMatcher.kt` | BACK: `뒤로`, `뒤로 가`, `뒤로가`, `뒤로 가줘`, `뒤로가줘`, `뒤로 가기`, `뒤로가기`, `뒤로 돌아가`, `뒤로 돌아가줘`, `이전 화면`, `이전화면`, `이전 화면으로`, `이전으로`, `전 화면`, `back`, `go back`, `back please`, `戻って`, `戻る`, `前の画面`, `ひとつ戻る` 등 → `{"type":"back"}`. MEDIA_PREV: `이전 곡`, `이전 노래`, `이전 음악`, `이전 영상`, `전 곡`, `전 영상`, `previous`, `previous song`, `previous video`, `prev`, `前の曲`, `前の動画` 등 → `{"type":"media_previous"}`. MEDIA_NEXT: `다음 곡`, `다음 노래`, `다음 음악`, `다음 영상`, `넘겨`, `넘겨줘`, `next`, `next song`, `next video` 등 → `{"type":"media_next"}`. (공백을 지우는 정규화 덕분에 `뒤로 가`·`뒤로가`·`뒤로 가기`·`뒤로가기` 가 모두 같은 키로 잡힙니다.) |
| Whisper 힌트·AI 규칙 | `GroqClient.kt`, `GeminiClient.kt`, `releases/config.json` | Whisper 받아쓰기 힌트(ko·ja·en·auto)에 `뒤로 가, 뒤로가기, 이전 화면, 다음 곡, 이전 곡, 재생, 일시정지, 멈춰` 와 `戻って, 前の曲, 次の曲, go back` 등을 추가했습니다(auto 는 다국어 자동 감지를 깨지 않도록 중립 문구 유지). Groq 보충 규칙·Gemini 시스템 프롬프트·원격 `extraPromptRules` 에 "뒤로 가 = back(화면 이동), 이전 곡/영상 = media_previous, 다음 곡/영상 = media_next, 잠금·화면 꺼짐에서는 항상 OS 미디어 키" 규칙을 추가했습니다. |
| 문자열 | `values*/strings.xml` | `log_media_locked_os_key`, `log_hf_screen_off_keep`, `log_hf_screen_on`, `log_hf_user_present` 를 en/ko/ja 에 추가. |
| 버전·배포 | `app/build.gradle.kts`, `releases/config.json` | `versionCode 20`, `versionName "0.6.3"`. v0.6.2와 같은 로컬 디버그 서명 키라 그대로 덮어쓰기 설치됩니다. `vadSilenceMs` 750·`fallbackModels` 유지, `releaseNotes`·`extraPromptRules` 에 0.6.3 규칙 추가. |
| 참고 | — | YouTube PIP·백그라운드 재생 자체는 YouTube Premium(또는 YouTube 백그라운드 재생 허용)이 필요합니다. NoahVoice 는 잠금 상태에서도 OS 재생/일시정지/다음/이전 명령을 깨끗하게 보냅니다. |

---

## 0.6.2 변경 사항 (앱별 맞춤 동작 · 쇼츠·릴스·틱톡 일시정지/스킵 · Whisper 우선 즉답 · 더 얇아진 다이나믹 아일랜드)

| 항목 | 파일 | 내용 |
|---|---|---|
| 앱 종류 자동 분류 | `AppContextProfile.kt` (신규) | `AppContextProfile` enum — `YOUTUBE_SHORTS`, `YOUTUBE_VIDEO`, `INSTAGRAM_REELS`, `TIKTOK`, `MUSIC_AUDIO`, `GENERAL_APP`. 포그라운드 패키지 + 접근성 UI 표시("Shorts/쇼츠", "리믹스/Remix", "사운드/Sound/원본 오디오", 화면 오른쪽(x≥65%) 세로 액션바의 좋아요·싫어요·댓글·공유, Reels/릴스/リール 표시 등)로 판별합니다. 일반 YouTube 좋아요 줄(왼쪽 아래 가로 배치)과 Shorts/Reels 를 구분합니다. |
| 쇼츠·릴스·틱톡 동작 | `ActionExecutor.kt` | `media_pause` / `media_play` / `media_toggle` → 영상 가운데 `(500, 450)` 탭 + `CursorOverlay` 커서. `media_next` → 위로 스와이프(다음 영상), `media_previous` → 아래로 스와이프(이전 영상). |
| 일반 YouTube + 광고 건너뛰기 | `ActionExecutor.kt`, `LocalCommandMatcher.kt` | `media_pause` / `media_play` 는 OS 미디어 키. 새 `skip_ad` 액션: 화면에서 "광고 건너뛰기 / 건너뛰기 / Skip Ad / Skip / 스킵 / スキップ …" 노드를 찾아 `click_text` 로 누르고, 없으면 YouTube 는 오른쪽 두 번 탭(10초 빨리감기), 세로 피드는 위로 스와이프(다음 영상), 그 밖은 `KEYCODE_MEDIA_NEXT`. 로컬 즉답 문구에도 "광고 건너뛰기·광고 스킵·스킵·건너뛰기·skip·skip ad·스킵·スキップ·広告をスキップ" 추가. |
| 음악·팟캐스트 앱 | `AppContextProfile.kt` | Spotify·YouTube Music·Apple Music·Samsung Music·MelOn·Genie·LINE Music·Podcasts 등은 `MUSIC_AUDIO` — 재생/일시정지/다음/이전 모두 OS 미디어 키(화면 꺼짐·잠금 상태도 동작). |
| AI 프롬프트에 앱 안내 | `GeminiClient.kt`, `GroqClient.kt`, `GeminiLiveClient.kt` | 질문 글에 `[AppProfile: <NAME>]` 안내 줄을 붙여 Gemini·Groq·Live 모델이 지금 앱에 맞는 액션을 고르게 합니다. `skip_ad` 액션·툴을 시스템 프롬프트와 Live 툴 목록에 추가. |
| Whisper 우선 즉답 | `AiRouter.kt` | 음성 입력이면 모드(AUTO_ALTERNATE·FAILOVER_GEMINI_FIRST·GEMINI_ONLY·GROQ_ONLY)와 상관없이 Groq 키가 있을 때 `GroqClient.transcribe()` 로 먼저 받아씁니다. `LocalCommandMatcher` 가 단일 명령을 찾으면 채팅 완성 호출 없이 즉시 실행(약 0.3~0.5초), 아니면 받아쓴 글자를 Gemini 질문에 참고용으로 붙이거나 Groq 채팅에 그대로 넘깁니다(중복 받아쓰기 없음). |
| 더 얇아진 다이나믹 아일랜드 | `IslandReplyOverlay.kt` | 한 줄 높이 **24dp**, 위아래 여백 **3.5dp**, 좌우 **10dp**, **5dp 상태 점**, **8.5sp** G/Q, **11sp** 흰색 글자(sans-serif-medium, 줄 간격 1.05), 최대 **2줄** 말줄임, 최대 폭 **화면의 88%**, 순수 피치 블랙(#000000) + 옅은 헤어라인(#10FFFFFF 0.5dp), 전면 카메라 구멍 아래 끝 + **2dp**. 그림자 1.2dp. |
| 앱 이름 NoahVoice | `AppUpdater.kt`, `releases/` | 내려받는 업데이트 APK 이름을 `NoahVoice-update.apk` 로 바꾸고, `releases/NoahVoice-app-debug.apk` 로도 배포합니다. 앱 이름·알림·접근성 서비스 라벨은 모든 언어에서 `NoahVoice` (아래 이름 점검 참고). |
| 버전·배포 | `app/build.gradle.kts`, `releases/config.json` | `versionCode 19`, `versionName "0.6.2"`. v0.6.1과 같은 로컬 디버그 서명 키라 그대로 덮어쓰기 설치됩니다. `vadSilenceMs` 750·`fallbackModels` 유지, `extraPromptRules` 에 0.6.2 프로필·skip_ad 규칙 추가. |

---

## 0.6.1 변경 사항 (슬림 다이나믹 아일랜드 · 카메라 펀치홀 바로 아래 초슬림 블랙 응답 알약)

| 항목 | 파일 | 내용 |
|---|---|---|
| 순수 블랙 초슬림 알약 | `IslandReplyOverlay.kt` | 몸통 색을 매트 블랙(#F20A0A0A)에서 **순수 피치 블랙(#000000)**으로 바꾸고 두꺼운 테두리(#2AFFFFFF 1dp)를 **옅은 헤어라인(#14FFFFFF 0.75dp)**으로 줄였습니다. 양 끝은 반원(한 줄 cornerRadius = 높이/2, 여러 줄은 min(24dp, 높이/2))입니다. |
| 카메라 구멍 바로 아래 배치 | `IslandReplyOverlay.kt` | `DisplayCutout.boundingRects` 의 전면 카메라 구멍 **아래 끝 + 2.5dp**에서 알약이 시작합니다. 렌즈를 가리지 않고 상태 표시줄 바로 밑에 바짝 붙으며 아래로 처지지 않습니다. 컷아웃이 없는 기기는 상태 표시줄 아래에 붙습니다. |
| 슬림 크기·글자 | `IslandReplyOverlay.kt` | 한 줄은 높이 **30dp 안팎**, 좌우 여백 **12dp**, **6dp 상태 점** + 아주 작은 한 글자 제공자 표시(**G/Q**, 9.5sp 옅은 흰색) + **12sp 흰색 글자**(sans-serif-medium, 줄 간격 1.15). 두세 줄은 최대 **화면 폭 84%**까지 넓어지고 위아래 **6dp** 여백만 남기고 꼭 필요한 만큼만 커집니다(최대 **3줄**, 말줄임). |
| 모프 애니메이션 | `IslandReplyOverlay.kt` | 카메라 구멍 점 → 알약으로 감속 스프링 느낌(`PathInterpolator(0.16, 1, 0.3, 1)`, 300ms)으로 쏙 커지고, 닫힘은 카메라 구멍 쪽으로 빨려 들어가듯 220ms, 내용 교체는 170ms 모프입니다. 프레임마다 `postInvalidateOnAnimation()` 만 사용하고 `requestLayout()`/`updateViewLayout()` 는 창 크기가 바뀔 때 한 번만 부릅니다. |
| 닫기 | `IslandReplyOverlay.kt` | 탭으로 바로 닫기, 자동 닫힘 8초(긴 글 최대 12초) 유지. |
| 버전·배포 | `app/build.gradle.kts`, `releases/config.json` | `versionCode 18`, `versionName "0.6.1"`. v0.6.0과 같은 로컬 디버그 서명 키라 그대로 덮어쓰기 설치됩니다. `vadSilenceMs` 750 등 원격 설정은 유지. |

---

## 0.6.0 변경 사항 (Joyride 업그레이드 · 다국어 음성 · 카메라 가게/맛집 확인 · 감성 사진·영상 편집 · 새 보이스 오브 아이콘)

- **새 런처 아이콘**: `ic_launcher_background.xml`(오브시디언→미드나이트 인디고 #0B1020→#141B34 + 시안/틸 오라 + 유리 광택), `ic_launcher_foreground.xml`(아이스 화이트→시안→틸 #F2FCFF→#38BDF8→#2DD4BF 그라데이션 보이스 오브 링 + 음성 파형 리본 + 하이라이트 점), `ic_launcher_monochrome.xml`. 모두 66dp 안전 영역 안. 미리보기 `downloads/NoahVoice-v060-icon-preview.png`.
- **다국어 음성 인식**: `GroqClient.transcribe(apiKey, wav, model, languageHint)` — auto 면 `language` 필드를 보내지 않고 중립 다국어 프롬프트 + `response_format=verbose_json` 으로 감지 언어를 함께 받아옵니다(400 이면 json 재시도). ko/ja/en 은 언어별 프롬프트·language 고정. `AiRouter` 가 감지 언어를 `Query.detectedLanguage` 와 `Reply.lang` 에 넘기고, `GeminiPrefs.commandLanguageInstruction` 은 auto 일 때도 다국어 규칙을 돌려주며 명시 언어도 섞인 말을 허용합니다.
- **카메라 가게 확인**: `GeminiClient.checkPlaceWithSearch(apiKey, model, storeName, lang)` (tools: [{"google_search": {}}], 실패 시 예외 없이 PlaceCheck(false)), `ActionExecutor.checkPlace` → 다이나믹 아일랜드 말풍선(`place_check_pill_fmt`)에 '🍽️ 가게명 · 평점/평판 요약', 실패 시 `searchMap` 자동 대체. 새 `search_map` / `open_map` 액션(geo: → https://www.google.com/maps/search → Google 검색).
- **Joyride 6턴 루프**: `HandsFreeSessionManager.MAX_AUTONOMOUS_TURNS = 6`, 프롬프트도 6턴 안내. 발화 중 미디어 duck 은 `DUCK_WATCHDOG_MS = 20s` 자동 해제.
- **새 액션**: `drag_pct`, `pinch_zoom`(VoicePilotAccessibilityService.pinchAt 두 손가락 스트로크), `clipboard_copy`, `clipboard_paste`, `split_screen`(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN), `screen_capture`(GLOBAL_ACTION_TAKE_SCREENSHOT), `open_camera`, `take_photo`, `open_gallery`, `open_map`. 모두 `CursorOverlay`(KIND_PINCH 포함)로 보입니다.
- **로컬 즉답**: `LocalCommandMatcher` 에 분할 화면·화면 캡처·카메라 열어·구글 맵 열어·복사해·붙여넣어·줌인(확대)·줌아웃(축소) 추가, `Spec.exactJson`/`label` 지원.
- **감성 사진·영상 편집**: `GeminiClient` 시스템 프롬프트·`GroqClient` 노트·`releases/config.json` `extraPromptRules` 에 보정 슬라이더(drag_pct)·CapCut/Edits/InShot/Samsung Studio 단계·자막/스티커 6~8% 미세 이동·화면 번역/요약 규칙 추가.

## 0.5.8 변경 사항 (조금만 스크롤 · 유튜브 광고 회피 · 새 점 행렬 런처 아이콘)

| 항목 | 파일 | 내용 |
|---|---|---|
| 조금만 스크롤 | `ActionExecutor.kt` | `scroll_down_small` · `scroll_up_small` 액션 신규(및 `scroll_down`/`scroll_up` 에 `"amount":"small"` · `"small":true` 도 지원). 스와이프 거리 **화면 높이의 30%**(0.65→0.35, 일반은 44%), **360ms** 동안 천천히 밀어 관성(플링)으로 영상을 지나치지 않습니다. `CursorOverlay.showScroll()` 로 짧은 초록 궤적도 그대로 표시 |
| 즉답 문구 | `LocalCommandMatcher.kt` | 한국어·영어·일본어 조금만 스크롤 문구를 로컬 즉답에 추가: `조금만 아래로 내려`·`조금만 내려`·`살짝 내려`·`조금 아래로`·`조금만 밑으로`·`조금 내려`·`조금 더 내려`·`조금만 스크롤`·`scroll down a little`·`scroll down slightly`·`少し下に`·`ちょっと下` → `scroll_down_small`; `조금만 위로 올려`·`조금만 올려`·`살짝 올려`·`조금 위로`·`조금 올려`·`조금 더 올려`·`scroll up a little`·`scroll up slightly`·`少し上に`·`ちょっと上` → `scroll_up_small`. 일반 `아래로 내려`/`위로 올려` 와 겹치지 않음 |
| 유튜브 광고 표시 | `VoicePilotAccessibilityService.kt` | `dumpUiTree` 가 유튜브 화면에서 `Sponsored`·`광고`·`스폰서`·`広告`·`プロモーション`·`지금 설치`·`더 알아보기`·`Learn more`·`Shop now`·`구매하기` 같은 배지가 붙은 카드(배지에서 위로 최대 3칸, 스크롤 목록·화면 55% 초과 상자는 제외)에 속한 모든 줄 끝에 `[AD-SKIP]` 를 붙이고, 트리 맨 위에 안내 줄을 넣습니다. `Ad`·`PR` 같은 짧은 배지는 단어 전체가 정확히 그 말일 때만 인정 |
| AI 규칙 강화 | `GeminiClient.kt`, `GroqClient.kt`, `releases/config.json` | 0.5.8 조금만 스크롤 액션 안내 + 유튜브 영상 클릭 시 `[AD-SKIP]` 줄·광고 라벨 아이템을 절대 누르지 않고 채널명·조회수·재생 시간(예: 12:34)이 있는 첫 일반 영상을 고르는 규칙 추가. 맨 위가 광고뿐이면 `scroll_down_small` 로 `continue_loop:true` 뒤 다음 턴에서 일반 영상 클릭. Whisper 힌트에 `조금만 내려, 조금만 올려, 살짝 내려, 살짝 올려, 광고 빼고` 추가 |
| 새 런처 아이콘 | `drawable/ic_launcher_background.xml`, `drawable/ic_launcher_foreground.xml`, `drawable/ic_launcher_monochrome.xml`, `mipmap-anydpi-v26/ic_launcher.xml`, `ic_launcher_round.xml`, `AndroidManifest.xml` | 깊은 매트 차콜/슬레이트(`#0E1621`·`#0F172A` 대각선 그라데이션)에 은은한 에메랄드 방사형 광채. 11열 둥근 사각 점 행렬 이퀄라이저(`#115E48` → `#10B981` → `#34D399` 세로 그라데이션)와 옅은 반사 줄, 오른쪽 위 `#00E676` 상태 점(후광 포함)을 66dp 안전 영역 안에 배치. API 33+ 테마 아이콘용 `monochrome` 레이어 포함, `roundIcon` 도 같은 적응형 아이콘으로 연결. 알림 작은 아이콘(`ic_notification.xml`)도 점 행렬 실루엣으로 교체 |
| 다국어 문자열 | `values*/strings.xml` | 조금만 스크롤 즉답 문구·로그 4개 + `[AD-SKIP]` 안내 문구 1개를 en/ko/ja 세 언어에 동일하게 추가 |
| 버전·배포 | `app/build.gradle.kts`, `releases/config.json` | `versionCode 16`, `versionName "0.5.8"`. v0.5.7과 같은 로컬 디버그 서명 키라 덮어쓰기 설치 가능 |

---

## 0.5.7 변경 사항 (순간이동 커서 · 음성 명령 인식 보정 · 로컬 즉답)

| 항목 | 파일 | 내용 |
|---|---|---|
| 순간이동 커서 오버레이 | `CursorOverlay.kt` (신규) | `TYPE_APPLICATION_OVERLAY` + `FLAG_NOT_FOCUSABLE \| FLAG_NOT_TOUCHABLE \| FLAG_LAYOUT_IN_SCREEN \| FLAG_LAYOUT_NO_LIMITS` 창(창 alpha 0.78 — Android 12+ 오버레이 터치 차단 기준 0.8 초과를 피해 터치·접근성 제스처를 절대 막지 않음). 세로 약 23dp 의 작고 또렷한 화살표(흰색 채움 + #1F2937 얇은 테두리 + #2979FF 팁·은은한 파란 빛·그림자)로 뾰족한 끝(tip)이 정확히 목표 좌표에 닿음. 클릭 시 그 자리에 14dp→32dp(280ms) 리플 링, 두 번 탭은 110ms 간격 두 번, 길게 누르기는 600ms 리플. 스크롤·스와이프는 시작점으로 순간이동 후 스와이프 방향을 따라 최대 76dp 미끄러지며 초록 궤적·화살촉으로 방향 표시. 약 1.3초 유지 후 0.5초 페이드(전체 1.8초) 후 창을 내림. `postInvalidateOnAnimation()` 만 사용(프레임당 `requestLayout`/`updateViewLayout` 0회) |
| 커서 연결 | `ActionExecutor.kt`, `FloatingOverlayService.kt` | `click_text`·`long_click_text`·`click_pct`·`click`·`tap`·`double_tap`·`double_tap_pct`·`long_click`·`long_click_pct`·`scroll_down`·`scroll_up`·`swipe` 실행 때마다 커서를 해당 좌표로 순간이동. `FloatingOverlayService.onDestroy` 에서 `CursorOverlay.hide()` 호출 |
| 로컬 빠른 길(즉답) | `LocalCommandMatcher.kt` (신규), `AiRouter.kt` | 공백·문장부호 제거 + 흔한 받아쓰기 오류(`유투브`→`유튜브` 등) 보정 + 끝맺음말(`해줘`/`주세요`/`して`/`please`) 제거 뒤 **문장 전체가 단순 명령 한 개와 정확히 같을 때만** 매칭. 앱 열기(`유튜브 열어`/`켜`/`실행`, `카톡`, `라인`, `설정`, `크롬`, `카메라`, `노아보이스` 등 27종 별칭 · `open youtube` · `ユーチューブ開いて`), 스크롤(`아래로 내려`→`scroll_down`, `위로 올려`→`scroll_up`), 미디어(`영상 재생`/`재생해`/`틀어줘`/`계속 재생`→`media_play`, `일시정지`/`일시 정지`/`잠깐 멈춰`/`영상 멈춰`/`멈춰`/`정지해`→`media_pause`, 다음·이전 영상/곡), 볼륨(올려/내려/음소거), 내비게이션(뒤로/홈/최근 앱/알림창/빠른 설정). Groq Whisper 받아쓰기 직후 채팅 호출 없이 즉시 실행하고, 글자 명령도 `AiRouter` 에서 바로 처리. `유튜브 열어서 아래로 내려` 같은 복합 명령은 null 로 두어 AI 가 처리 |
| Whisper 힌트 | `GroqClient.kt` | Whisper 멀티파트에 `prompt` 필드 추가(유튜브·영상 재생·일시정지·멈춰·정지·아래로 내려·위로 올려·스크롤·전체화면·다음/이전 영상·볼륨·음소거·뒤로·홈·알림창·설정·카카오톡·라인 등) |
| 프롬프트 규칙 강화 | `GeminiClient.kt`, `GroqClient.kt`, `releases/config.json` | 한국어 스크롤 방향(`아래로 내려`=`scroll_down`, `위로 올려`=`scroll_up`) · 복합 유튜브 명령 2턴 예시(`launch_app` `continue_loop:true` → `scroll_down`) · 유튜브 재생/일시정지는 `media_play`/`media_pause` 를 먼저, 필요하면 영상 가운데 탭 후 일시정지/전체화면 버튼 · `일시정지`/`멈춰`/`정지해`/`pause` 는 `stop:true` 금지 규칙을 추가 |
| 다국어 문자열 | `values*/strings.xml` | 0.5.7 즉답 안내 문구 15개 + 로그 1개를 en/ko/ja 세 언어에 동일하게 추가 |
| 버전·배포 | `app/build.gradle.kts`, `releases/config.json` | `versionCode 15`, `versionName "0.5.7"`. v0.5.6과 같은 로컬 디버그 서명 키라 덮어쓰기 설치 가능 |

---

## 0.5.6 변경 사항 (기본 무음 응답 · 카메라 다이나믹 아일랜드 말풍선 · 세로 점 행렬 이퀄라이저)

| 항목 | 파일 | 내용 |
|---|---|---|
| 기본 무음 응답 | `GeminiPrefs.kt`, `TtsSpeaker.kt`, `HandsFreeSessionManager.kt`, `FloatingOverlayService.kt`, `MainActivity.kt`, `GeminiLiveClient.kt` | `isVoiceReplyEnabled()` 기본값 **false(꺼짐)**. `TtsSpeaker.speak` 중앙 가드 + 모든 호출부(핸즈프리·Ask AI·메인 텍스트 질문·종료/1분 안내)에서 설정이 꺼져 있으면 소리로 읽지 않음. Live 모델 오디오 응답도 `enqueueAudio` 에서 버려 소리가 나지 않음. 핸즈프리 VAD 는 TTS 를 기다리지 않고 `silentLingerMs`(0.8~2.6초)만 쉬고 바로 대기 복귀해 멈추지 않음 |
| 음성 답변 스위치 | `MainActivity.kt`, `activity_main.xml`, `values*/strings.xml` | 4단계 카드에 **"음성으로 대답하기 (기본 꺼짐)"** 스위치(`swVoiceReply`)와 상태 줄·설명 추가. 켜면 소리로도 읽고, 끄면 말풍선으로만 답함. en/ko/ja 433개 키 100% 동기화 |
| 카메라 다이나믹 아일랜드 알약 | `IslandReplyOverlay.kt` (신규), `FloatingOverlayService.kt` | 화면 맨 위 전면 카메라 펀치홀에 붙는 매트 블랙(#F20A0A0A) 알약. `DisplayCutout.boundingRects` 로 카메라 위치를 구하고(`LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES`, `fitInsetsTypes=0`, `FLAG_LAYOUT_IN_SCREEN \| FLAG_LAYOUT_NO_LIMITS`), 없으면 위 8dp·가운데로 대체. 둥근 모서리 최대 28dp, 테두리 #2AFFFFFF, 은은한 그림자, 앞쪽 상태 점(초록/파랑/주황/빨강)+`Gemini`/`Groq` 라벨+흰색 14sp 최대 4줄(카메라 구멍 아래로 글자 여백 확보, 화면 폭 최대 90%). 카메라 구멍 점→알약으로 쏙 등장하고 구멍 속으로 빨려 들어가듯 사라짐(`ValueAnimator` + `invalidate()` 만 사용, 프레임당 레이아웃·창 이동 없음). 8초(긴 글 최대 12초) 자동 닫힘·탭하면 즉시 닫힘. 기존 15열 점 행렬 스쿼클 버블과 제스처(드래그·탭 패널·더블탭 듣기·길게 눌러 긴급 정지)는 그대로 유지 |
| 세로 점 행렬 이퀄라이저 | `EqualizerBadgeView.kt`, `FloatingOverlayService.kt` | 기준선 위 8줄(#115E48→#34C78D)과 아래 6줄 거울 반사(#9FB0A8)가 함께 세로로 오르내림. `min(1, max(sqrt(micLevel), micLevel*2.2))` 곡선과 attack/release 스무딩으로 작은 목소리도 6~8줄까지 솟고, 맨 윗점은 투명도로 부드럽게 나타남. `MODE_LISTENING`(듣기·VAD 대기=숨쉬는 리플+목소리 반응), `MODE_THINKING`(생각·동작·말하기=흐르는 세로 물결), `MODE_IDLE`(꺼짐=잔잔한 기본 물결). `postInvalidateOnAnimation()` 만 사용 |
| 버전·배포 | `app/build.gradle.kts`, `releases/config.json` | `versionCode 14`, `versionName "0.5.6"`. v0.5.5와 같은 로컬 디버그 서명 키라 덮어쓰기 설치 가능 |

---

## 5.0.5 변경 사항 (Groq 추론 모델 `empty response (HTTP 200)` 수정)

| 항목 | 파일 | 내용 |
|---|---|---|
| Groq 연결 테스트 수정 | `GroqClient.kt` | `openai/gpt-oss-120b` 같은 추론 모델이 답("OK")을 쓰기 전에 reasoning 토큰만 쓰고 **HTTP 200**을 돌려줘 `empty response (HTTP 200)`로 실패하던 문제 수정. 테스트 핑 `max_tokens` 10 → **256**, gpt-oss 모델에는 `reasoning_effort: "low"` + `include_reasoning: false`를 함께 보내고(400이면 그 필드를 빼고 한 번 재시도), HTTP 200과 정상 `choices[0].message`가 오면 content가 비어 있어도 연결 성공(`OK · 모델 · ms`)으로 처리 |
| Groq 실제 답변 안정화 | `GroqClient.kt` | `MAX_OUTPUT_TOKENS` 2048 → **4096**(추론 모델 여유), `choices[0].message`의 `content`·`reasoning`·`finish_reason`을 함께 읽도록 정리하고 빈 응답은 원인을 적은 오류 메시지로 실패 처리(다른 제공자로 폴백 가능) |
| 버전·배포 | `app/build.gradle.kts`, `releases/config.json` | `versionCode 13`, `versionName "0.5.5"`. v0.5.4와 같은 로컬 디버그 서명 키라 덮어쓰기 설치 가능 |

---

## 5.0.4 변경 사항 (앱 이름 NoahVoice · 흰 스쿼클 점 행렬 이퀄라이저 버블 · Gemini+Groq · 제공자 번갈아 쓰기)

| 항목 | 파일 | 내용 |
|---|---|---|
| 앱 이름 변경 | `values*/strings.xml` | `app_name`을 **NoahVoice**로 변경. 메인 화면 제목, 알림 채널·제목, 접근성 서비스 이름(`NoahVoice 화면 읽기·터치` / `NoahVoice Screen Reader & Touch` / `NoahVoice 画面読み取り・タップ`), 안내 문구의 `VoicePilot`을 모두 `NoahVoice`로 바꿈 |
| 점 행렬 이퀄라이저 버블 | `EqualizerBadgeView.kt`, `bg_overlay_bubble.xml`, `overlay_floating.xml`, `colors.xml`, `FloatingOverlayService.kt` | 접힌 버블을 흰 미색 스쿼클(66×58dp, 둥근 모서리 19dp)로 바꾸고 가운데에 15열 점 행렬 초록 이퀄라이저(아래로 흐려지는 반사 포함)를 그림. 오른쪽 위 상태 점: 초록 #00C853(음성 인식·듣는 중) · 파랑 #2979FF(생각·처리·말하는 중) · 빨강 #EF4444(정지) · 주황 #F59E0B(주의·일시정지·VAD 대기). `HandsFreeSessionManager.liveInputLevel`·`VoiceQueryRecorder.liveLevel` 실시간 마이크 크기로 점들이 움직이며 `postInvalidateOnAnimation()` 만 사용 |
| 새 이름으로 끄기 | `HandsFreeSessionManager.kt`, `GeminiClient.kt`, `GeminiLiveClient.kt` | "노아보이스 꺼/종료", "quit noahvoice", "ノアボイス終了"도 핸즈프리 종료로 인식. 예전 이름 "보이스파일럿 꺼/종료", "quit voicepilot" 도 계속 인식 |
| 앱 열기 별칭 | `ActionExecutor.kt` | `noahvoice`, `노아보이스`, `ノアボイス` 별칭 추가(기존 `voicepilot`·`보이스파일럿`·`ボイスパイロット`도 같은 그룹으로 유지). 클립보드 라벨도 `NoahVoice` |
| Gemini·Groq API 설정·테스트 | `GeminiPrefs.kt`, `GeminiClient.kt`, `GroqClient.kt`, `MainActivity.kt`, `activity_main.xml` | Gemini API와 Groq API 카드에 각각 키(마스킹, 보기 체크박스)·모델·저장·테스트 버튼과 초록/빨강 상태 표시 추가. 테스트 버튼은 입력값을 먼저 자동 저장하고 경량 "OK" 핑으로 `OK · 모델 · XXXms` 또는 HTTP 오류(401/403/404/503/시간초과 12초)를 보여 줌. Groq 기본 모델 `openai/gpt-oss-120b`, 받아쓰기 `whisper-large-v3-turbo`. 키는 기기 SharedPreferences 에만 저장 |
| AI 제공자 번갈아 쓰기 | `AiRouter.kt`, `GeminiPrefs.kt`, `HandsFreeSessionManager.kt`, `FloatingOverlayService.kt`, `MainActivity.kt` | 모드: 자동 번갈아(기본, Gemini → Groq → … 턴마다 교대) · Gemini 먼저(폴백) · Gemini만 · Groq만. 키가 없거나 실패하면 다른 제공자로 자동 대체. Groq 차례의 음성은 Whisper 로 받아쓴 뒤 UI 트리와 함께 Groq 채팅으로 보내고, 받아쓰기 실패 시 Gemini 로 대체. 로그·말풍선에 `[Gemini]`/`[Groq]` 표시. 자동 번갈아 모드(양쪽 키)에서는 핸즈프리가 VAD 경로로 시작 |
| 버전·배포 | `app/build.gradle.kts`, `releases/config.json` | `versionCode 12`, `versionName "0.5.4"`. 패키지(`com.jihoon.voicepilot`)·업데이트 주소·APK 파일 이름은 그대로 |

---

## 5.0.3 변경 사항 (마이크 소스 · VAD 감도 · 상태 점 · 조용한 무시 완화)

| 항목 | 파일 | 내용 |
|---|---|---|
| VAD 마이크 소스 변경 | `HandsFreeSessionManager.kt` | `VadLoop.createAudioRecord()` 가 통화용 `VOICE_COMMUNICATION` 대신 음성 인식용 `VOICE_RECOGNITION` 을 1순위로 쓰고, 초기화 실패 시 `MIC` 로 폴백합니다. 삼성 갤럭시의 강한 통화용 하드웨어 노이즈 억제로 보통 거리 목소리가 기준 RMS 를 넘지 못하던 문제를 해결했고, TTS 중에는 게이트로 에코를 막으므로 통화용 `AcousticEchoCanceler` 는 켜지 않습니다 |
| 🎤 Ask AI 녹음 소스 통일 | `VoiceQueryRecorder.kt` | `VOICE_RECOGNITION` 우선 + `MIC` 폴백으로 VAD 와 동일하게 맞춤 |
| VAD 감도 · 소음 바닥 상한 현실화 | `HandsFreeSessionManager.kt`, `RemoteConfigManager.kt`, `releases/config.json` | 기본(보통) `MIN_SPEECH_RMS` 220 → **120**, 높음 110 → **70**, 낮음 700 → **280**. `SPEECH_NOISE_FACTOR` 2.0 → **1.65**(높음 1.45 · 낮음 2.2). `MAX_NOISE_FLOOR` 4000 → **600**(배경 소음이 커도 임계값이 무한정 높아지지 않게). `MIN_ACTIVE_MS` 240 → **180**, `MIN_UTTERANCE_MS` 420 → **300**, `ONSET_FRAMES` **2** 유지. `config.json` `vadMinRms` 120 |
| 상태 점 시각 피드백 | `HandsFreeSessionManager.kt`, `FloatingOverlayService.kt` | VAD 대기 상태 `State.WAITING` 추가. 상태 점이 **주황(VAD 대기) → 보라(Listening, `dot_recording`) → 노랑(처리 중 `THINKING`, `dot_thinking`)** 으로 말을 시작하자마자 바로 바뀝니다. 민감 앱 일시정지는 빨강 유지 |
| 사용자 언어 발화 조용한 무시 완화 | `GeminiPrefs.kt`, `releases/config.json`, `HandsFreeSessionManager.kt` | `commandLanguageInstruction()` 에서 "no clear user command" 문구를 빼고, 다른 언어 배경 미디어 대사나 순수 잡음일 때만 침묵하도록 변경. 사용자 언어(예: 한국어) 음성이 조금이라도 들리면 `heard` 에 적고 명령이면 실행, 불명확하면 `"잘 못 들었어요, 한 번만 다시 말씀해 주세요"` 처럼 짧게 반응합니다. Gemini 가 `heard` 를 채웠는데 빈 응답을 돌려주면 앱이 `hf_unclear_reply` 로 다시 말해 달라고 안내합니다 |
| 버전·다국어·배포 | `app/build.gradle.kts`, `values*/strings.xml`, `releases/config.json` | `versionCode 11`, `versionName "0.5.3"`. 새 문자열 2개 추가 후 세 언어 **387개 키 100% 동기화**. `config.json` `latestVersionCode: 11`, `latestVersionName: "0.5.3"`, 새 `releaseNotes` |

---

## 5.0.2 변경 사항 (잘린 JSON 원문 노출 수정)

| 항목 | 파일 | 내용 |
|---|---|---|
| 최대 출력 토큰 확대 | `GeminiClient.kt` | `MAX_OUTPUT_TOKENS` 800 → 2048. 한국어·일본어가 유니코드 이스케이프로 길어져도 응답 JSON 이 중간에 잘리지 않게 함 |
| `heard` 길이 제한 · 원문 출력 지시 | `GeminiClient.kt` | `SYSTEM_PROMPT` 에 `heard`(받아쓰기)는 **최대 50자 이내**로 짧게, 한국어·일본어는 유니코드 이스케이프 없이 UTF-8 원문 그대로 적고, 항상 닫는 중괄호까지 완전한 JSON 하나로 답하라고 명시 |
| 잘린 JSON 방어 파싱 | `GeminiClient.kt` | `parseReply()` 가 `JSONObject` 파싱에 실패해도 절대 JSON 원문을 `speech` 로 반환하지 않음. 정규식으로 `speech`·`heard`·`lang`·`stop`·`continue_loop`·`actions` 를 복구하고(유니코드 이스케이프 해석 포함, 잘린 문자열은 끝까지 읽음) 복구된 `speech` 와 `actions` 가 모두 없으면 조용히 빈 응답(`speech=""`, `actions=[]`)으로 처리. `speech` 안에 JSON 이 통째로 들어온 이중 인코딩도 펼쳐서 방어 |
| 버전·배포 | `app/build.gradle.kts`, `releases/config.json` | `versionCode 10`, `versionName "0.5.2"`. `config.json` `latestVersionCode: 10`, `latestVersionName: "0.5.2"`, 새 `releaseNotes` |

---

## 5.0.1 변경 사항 (503/429 자동 폴백 · 핸즈프리 안정화 · 작은 목소리 인식률 개선)

| 항목 | 파일 | 내용 |
|---|---|---|
| 503/429/타임아웃 자동 예비 모델 폴백 | `GeminiClient.kt`, `RemoteConfigManager.kt`, `releases/config.json`, `GeminiPrefs.kt` | 지금 모델 호출이 HTTP 503·429·타임아웃(`SocketTimeoutException`)·`UnknownHostException` 등 일시적 오류로 실패하면 곧바로 에러를 보여 주지 않고 예비 모델(`gemini-2.5-flash` → `gemini-3.5-flash` → `gemini-flash-latest`, 중복 제거·최대 3개, 각 12초 타임아웃)을 순서대로 자동 재시도. 성공하면 `VoicePilotLog` 에만 `원래 모델 혼잡 → 예비 모델(…)로 자동 성공` 을 남기고 사용자에게는 정상 답변·액션을 반환. 모든 예비 모델이 실패할 때만 마지막 오류 표시. 예비 모델 순서는 `config.json` 의 `fallbackModels` 배열로 원격 변경 가능 |
| 핸즈프리 오인 종료 방지 | `HandsFreeSessionManager.kt`, `GeminiClient.kt`, `GeminiLiveClient.kt` | `containsStopWord` 를 `"핸즈프리 종료/핸즈프리 정지/핸즈프리 꺼/보이스파일럿 종료/보이스파일럿 꺼/stop hands free/quit voicepilot/ハンズフリー終了"` 처럼 **핸즈프리·VoicePilot 자체를 끄는 명확한 표현**만 인정하도록 축소. `"정지·그만·스톱·stop·영상 정지"` 같은 말이나 유튜브 대사에는 세션이 꺼지지 않음. Gemini REST·Live 프롬프트와 `stop_hands_free` 툴 설명에도 `stop` 은 명확한 핸즈프리 종료 표현에만 쓰라고 명시 |
| VAD 오류 자동 복구 | `HandsFreeSessionManager.kt` | `onVadError` 에서 즉시 종료하지 않고 0.8초 뒤 VAD 루프를 자동 재시작(연속 3회 실패 시에만 종료). 새 루프가 약 0.3초(10프레임) 정상으로 오디오를 읽으면 연속 실패 횟수 초기화 |
| 작은 목소리 자동 음량 증폭 | `VoiceQueryRecorder.kt`, `HandsFreeSessionManager.kt` | WAV 로 묶기 전 16-bit PCM 피크 진폭을 측정해 목표 피크 20000(-4dBFS)까지 최대 6.0배 선형 증폭, `[-32767, 32767]` 클램프. 피크 < 120(완전 무음/초저잡음)이면 증폭하지 않음 |
| 하드웨어 AGC · VAD 감도 상향 | `HandsFreeSessionManager.kt`, `GeminiLiveClient.kt`, `VoiceQueryRecorder.kt`, `RemoteConfigManager.kt`, `config.json` | `AudioRecord` 초기화 시 `AutomaticGainControl.create(audioSessionId)` 를 함께 활성화(가능할 때). VAD 기본(보통) 최소 발화 RMS 350 → 220, 높음 180 → 110, `SPEECH_NOISE_FACTOR` 2.4 → 2.0, `config.json` `vadMinRms` 220 |
| 버전·다국어 | `app/build.gradle.kts`, `values*/strings.xml`, `releases/config.json` | `versionCode 9`, `versionName "0.5.1"`. 새 문자열 7개까지 세 언어 **385개 키 100% 동기화**. `config.json` `latestVersionCode: 9`, `latestVersionName: "0.5.1"`, `fallbackModels` 추가, 새 `releaseNotes` |

---

## 5.0 변경 사항 (범용 폰 제어 · 다중 스텝 자율 루프 · 풍선말)

| 항목 | 파일 | 내용 |
|---|---|---|
| 이름 기반 클릭 `click_text` / `long_click_text` | `VoicePilotAccessibilityService.kt`, `ActionExecutor.kt` | 활성 창(`rootInActiveWindow`)과 모든 상호작용 창(`windows`)을 탐색해 `text` 또는 `contentDescription`이 정확히 일치·포함되는 visible 노드를 찾음(정확 일치 > 앞부분 > 단어 경계 > 부분 포함, 같으면 짧은 글자·작은 면적 우선). 노드 또는 클릭 가능한 부모에 `ACTION_CLICK`/`ACTION_LONG_CLICK` → 실패 시 노드 `bounds` 중심으로 `clickAt`/`longPressAt` 폴백 |
| 비율 좌표 · 제스처 · 대기 | `ActionExecutor.kt`, `VoicePilotAccessibilityService.kt` | `click_pct(x_pct,y_pct)` 0~1000 정규화 좌표를 `getScreenSize()`로 픽셀 변환(스크린샷 해상도 오차 제거). `double_tap`/`double_tap_pct`(100ms 간격 2연속 탭), `long_click`/`long_click_pct`(600ms), `wait(ms)`(100~3000ms, 백그라운드 `Thread.sleep`) |
| 시스템 패널 · 설정 · URL | `ActionExecutor.kt` | `notifications` / `quick_settings` / `recents` (`GLOBAL_ACTION_NOTIFICATIONS/QUICK_SETTINGS/RECENTS`). `open_settings(section)` — `wifi`·`bluetooth`·`sound`·`display`·`battery`·`accessibility`·기본 설정 화면을 `FLAG_ACTIVITY_NEW_TASK`로 바로 열기. `open_url(url)` — `ACTION_VIEW`로 웹사이트·구글 검색(`https://www.google.com/search?q=...`) 열기 |
| 다중 액션 실행 | `ActionExecutor.kt` | `executeActions(JSONArray)` / `executeActions(String)` — 최대 5개 액션을 순서대로 실행, `wait`는 백그라운드에서 대기 |
| 다중 스텝 자율 루프 (최대 3턴) | `GeminiClient.kt`, `HandsFreeSessionManager.kt` | 응답 JSON을 `{"lang","speech","actions":[...],"continue_loop":false,"heard","stop"}`로 확장(기존 단일 `action` 하위 호환). `buildPromptText()`에 실제 폰 화면 크기 `screen: {W}x{H}` 포함. `continue_loop: true`면 액션 실행 후 **450ms 대기 → 최신 스크린샷 + 최신 UI 트리로 Gemini 재호출**(최대 3턴). 예: 유튜브 영상 중앙 `click_pct` 탭 → 컨트롤 바가 뜬 뒤 `click_text("전체화면")`. 한 번에 끝나는 명령은 `continue_loop: false`로 즉시 종료. 최종 턴의 `speech`만 TTS로 읽음 |
| Live 모드 툴 보강 | `GeminiLiveClient.kt` | `click_text`, `long_click_text`, `click_pct`, `double_tap`, `double_tap_pct`, `long_click`, `long_click_pct`, `wait`, `notifications`, `quick_settings`, `recents`, `open_settings`, `open_url` 툴 추가. 동적 화면 크기 안내, 툴 실행 450ms 뒤 새 UI 트리 + 새 스크린샷 즉시 전송 |
| 미디어 일시정지 안내 | `GeminiClient.kt`, `GeminiLiveClient.kt`, `config.json` | 화면이 켜져 있고 유튜브 등이 보이면 `click_text("일시정지"/"Pause")` 또는 영상 탭 후 정지 버튼, 화면이 꺼졌거나 백그라운드면 `media_pause`를 쓰도록 프롬프트에 명시 |
| 접힌 버블 풍선말 | `FloatingOverlayService.kt`, `overlay_speech_bubble.xml`, `bg_overlay_speech_bubble.xml` | 패널을 접어 NV 버블만 떠 있을 때도 음성 질문·AI 대답을 `🗣️ "내 말" / AI 대답` 작은 말풍선 창으로 표시. 버블 옆(공간 부족 시 아래/위), 7초 뒤 페이드아웃, 탭하면 즉시 닫힘. 펼친 패널은 기존 `tvOverlayAiAnswer`(13sp로 확대) |
| 버전·다국어 | `app/build.gradle.kts`, `values*/strings.xml`, `releases/config.json` | `versionCode 8`, `versionName "0.5.0"`. 세 언어 **378개 키 100% 동기화**. `config.json` `latestVersionCode: 8`, `latestVersionName: "0.5.0"`, 새 `releaseNotes`·규칙 |

---

## 4.3 변경 사항 (화면 꺼짐·잠금 상태 미디어 제어 · 호출어 모드)

| 항목 | 파일 | 내용 |
|---|---|---|
| 화면 꺼짐 대기 (WAKE_LOCK) | `AndroidManifest.xml`, `HandsFreeSessionManager.kt` | `WAKE_LOCK` 권한 추가. 핸즈프리 시작 시 `PowerManager.PARTIAL_WAKE_LOCK`(태그 `VoicePilot:HandsFreeSession`)을 잡아 화면이 꺼져도 CPU·마이크가 계속 대기. 세션 종료(`stop`)·긴급 정지·서비스 종료 시 반드시 `release()` 하고, 안전상 11분 타임아웃 |
| 배터리 제한 없음 안내·버튼 | `MainActivity.kt`, `activity_main.xml` | 4단계 카드에 **"화면 꺼짐 중에도 유지 (배터리 제한 없음 설정)"** 상태 표시(허용됨 ✅ / 아직 허용 안 됨)와 **배터리 제한 없음 설정 열기** 버튼. 클릭 시 `Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` 로 바로 이동(실패 시 앱 상세 설정으로 폴백), 돌아오면 `isIgnoringBatteryOptimizations` 로 상태 갱신 |
| 잠금 상태 미디어·음량 액션 8종 | `ActionExecutor.kt` | `media_play` / `media_pause` / `media_toggle` / `media_next` / `media_previous` → `AudioManager.dispatchMediaKeyEvent(KEYCODE_MEDIA_PLAY/PAUSE/PLAY_PAUSE/NEXT/PREVIOUS)` (ACTION_DOWN+UP). `volume_up` / `volume_down` / `volume_mute` → `AudioManager.adjustStreamVolume(STREAM_MUSIC, ADJUST_RAISE/LOWER/TOGGLE_MUTE, FLAG_SHOW_UI)`. 화면 잠금 해제·접근성 서비스 없이 OS 수준에서 동작. 액션 별칭(`pause`, `next`, `mute` 등)도 지원 |
| REST 프롬프트·Live 툴 추가 | `GeminiClient.kt`, `GeminiLiveClient.kt` | "재생해·다시 틀어" → `media_play`, "일시정지·멈춰·pause" → `media_pause`, "다음 곡·다음 영상" → `media_next`, "이전 곡" → `media_previous`, "소리 키워/줄여/음소거" → `volume_up`/`volume_down`/`volume_mute` 로 즉시 매핑. Live `functionDeclarations` 와 `executeTool` 에 8개 툴 추가. **"일시정지·멈춰·pause" 는 핸즈프리 종료(stop_hands_free)가 아니라 미디어 일시정지**라고 명시하고, VAD `containsStopWord` 도 `일시정지·一時停止·재생 정지` 를 종료 단어로 오인하지 않도록 수정 |
| 호출어 모드 ("노아") | `GeminiPrefs.kt`, `MainActivity.kt`, `activity_main.xml`, `GeminiClient.kt`, `GeminiLiveClient.kt` | 4단계 카드에 **호출어 모드 (말 앞에 '노아' 붙일 때만 반응)** ON/OFF 스위치(기본 OFF). 켜면 시스템 프롬프트에 `Wake-word mode is ON: ONLY execute commands or answer when the user addresses '노아' (or 'Noah', 'ノア', '파일럿', 'Pilot'). If the speech does not contain the wake word (such as background YouTube dialogue), ignore it silently ...` 지시를 추가해 한국어 유튜브 대사에는 반응하지 않음 |
| 원격 규칙 정리 | `RemoteConfigManager.kt`, `releases/config.json` | 0.4.2 캐시에 남아 있던 "volume(음량)은 할 수 없다" 규칙 줄을 프롬프트에서 자동 제거. `config.json` 도 `latestVersionCode: 7`, `latestVersionName: "0.4.3"`, 새 `releaseNotes`·미디어 규칙으로 갱신 |
| 버전·다국어 | `app/build.gradle.kts`, `values*/strings.xml` | `versionCode 7`, `versionName "0.4.3"`. 새 문자열까지 세 언어 **361개 키 100% 동기화** |

---

## 4.2 변경 사항 (원격 규칙·업데이트·민감도·유튜브 속 음성 인식)

| 항목 | 파일 | 내용 |
|---|---|---|
| 원격 두뇌 규칙·설정 | `RemoteConfigManager.kt` (신규), `releases/config.json` (신규) | GitHub의 `https://raw.githubusercontent.com/reachman08/voice-pilot/main/releases/config.json` 을 앱 시작 시(및 **업데이트 &amp; 규칙 확인** 버튼 클릭 시) `HttpURLConnection` 으로 받아 SharedPreferences 에 캐시. 오프라인·실패·JSON 오류 시 **기존 캐시 → 내장 기본값** 순으로 안전 폴백 |
| config.json 항목 | `releases/config.json` | `latestVersionCode: 6`, `latestVersionName: "0.4.2"`, `apkUrl`, `releaseNotes`, `extraPromptRules`(Gemini 시스템 프롬프트에 덧붙일 최신 규칙), `extraAppAliases`(앱 이름 → 패키지명, 예: `카톡 → com.kakao.talk`, `라인 → jp.naver.line.android`), `vadMinRms`, `vadSilenceMs` |
| 원격 규칙 연결 | `GeminiClient.kt`, `GeminiLiveClient.kt`, `ActionExecutor.kt`, `HandsFreeSessionManager.kt` | `extraPromptRules` 를 3단계 REST·4단계 Live 시스템 프롬프트 끝에 덧붙임. `extraAppAliases` 를 `launchAppByNameOrPackage` 의 별칭 검색에 추가. `vadMinRms`·`vadSilenceMs` 를 사용자가 민감도를 직접 고르지 않았을 때 VAD 기준값·종료 무음 시간으로 사용 |
| 앱 내 새 버전 확인 | `AppUpdater.kt` (신규), `MainActivity.kt`, `activity_main.xml` | 메인 화면 맨 위 **"앱 버전 &amp; 업데이트"** 카드: 현재 버전(`v0.4.2`) 표시 + **업데이트 &amp; 규칙 확인** 버튼. 원격 `latestVersionCode` 보다 설치된 versionCode 가 낮으면 **새 버전 내려받아 설치** 버튼과 `releaseNotes` 를 표시. 0.4.2 설치 직후에는 **최신 버전입니다 ✅** 로 표시 |
| 원클릭 다운로드·설치 | `AppUpdater.kt`, `AndroidManifest.xml`, `res/xml/file_paths.xml` (신규) | `HttpURLConnection` 으로 APK 를 앱 전용 저장소(`filesDir/apk/VoicePilot-update.apk`)에 내려받고, `androidx.core:core-ktx:1.13.1` 의 `FileProvider`(`${applicationId}.fileprovider`)로 시스템 설치 화면(`application/vnd.android.package-archive`)을 엶. `REQUEST_INSTALL_PACKAGES` 권한 추가. '출처를 알 수 없는 앱 설치' 권한이 없으면 설정 화면을 열고, 돌아왔을 때 자동으로 이어서 설치 |
| 음성 민감도 선택 | `MainActivity.kt`, `activity_main.xml`, `RemoteConfigManager.kt` | 4단계 카드에 **낮음 / 보통 / 높음** 버튼과 현재 기준값(threshold · 무음 시간) 표시. 고르지 않으면 원격 기본값(`vadMinRms`·`vadSilenceMs`) 사용. 낮음: 기준 700·배수 3.6·무음 1.4초, 보통: 350·2.4·1.2초, 높음: 180·1.7·1.0초 |
| 유튜브 재생 중 음성 인식 (오디오 포커스) | `MediaAudioFocus.kt` (신규), `HandsFreeSessionManager.kt` | `AudioManager` 로 **발화가 감지되어 녹음을 시작한 순간에만** `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` 요청 → 유튜브 소리를 잠깐 줄임. 응답·TTS 가 끝나고 대기로 돌아오면 `abandonAudioFocusRequest` 로 소리 복구. **대기·캘리브레이션 중에는 포커스를 잡지 않아** 유튜브가 정상 재생됨. 더블탭 1회 듣기는 `AUDIOFOCUS_GAIN_TRANSIENT` 로 유튜브를 잠깐 멈춤 |
| VAD 종료 판단·최대 녹음 보강 | `HandsFreeSessionManager.kt` | 최대 발화 길이 **12초 → 7초**(더블탭 1회 듣기는 6초). 미디어 더킹으로 배경이 작아지면 소음 바닥을 빠르게 낮추고, 발화 피크의 35% 아래로 떨어지는 에너지 급하강이 0.7초 이어지면 문장 종료로 판단(기본 무음 1.2초와 함께) |
| NV 버블 더블탭 바로 듣기 | `FloatingOverlayService.kt`, `HandsFreeSessionManager.kt` | 핸즈프리 활성 중 접힌 **NV 버블을 두 번 톡톡(더블탭)** → `triggerListenNow()`: 미디어를 `AUDIOFOCUS_GAIN_TRANSIENT` 로 잠깐 멈추고 바로 1회 녹음·처리 후 다시 대기 + 유튜브 복구. 싱글탭 = 패널 열기(더블탭 확인을 위해 약 0.3초 뒤 열림), 롱프레스 = 긴급 정지는 그대로 |
| 내 명령 언어 설정 | `GeminiPrefs.kt`, `GeminiClient.kt`, `GeminiLiveClient.kt`, `HandsFreeSessionManager.kt`, `MainActivity.kt` | 4단계 카드에 **자동 (모든 언어) / 한국어 (ko) / 日本語 (ja) / English (en)** 버튼(기본 자동). 언어를 고르면 시스템 프롬프트에 `LANGUAGE RULE: The user speaks ONLY in …` 를 추가해 유튜브 등 다른 언어의 배경 대사를 무시하게 함. Gemini 가 `speech=""` · `action=null` 로 답하면 **TTS 없이 조용히 무시**하고 다시 대기 |
| 빌드 설정 | `gradle.properties`, `app/build.gradle.kts` | `android.useAndroidX=true`, `androidx.core:core-ktx:1.13.1` 추가, `versionCode 6`, `versionName "0.4.2"` |
| 다국어 | `values/strings.xml`(en), `values-ko`, `values-ja` | 새 문자열까지 세 파일 **342개 100% 동기화** (누락 0, 미사용 0, 포맷 인자 불일치 0) |
| 자동 APK 빌드 | `.github/workflows/main.yml` | main 브랜치에 올리면 자동 실행 (변경 없음) |

### 4.2 동작 요약

- **앱을 열 때마다**: 저장된 원격 설정을 먼저 화면에 보여 주고, 조용히 `config.json` 을 다시 받아 최신 버전·규칙으로 갱신합니다. 인터넷이 없으면 저장해 둔 규칙을 그대로 씁니다.
- **업데이트 &amp; 규칙 확인 버튼**: 원격 설정을 즉시 다시 받아 "최신 버전입니다 ✅" 또는 "새 버전 v0.4.2…" 를 표시합니다. 새 버전이 있으면 **새 버전 내려받아 설치** 버튼이 나타나고, 누르면 내려받기 진행률 → 시스템 설치 화면 순서로 진행됩니다.
- **원격 규칙 바꾸기**: GitHub에서 `releases/config.json` 의 `extraPromptRules`·`extraAppAliases`·`vadMinRms`·`vadSilenceMs` 만 고쳐 올리면, 앱을 다시 설치하지 않아도 다음 확인 때부터 새 규칙이 적용됩니다. (`latestVersionCode`·`latestVersionName` 도 함께 올리면 앱이 새 버전을 안내합니다)
- **유튜브를 보면서 명령할 때**: ① 평소처럼 말하면 발화가 감지된 순간 자동으로 유튜브 소리가 줄고(duck) 내 말을 듣습니다. 응답이 끝나면 유튜브 소리가 돌아옵니다. ② 유튜브 소리가 너무 커서 자동 감지가 어려우면 **NV 버블을 두 번 톡톡** → 유튜브가 잠깐 멈추고 바로 1회 듣습니다. ③ 4단계 카드의 **내 명령 언어**에서 **한국어 (ko)** 를 고르면 유튜브의 일본어·영어 대사를 무시하고 한국어 명령에만 반응합니다. ④ 주변이 시끄럽거나 작은 목소리가 안 잡히면 **음성 민감도**를 조절하세요.

---

## 4.1 변경 사항 (음성·스크롤 개선)

| 항목 | 파일 | 내용 |
|---|---|---|
| 스크롤 방향 명확화 | `GeminiClient.kt` (시스템 프롬프트), `GeminiLiveClient.kt` (툴 설명·시스템 지시) | `scroll_down` = 페이지에서 **더 아래쪽 내용** 보기(아래로 내려줘·밑으로 내려·다음 내용·scroll down·下にスクロール), `scroll_up` = **더 위쪽 내용** 보기(위로 올려줘·위쪽으로 올라가·이전 내용·scroll up·上にスクロール)로 고정. 한국어·일본어 표현은 **손가락 움직임이 아니라 보고 싶은 내용 기준**이며, "위로 올려줘"는 절대 손가락을 위로 미는 동작(scroll_down)으로 해석하지 않도록 명시 |
| VAD 음성 감지 완화 | `HandsFreeSessionManager.kt` | 최소 발화 RMS **550 → 350**, 소음 바닥 배수 **3.0 → 2.4**, 프리롤 **300ms → 500ms**(17프레임), 발화 종료 무음 대기 **900ms → 1200ms**, 캘리브레이션 **1.2초 → 0.8초** |
| 들린 내 말 표시 | `GeminiClient.formatWithHeard`, `HandsFreeSessionManager.kt`, `FloatingOverlayService.kt`, `MainActivity.kt` | Gemini가 받아쓴 내 말(`heard`)이 있으면 플로팅 패널 자막과 메인 화면 답변란에 `🗣️ "..."` 형태로 답변 위에 함께 표시. Live 모드의 입력 받아쓰기도 `🗣️ "..."` 로 표시 |
| 버전 | `app/build.gradle.kts` | `versionCode 5`, `versionName "0.4.1"` |

---

## 4단계에서 새로 들어간 기능

| 기능 | 파일 | 설명 |
|---|---|---|
| Live WebSocket 클라이언트 (엔진 A) | `GeminiLiveClient.kt` (신규) | OkHttp WebSocket(`pingInterval` 10초)으로 Gemini Multimodal Live API(`wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent`)에 연결. `setup` 메시지에 Live 모델·`responseModalities:["AUDIO"]`·다국어 자동 인식 systemInstruction·`tools.functionDeclarations`(click / scroll_down / scroll_up / swipe / type / back / home / launch_app / stop_hands_free) 등록 |
| 실시간 음성·화면 스트리밍 | `GeminiLiveClient.kt` | 마이크 16kHz 16-bit PCM(`VOICE_COMMUNICATION` + 가능 시 `AcousticEchoCanceler`)을 100ms 단위 base64 로 `realtimeInput.mediaChunks`(`audio/pcm;rate=16000`) 전송. 화면 캡처 세션(`ScreenCaptureService.captureJpeg`)을 약 1초(1 FPS) 간격으로 `image/jpeg` 전송. 발화/액션 직후·주기적으로 `dumpCurrentUi()` 요약 텍스트를 `realtimeInput.text` 로 보완 전송 |
| 즉시 재생 + Barge-in + 툴 실행 | `GeminiLiveClient.kt` | 서버의 24kHz PCM(`serverContent.modelTurn.parts[].inlineData`)을 `AudioTrack`으로 즉시 스트리밍 재생. 서버 `interrupted:true` 또는 로컬 VAD 가 사용자 음성을 크게 감지하면 `AudioTrack.pause()/flush()` 로 즉시 끊음. `toolCall.functionCalls` 수신 시 `ActionExecutor.executeAction(...)` 실행 후 `toolResponse` 회신 |
| 자동 VAD 핸즈프리 폴백 (엔진 B) + 통합 세션 제어 | `HandsFreeSessionManager.kt` (신규) | Live 연결이 **4초 안에 `setupComplete` 를 못 받거나** `onFailure`/`onClosed`(권한·모델 미지원·네트워크 오류)가 나면 **즉시 자동으로 VAD 연속 모드로 전환**. 어떤 Gemini API 키로도 버튼 없이 동작 |
| VAD 연속 루프 | `HandsFreeSessionManager.kt` | 주변 소음 바닥(noise floor) 자동 보정 → 말소리 시작 감지 → 녹음 → **1.2초 무음**이면 WAV 로 묶어 스크린샷(`captureJpeg`) + UI 트리(`dumpCurrentUi`)와 함께 기존 3단계 `GeminiClient`(REST 모델)로 전송 → 자막 + `TtsSpeaker` 음성 + `action` 실행 → **TTS 발화가 끝날 때까지 마이크 입력을 게이트(에코 방지)** 한 뒤 자동으로 다시 대기 상태 복귀. "그만 / 정지 / 스톱 / stop / ストップ / やめて" 등을 말하면 세션 자동 종료 |
| 10분 자동 종료 타이머 | `HandsFreeSessionManager.kt` | 시작 후 9분에 "1분 후 자동 종료" 안내(화면 자막 + TTS), 10분에 안전 종료 |
| 민감 앱 보호 | `HandsFreeSessionManager.kt`, `VoicePilotAccessibilityService.kt` | 포그라운드 패키지에 은행·결제·비밀번호 관리자 키워드(`bank`, `pay`, `pass`, `wallet`, `kakaopay`, `toss`, `paypay`, `rakutenpay`, `smbc`, `mufg`, `mizuho`, `sbi` 등)가 감지되면 **화면/마이크 전송과 조작을 멈추고 일시정지 안내**. 앱을 벗어나면 자동 재개 |
| 플로팅 컨트롤러 4단계 UI | `FloatingOverlayService.kt`, `overlay_floating.xml` | 펼친 패널에 **🎙️ 핸즈프리 시작 / ⏹ 핸즈프리 중지** 버튼 추가. 접힌 **NV 버블**은 핸즈프리 활성 중 색(청록)과 깜빡임, 상태 점 색(Live 초록 / VAD 주황 / 민감 앱 빨강)으로 표시. **버블을 길게 누르면 언제든 즉시 긴급 정지**, 패널 **정지**는 전체 종료 |
| 메인 화면 4단계 카드 | `MainActivity.kt`, `activity_main.xml` | **"4단계 · 버튼 없는 핸즈프리 모드"** 카드: Live 모델 선택칸(기본 `gemini-2.5-flash-native-audio-preview-09-2025`) + **🎙️ 핸즈프리 바로 시작** 버튼 + 현재 엔진 상태(`Live WebSocket` / `VAD 연속 모드` / `연결 중…`) 표시. 화면 캡처 세션이 꺼져 있으면 시작 시 화면 공유 동의 창을 먼저 띄움(취소해도 UI 글자만으로 시작) |
| Live 모델 저장 | `GeminiPrefs.kt` | `gemini_live_model` 을 SharedPreferences 에 저장. API 키 저장 버튼을 누르거나 핸즈프리를 시작할 때 Live 모델 칸의 내용도 함께 저장 |
| TTS 완료 감지 | `TtsSpeaker.kt` | `UtteranceProgressListener` 로 `isSpeaking` 추적 + `waitUntilDone()` 추가 (핸즈프리 에코 방지 게이트용) |
| 발화 받아쓰기·정지 감지 | `GeminiClient.kt` | 3단계 REST 응답 JSON 에 `heard`(사용자 발화 받아쓰기)와 `stop`(핸즈프리 종료 의사) 필드 추가. 기존 3단계 동작은 그대로 |
| 의존성 | `app/build.gradle.kts` | `implementation("com.squareup.okhttp3:okhttp:4.12.0")` 추가, `versionCode 5`, `versionName "0.4.1"` |
| 다국어 | `values/strings.xml`(en), `values-ko`, `values-ja` | 새 문자열까지 세 파일 **286개 100% 동기화** (누락 0, 미사용 0, 포맷 인자 불일치 0) |
| 자동 APK 빌드 | `.github/workflows/main.yml` | main 브랜치에 올리면 자동 실행 (변경 없음) |

### 4단계 동작 요약

- **핸즈프리 시작**:
  - 메인 화면 **"4단계 · 버튼 없는 핸즈프리 모드"** 카드의 **🎙️ 핸즈프리 바로 시작** 버튼, 또는 플로팅 패널의 **🎙️ 핸즈프리 시작** 버튼을 누릅니다.
  - 먼저 **엔진 A (Live WebSocket)** 로 연결을 시도합니다. 4초 안에 `setupComplete` 를 받으면 엔진 상태가 **`Live WebSocket`** 으로 표시됩니다.
  - 연결 실패·모델 미지원·네트워크 오류·4초 시간 초과 시 **즉시 자동으로 엔진 B (VAD 연속 모드)** 로 전환합니다. 상태가 **`VAD 연속 모드`** 로 바뀌고, 버튼을 누르지 않아도 말소리를 감지해 동작합니다.
- **엔진 A · Live WebSocket (`GeminiLiveClient.kt`)**:
  - 엔드포인트: `wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key={apiKey}` (OkHttp WebSocket, `pingInterval` 10초)
  - `setup`: `model`(Live 모델, 기본 `gemini-2.5-flash-native-audio-preview-09-2025`), `generationConfig.responseModalities: ["AUDIO"]`, `speechConfig`(voice `Zephyr`), 다국어 자동 인식 systemInstruction(한국어·일본어·영어를 알아듣고 **같은 언어로 짧게** 답하고, 폰 조작 요청이 있으면 **즉시 툴 실행**), `tools.functionDeclarations`:
    `click(x, y)`, `scroll_down()`, `scroll_up()`, `swipe(x1, y1, x2, y2, duration_ms?)`, `type(text)`, `back()`, `home()`, `launch_app(app)`, `stop_hands_free()`
  - 입력: 마이크 16kHz 16-bit PCM(`AudioRecord.AudioSource.VOICE_COMMUNICATION` + 가능 시 `AcousticEchoCanceler`)을 **100ms 단위** base64 `realtimeInput.mediaChunks` (`audio/pcm;rate=16000`)로 계속 전송. 화면 캡처 세션의 최신 프레임을 **약 1초(1 FPS)** 간격으로 `image/jpeg` 로 전송. 발화/액션 직후와 주기적으로 접근성 UI 트리 요약(`dumpCurrentUi()`)을 `realtimeInput.text` 로 보완 전송.
  - 출력: `serverContent.modelTurn.parts[].inlineData`(24kHz PCM)를 `AudioTrack`(USAGE_ASSISTANT, MODE_STREAM)으로 즉시 스트리밍 재생.
  - Barge-in: 서버가 `interrupted: true` 를 보내거나, 로컬 VAD 가 모델 목소리 재생 중 사용자 음성을 크게 감지하면 `AudioTrack.pause()/flush()` 로 즉시 끊고 새 발화를 기다립니다. (이후 그 턴의 남은 오디오는 버리고 다음 턴부터 재생)
  - 툴 실행: `toolCall.functionCalls` 수신 → `ActionExecutor.executeAction(...)` 실행 → `toolResponse.functionResponses` 로 결과 회신 → 잠시 뒤 최신 UI 트리 재전송.
- **엔진 B · VAD 연속 모드 (`HandsFreeSessionManager.VadLoop`)**:
  - 16kHz 모노 `AudioRecord`(0.5.3: VOICE_RECOGNITION → 실패 시 MIC 폴백, 가능 시 AGC)로 주변 소음 바닥(noise floor)을 **자동 보정**(시작·재개 시 약 0.8초 캘리브레이션).
  - 말소리 시작(60ms 이상) 감지 → 500ms 프리롤과 함께 녹음 → **1.2초 무음**(발화 종료) 또는 최대 12초에서 WAV(16kHz 16-bit 모노, 메모리에만) 생성.
  - `ScreenCaptureService.captureJpeg`(세션 활성 시) + `dumpCurrentUi()` 와 함께 기존 **3단계 `GeminiClient`(REST 모델, 기본 `gemini-3.5-flash-lite`)** 로 전송.
  - 응답이 오면 자막 표시 + `TtsSpeaker` 로 읽어 주기 + `action` 이 있으면 `ActionExecutor.executeAction` 실행. **TTS 발화가 완전히 끝날 때까지 마이크 입력을 게이트**(추가 350ms 여유)해서 에코/하울링을 막고, 끝나면 자동으로 다시 듣기 상태로 돌아갑니다.
  - **정지 명령**: 사용자 말에 `그만`, `정지`, `스톱`, `중지`, `종료`, `stop`, `ストップ`, `やめて`, `止めて`, `終了` 등이 포함되면 세션이 자동 종료됩니다. (VAD 모드는 Gemini 응답의 `heard`/`stop` 필드로, Live 모드는 `stop_hands_free` 툴과 입력 받아쓰기로 감지)
- **안전장치**:
  - **10분 자동 종료**: 시작 후 9분에 “1분 후 자동으로 종료됩니다” 안내(자막 + TTS), 10분에 안전 종료.
  - **민감 앱 보호**: 포그라운드 앱 패키지에 아래 키워드 중 하나라도 포함되면 화면 캡처·마이크 전송·툴 실행을 멈추고 패널에 `⚠️ 민감 앱(...)이 앞에 있어 … 일시정지 중입니다` 를 표시합니다. 다른 앱으로 돌아가면 자동 재개.
    `bank`, `pay`, `pass`, `wallet`, `kakaopay`, `kakaobank`, `toss`, `paypay`, `linepay`, `rakutenpay`, `merpay`, `dbarai`, `smbc`, `mufg`, `mizuho`, `sbi`, `shinhan`, `kbcard`, `woori`, `hana`, `bitwarden`, `1password`, `lastpass`, `keepass`, `password`
  - **긴급 정지**: 접힌 **NV 버블을 길게 누르기**(진동 피드백) → 핸즈프리 즉시 종료. 패널의 **⏹ 핸즈프리 중지** 버튼 → 핸즈프리만 종료. 패널의 빨간 **정지** 버튼 → 플로팅 컨트롤러·화면 캡처·핸즈프리 모두 종료.
- **기존 1~3단계 기능 유지**: 스크롤·입력·앱 열기·박수 스크롤·UI 스캔·1회성 화면 캡처·Gemini API 설정·텍스트 질문·🎤 Ask AI·화면 캡처 세션 유지가 그대로 들어 있습니다. (핸즈프리 중에는 마이크를 쓰므로 박수 감지와 🎤 Ask AI 는 잠시 멈춥니다)

### 다국어 지원 (모든 언어)

- 앱 UI는 기기 언어에 맞춰 자동으로 바뀝니다. 영어(`res/values/strings.xml`)가 기본값(전 세계 공용 폴백)이고, 한국어(`res/values-ko/strings.xml`)와 일본어(`res/values-ja/strings.xml`)가 들어 있습니다. 세 파일의 문자열 이름이 **100% 같고**(각 342개), 미사용 문자열이 없으며, 포맷 인자도 모두 일치합니다.
- 화면 읽기(`dumpUiTree()`)는 글자와 설명을 유니코드 원문 그대로 보존하므로 **어떤 언어의 앱 화면도** 읽을 수 있고, Gemini 도 별도 언어 설정 없이 질문 언어를 알아듣고 같은 언어로 답합니다. Live 모드의 systemInstruction 도 한국어·일본어·영어(및 혼용)를 자동 인식해 같은 언어로 짧게 답하도록 지시합니다.

---

## 1. 최신 APK 내려받기

1. 폰 브라우저에서 [releases/VoicePilot-app-debug.apk](https://github.com/reachman08/voice-pilot/raw/main/releases/VoicePilot-app-debug.apk) 를 엽니다.
2. 파일이 내려받아지면 **파일** 앱에서 눌러 설치합니다.
   - "출처를 알 수 없는 앱 설치"가 막혀 있으면 **설정 → 허용**을 누릅니다.
   - Play 프로텍트 경고가 나오면 **설치** 또는 **무시하고 설치**를 누릅니다. (내가 직접 만든 디버그용 앱입니다)
3. GitHub Actions의 빌드 결과에서도 받을 수 있습니다: **Actions → 최신 성공 빌드 → Artifacts → VoicePilot-debug-apk**.

> 이전 단계 앱이 이미 설치되어 있으면 그대로 덮어 설치하면 됩니다. (versionCode 11 / versionName 0.5.3)
> 0.4.2 부터는 앱 맨 위 **"앱 버전 &amp; 업데이트"** 카드의 **업데이트 &amp; 규칙 확인** 버튼으로 새 버전을 확인하고 **새 버전 내려받아 설치** 로 바로 설치할 수 있습니다.

---

## 2. 권한 4가지 켜기 (이전 단계와 동일)

폰에서 **VoicePilot** 앱을 엽니다. 4가지 권한 카드마다 초록색 ✅가 나올 때까지 차례로 켜 주세요.

| 순서 | 권한 | 어떻게 켜나요 | 결과 |
|---|---|---|---|
| 1 | **다른 앱 위에 표시** | 카드의 "다른 앱 위에 표시 설정 열기" 버튼 → 목록에서 **VoicePilot**을 찾아 켜기 → 뒤로 가기 | 상태: 켜짐 ✅ |
| 2 | **접근성 서비스** | "접근성 설정 열기" 버튼 → **설치된 앱** → **VoicePilot 화면 읽기·터치** → 켜기 → 경고창에서 **허용** | 상태: 켜짐 ✅ |
| 3 | **마이크 · 알림** | "마이크 · 알림 권한 요청" 버튼 → 창에서 **허용** | 마이크: 허용 ✅  알림: 허용 ✅ |
| 4 | **화면 캡처** | 핸즈프리를 시작할 때 화면 공유 동의 창이 뜨면 **전체 화면 공유** → **지금 시작** | 화면 캡처 세션: 켜짐 ✅ |

> 4단계 핸즈프리에는 **1·2·3** 권한이 필요하고, 스크린샷까지 보며 화면을 이해하게 하려면 **4(화면 캡처 세션)** 를 켜 두면 됩니다. 시작할 때 화면 공유를 취소해도 UI 트리 글자만으로 핸즈프리가 동작합니다.

---

## 3. 4단계 핸즈프리 사용해 보기

### 3-1. 준비 (한 번만)

1. 맨 위 **"3단계 · Gemini API 설정"** 카드에서 Gemini API 키(`AIza…`)를 붙여넣고 **API 키 저장**을 누릅니다. (키는 코드에 없고 이 폰의 비공개 저장소에만 저장됩니다)
2. 바로 아래 **"4단계 · 버튼 없는 핸즈프리 모드"** 카드의 **Live 모델** 칸은 기본 `gemini-2.5-flash-native-audio-preview-09-2025` 그대로 두거나, 원하면 다른 Live 모델 이름으로 바꿉니다. (`API 키 저장` 또는 핸즈프리 시작 시 함께 저장됩니다)
3. Live 연결이 안 되는 키/모델/네트워크라면 자동으로 VAD 연속 모드로 전환되며, 이때는 **3단계 모델**(기본 `gemini-3.5-flash-lite`)을 사용합니다.

### 3-2. 핸즈프리 시작하기

**방법 A — 메인 화면에서 바로 시작**
1. 4단계 카드의 **🎙️ 핸즈프리 바로 시작** 을 누릅니다.
2. 화면 캡처 세션이 꺼져 있으면 화면 공유 동의 창이 뜹니다 → **전체 화면 공유 → 지금 시작** (취소해도 UI 글자만으로 시작됩니다).
3. NV 버블이 화면에 나타나고 카드의 상태 줄이 **`현재 엔진: Live WebSocket`** 또는 **`현재 엔진: VAD 연속 모드`** 로 바뀝니다.
4. 이제부터는 **버튼을 누르지 않고 말만 하면** 됩니다.

**방법 B — 플로팅 패널에서 시작**
1. 메인 화면 5번 카드의 **플로팅 컨트롤러 시작** 을 눌러 **VP** 버블을 띄웁니다.
2. **VP** 버블을 눌러 패널을 펼치고 **🎙️ 핸즈프리 시작** 을 누릅니다.
3. 패널을 접기(—)거나 다른 앱으로 이동해도 핸즈프리는 계속됩니다. 핸즈프리 중에는 NV 버블이 청록색으로 깜빡입니다.

### 3-3. 말로 사용해 보기

- 그냥 평소 말하듯 말하면 됩니다. (예: "지금 화면에 뭐 있어?", "아래로 스크롤해 줘", "유튜브 열어줘", "저기 눌러줘", "설정 열어서 와이파이 켜 줘", "무슨 뜻이야?")
- **Live WebSocket** 모드에서는 실시간으로 듣고 바로 음성으로 답하며, 필요하면 즉시 툴(click / scroll_down / scroll_up / swipe / type / back / home / launch_app)을 실행합니다.
- **VAD 연속 모드** 에서는 말을 마치고 약 1.2초 조용하면 자동으로 전송됩니다. 답하는 동안에는 마이크가 잠시 꺼져(에코 방지) 있어서, 대답이 끝나면 다시 말하면 됩니다.
- **들린 내 말 확인**: 답변 자막 맨 위에 `🗣️ "..."` 로 Gemini가 받아쓴 내 말이 함께 표시됩니다. (메인 화면 답변란에도 표시)
- **유튜브 속에서도 내 목소리만**: 발화가 시작되면 미디어 소리를 자동으로 줄이고(오디오 포커스 duck), 응답이 끝나면 되살립니다. 유튜브 소리가 너무 크면 **NV 버블을 두 번 톡톡(더블탭)** → 잠깐 멈추고 바로 듣습니다. **내 명령 언어**를 한국어로 고르면 다른 언어의 유튜브 대사는 조용히 무시합니다.
- 한국어·일본어·영어를 섞어 말해도 같은 언어로 짧게 답합니다.
- **말로 종료**: "그만", "정지", "스톱", "stop", "ストップ", "やめて" 등이라고 말하면 핸즈프리 세션이 자동 종료됩니다.

### 3-4. 핸즈프리 끄기 / 긴급 정지

| 방법 | 결과 |
|---|---|
| **NV 버블을 길게 누르기** | 핸즈프리 **즉시 긴급 정지** (진동과 함께 멈춤) |
| 패널의 **⏹ 핸즈프리 중지** | 핸즈프리만 종료 (플로팅 버블은 유지) |
| 패널의 빨간 **정지** | 플로팅 컨트롤러·화면 캡처·핸즈프리 **모두 종료** |
| 말로 "그만 / 정지 / 스톱 / stop / ストップ" | 핸즈프리 자동 종료 |
| 9분 경과 | "1분 후 자동 종료" 안내 (자막 + TTS) |
| 10분 경과 | 핸즈프리 **자동 안전 종료** |

### 3-5. 안전장치

- **10분 자동 종료**: 켜 둔 채 잊어버려도 10분이 지나면 스스로 꺼집니다.
- **민감 앱 보호**: 은행·결제·비밀번호 관리자 앱(패키지에 `bank`, `pay`, `pass`, `wallet`, `kakaopay`, `toss`, `paypay`, `rakutenpay`, `smbc`, `mufg`, `mizuho`, `sbi` 등이 포함)이 화면에 나타나면 화면 캡처·마이크 전송·조작을 **즉시 멈추고** 패널에 `⚠️ 민감 앱(...)이 앞에 있어 … 일시정지 중입니다` 를 표시합니다. 다른 앱으로 돌아가면 자동으로 다시 시작됩니다.
- **에코 방지**: VAD 모드에서는 TTS 가 말을 마칠 때까지 마이크 입력을 게이트해 에코를 막습니다(0.5.3부터 통화용 `AcousticEchoCanceler` 대신 음성 인식용 `VOICE_RECOGNITION` 소스를 씁니다). Live 모드에서는 모델 목소리 재생 중 사용자 음성이 크게 들리면 즉시 모델 목소리를 끊습니다(Barge-in).

### 3-6. 기존 1~3단계 테스트 (그대로 사용 가능)

- **3단계 Gemini 테스트 카드**: 화면 캡처 세션 시작, 텍스트로 질문, 답변 자막 + TTS + 1회 액션 실행.
- **플로팅 패널 🎤 Ask AI**: 버튼을 누르고 말해 묻는 기존 방식(핸즈프리 중에는 잠시 비활성).
- **2단계 로컬 동작 테스트 카드**: 즉시/3초 후 스크롤 ↓, 스크롤 ↑, 박수 스크롤 ON/OFF, 앱 열기 테스트, 입력 테스트, 실시간 마이크 상태, UI 트리 읽기, 실행 로그.
- **1단계 권한 카드**: 다른 앱 위에 표시, 접근성, 마이크·알림, 화면 캡처 1회 테스트.

로그는 폰에서 `adb logcat -s VoicePilot` 로도 볼 수 있습니다.

---

## 4. 안 될 때 해결 방법

| 증상 | 해결 방법 |
|---|---|
| 핸즈프리 상태가 `VAD 연속 모드` 로 바뀜 | Live 모델을 이 API 키로 쓸 수 없거나 4초 안에 연결되지 않은 경우입니다. 자동 폴백이라 정상 동작하며, 로그에 이유(`Live 사용 불가(...) → VAD 연속 모드로 자동 전환`)가 남습니다. Live 를 쓰고 싶으면 Live 모델 이름을 키에서 허용하는 모델(예: `gemini-2.0-flash-exp`)로 바꿔 보세요. |
| `API 키가 없습니다` / `Gemini API 키가 없습니다` | 맨 위 Gemini API 설정 카드에서 키를 입력하고 **API 키 저장**을 누르세요. |
| 핸즈프리 시작 버튼을 눌러도 반응이 없음 | 마이크 권한(3번)·다른 앱 위에 표시(1번)·접근성 서비스(2번)가 켜짐 ✅인지 확인하세요. 패널 상태 줄과 로그에 이유가 남습니다. |
| 화면을 못 보고 UI 글자로만 답함 | 화면 캡처 세션이 꺼져 있으면 스크린샷 없이 UI 트리로만 동작합니다. 메인 화면 3단계 카드의 **화면 캡처 세션 시작** 또는 핸즈프리 시작 시 뜨는 **전체 화면 공유 → 지금 시작**을 눌러 주세요. |
| 스크린샷·화면 전송이 멈춤 (`민감 앱 ... 일시정지 중`) | 은행·결제·비밀번호 앱이 화면에 있으면 자동으로 멈춘 것입니다. 다른 앱으로 돌아가면 자동 재개됩니다. |
| 내 말이 잘 안 들림 | 폰을 입에서 20~30cm 정도 두고 또박또박 말하세요. VAD 모드는 말을 마친 뒤 1.2초 조용해야 전송됩니다. 주변 소음이 크면 첫 0.8초 정도 조용히 기다린 뒤 말하세요. 자막 맨 위의 `🗣️ "..."` 로 실제로 어떻게 들렸는지 확인할 수 있습니다. |
| 유튜브를 보다가 내 말을 못 알아듣거나 영상 소리에 반응함 | 4.2부터 발화가 감지되면 유튜브 소리가 자동으로 줄어듭니다. 그래도 안 되면 **NV 버블 더블탭**으로 유튜브를 잠깐 멈추고 바로 말하세요. 4단계 카드의 **내 명령 언어**를 **한국어 (ko)** 로 고르면 일본어·영어 유튜브 대사는 무시합니다. 4.3의 **호출어 모드**를 켜면 "노아 재생해"처럼 '노아'를 붙인 명령에만 반응합니다. 필요하면 **음성 민감도**를 높음/낮음으로 바꿔 보세요. |
| 화면이 꺼지면 핸즈프리가 멈춤 | 4단계 카드의 **배터리 제한 없음 설정 열기** 버튼 → 목록에서 VoicePilot을 찾아 **제한 없음(배터리 최적화 제외)** 으로 바꿔 주세요. 4.3은 핸즈프리 중 `PARTIAL_WAKE_LOCK` 을 잡아 화면이 꺼져도 계속 대기합니다. |
| 잠금 상태에서 "다음 곡·일시정지"가 안 됨 | 4.3은 OS 미디어 키(`dispatchMediaKeyEvent`)를 사용합니다. 유튜브·음악 앱이 알림/잠금 화면에 미디어 컨트롤을 표시해야 반응하며, 일부 앱은 잠금 상태에서 미디어 키를 무시할 수 있습니다. |
| 대답이 질문과 다른 언어로 옴 | 질문 언어를 자동으로 판단합니다. 같은 언어로 다시 말해 보세요. VAD 모드는 3단계 모델을 쓰므로 모델을 `gemini-2.5-flash` 등으로 바꿔 볼 수 있습니다. |
| 대답 소리가 안 남 (VAD 모드) | 폰의 미디어 음량과 TTS 엔진(설정 → 언어 및 입력 → 텍스트 음성 변환)을 확인하세요. Live 모드 소리가 안 나면 미디어 음량을 확인하세요. |
| 스크롤·입력·앱 열기·터치가 안 됨 | 2번 **접근성 서비스**가 켜짐 ✅인지 확인하세요. 로그에 "접근성 서비스가 꺼져 있어…" 가 남습니다. |
| Live 연결이 자꾸 끊기거나 느림 | Wi-Fi/모바일 데이터 연결을 확인하세요. 1초마다 화면 JPEG 를 보내므로 데이터를 조금 씁니다. pingInterval 10초로 연결 끊김을 감지하며, 끊기면 VAD 연속 모드로 자동 전환됩니다. |
| 에코(내 목소리가 다시 들리며 멈춤)가 심함 | VAD 모드는 TTS 가 끝날 때까지 마이크를 자동으로 게이트합니다. 블루투스 스피커 대신 폰 스피커로 가까이에서 사용해 보세요. |
| 화면 캡처가 검게 나옴 | 은행 앱 등 화면 캡처를 막는(FLAG_SECURE) 앱에서는 스크린샷이 비어 있을 수 있고, 민감 앱 보호로 일시정지됩니다. |
| API 연결 테스트가 실패함 | 상태 줄과 로그의 `HTTP …` 메시지를 확인하세요. `API_KEY_INVALID` 면 키를 다시 붙여넣고, `NOT_FOUND` 면 모델 이름을 바꿔 보세요. |
| 플로팅 버블이 안 뜸 | 1번 "다른 앱 위에 표시"가 켜짐 ✅인지 확인하세요. |
| Actions가 빨간 X로 실패 | 실패한 빌드 → **build-apk** → **디버그 APK 빌드** 단계를 펼쳐 빨간 글씨를 확인하세요. |
| 앱 설치가 안 됨 | "출처를 알 수 없는 앱 설치"를 허용했는지 확인하세요. 이미 같은 앱을 설치했다면 그대로 덮어설치하거나 삭제 후 다시 설치합니다. |
| "업데이트 &amp; 규칙 확인"이 실패함 | 인터넷 연결을 확인하세요. 실패해도 저장된 규칙과 이전에 받은 버전 정보로 계속 동작합니다. (로그에 `HTTP …` 가 남습니다) |
| "새 버전 내려받아 설치"가 안 됨 | 잠시 뒤 다시 시도하거나, 폰 브라우저에서 [releases/VoicePilot-app-debug.apk](https://github.com/reachman08/voice-pilot/raw/main/releases/VoicePilot-app-debug.apk) 를 직접 열어 설치하세요. 설정 → 앱 → VoicePilot → **출처를 알 수 없는 앱 설치**를 허용해야 설치 화면이 뜨고, 허용 후에는 메인 화면으로 돌아오면 자동으로 이어서 설치합니다. |
| 접근성 목록에 VoicePilot이 안 보임 | 앱을 한 번 실행했다가 다시 설정 → 접근성 → 설치된 앱에 들어가 보세요. 그래도 없으면 폰을 재부팅해 보세요. |

---

## 5. 폴더 구조

```
android-voice-pilot/
├─ .github/workflows/build-apk.yml      ← GitHub Actions 자동 APK 빌드 (참고용)
├─ releases/                            ← releases/VoicePilot-app-debug.apk, releases/config.json (4.2 원격 규칙·설정)
├─ build.gradle.kts                     ← 플러그인 버전 (AGP 8.7.3, Kotlin 2.0.21)
├─ settings.gradle.kts
├─ gradle.properties
├─ README.md
└─ app/
   ├─ build.gradle.kts                  ← 패키지명, minSdk 33, targetSdk 35, compileSdk 35, version 0.6.4, okhttp 4.12.0, androidx.core:core-ktx 1.13.1
   └─ src/main/
      ├─ AndroidManifest.xml            ← 권한 + <queries>(런처·TTS) + 서비스 3개 + FileProvider + MainActivity
      ├─ java/com/jihoon/voicepilot/
      │  ├─ MainActivity.kt                     ← 권한 상태 + 앱 버전·업데이트 카드 + Gemini API 설정·3단계 테스트 + 4단계 핸즈프리 카드 + 음성 민감도 + 2단계 로컬 테스트
      │  ├─ RemoteConfigManager.kt              ← 4.2: 원격 config.json (규칙·별칭·VAD 기본값·버전) 가져와 캐시
      │  ├─ MediaAudioFocus.kt                  ← 4.2: 유튜브 등 미디어 오디오 포커스 duck/pause/abandon
      │  ├─ AppUpdater.kt                       ← 4.2: 새 버전 확인 + APK 다운로드 + FileProvider 설치 화면
      │  ├─ GeminiPrefs.kt                      ← API 키·모델·Live 모델 SharedPreferences 저장
      │  ├─ GeminiClient.kt                     ← 3단계 REST generateContent(멀티모달), heard/stop 필드 추가, 방어적 JSON 파싱
      │  ├─ GeminiLiveClient.kt                 ← 4단계 엔진 A: Live WebSocket (setup, 16kHz PCM, 1 FPS 화면, 24kHz 재생, Barge-in, 툴 실행)
      │  ├─ HandsFreeSessionManager.kt          ← 4단계 엔진 B: 자동 VAD 폴백 + 통합 세션 제어 + 10분 타이머 + 민감 앱 보호
      │  ├─ VoiceQueryRecorder.kt               ← 16kHz WAV 녹음(메모리, 8초 자동 종료)
      │  ├─ TtsSpeaker.kt                       ← TextToSpeech 싱글톤, lang 별 언어 적용, isSpeaking/waitUntilDone
      │  ├─ ActionExecutor.kt                   ← 스크롤·입력·앱 열기·JSON 액션 실행 + 5.0 click_text/click_pct/더블탭/롱프레스/wait/알림/빠른설정/최근앱/open_settings/open_url/executeActions + 0.5.7 순간이동 커서 연결 + 0.5.8 조금만 스크롤(scroll_down_small/scroll_up_small, amount:"small")
      │  ├─ CursorOverlay.kt                    ← 0.5.7: 순간이동 화살표 커서(약 23dp) + 클릭 리플(14→32dp, 280ms) + 스크롤 방향 궤적 오버레이(터치 차단 없음)
      │  ├─ LocalCommandMatcher.kt              ← 0.5.7~0.5.8: 한국어·영어·일본어 단순 명령 로컬 즉답(일반·조금만 스크롤·재생/일시정지·볼륨·앱 열기·내비게이션)
      │  ├─ VoicePilotAccessibilityService.kt   ← 화면 읽기(dumpUiTree, 0.5.8 유튜브 광고 카드 [AD-SKIP] 표시) + 터치/스와이프 + 입력 칸 찾기 + 포그라운드 패키지
      │  ├─ AudioTriggerEngine.kt               ← 16kHz 마이크 박수 감지 + 소리 레벨/VAD
      │  ├─ FloatingOverlayService.kt           ← 접기/펼치기 NV 버블 + Ask AI + 0.5.6/0.6.1 카메라 다이나믹 아일랜드 응답 알약 + 4단계 핸즈프리 버튼·깜빡임·긴급 정지
      │  ├─ IslandReplyOverlay.kt               ← 0.5.6→0.6.4: 카메라 펀치홀 바로 아래 초슬림 순수 블랙(#000000) 다이나믹 아일랜드 알약(27.5dp·11.5sp·최대 2줄·G/Q 한 글자 표시·감속 모프 등장/빨려 들어가는 숨김·자동 닫힘·탭 닫기)
      │  ├─ EqualizerBadgeView.kt               ← 0.5.6→0.6.4: 15열 세로 점 행렬 이퀄라이저(위 8줄·아래 6줄 반사, 듣기/생각/대기 모드) — 54×48dp 버블에 맞춰 상태 점 3.2dp
      │  ├─ ScreenCaptureService.kt             ← MediaProjection 1회 테스트 + 세션 유지 캡처(captureJpeg)
      │  └─ VoicePilotLog.kt                    ← 최근 로그 보관
      └─ res/
         ├─ layout/activity_main.xml, overlay_floating.xml
         ├─ values/strings.xml              ← 영어 (기본·전 세계 폴백)
         ├─ values-ko/strings.xml           ← 한국어
         ├─ values-ja/strings.xml           ← 일본어
         ├─ xml/accessibility_service_config.xml, file_paths.xml (4.2 FileProvider)
         ├─ drawable/… (bg_overlay_bubble, bg_status_dot, bg_ai_answer, 0.5.8 ic_launcher_background·foreground·monochrome, ic_notification 등)
         ├─ mipmap-anydpi-v26/ic_launcher.xml, ic_launcher_round.xml (0.5.8 점 행렬 적응형 아이콘)
         └─ values/colors.xml, themes.xml
```

### 참고

- 4단계 핸즈프리는 10분 자동 종료와 민감 앱 보호가 들어 있어, 켜 둔 채 잊어버려도 안전하게 멈춥니다.
- API 키는 앱 코드에 들어 있지 않고 이 폰의 비공개 `SharedPreferences` 에만 저장됩니다. 핸즈프리 중 음성·화면·UI 트리 텍스트는 Google Gemini API 로만 전송되며, 기기에 파일로 저장되지 않습니다.
- 4.2의 원격 설정(`releases/config.json`)은 공개 GitHub 페이지에서 작은 JSON 만 내려받으며, API 키나 개인 정보는 보내지 않습니다. 받은 규칙·버전 정보는 이 폰의 `SharedPreferences` 에만 캐시됩니다.
- 새 버전 APK 는 앱 전용 저장소(`filesDir/apk`)에 내려받고 `FileProvider` 로만 설치 화면에 넘기며, 다른 앱은 읽을 수 없습니다.
- Live WebSocket 모델 이름은 메인 화면 4단계 카드에서 바꿀 수 있고, 4초 안에 연결되지 않거나 오류가 나면 자동으로 VAD 연속 모드(3단계 REST 모델)로 전환됩니다.
