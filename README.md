# AIVY LiteRT-LM Translation PoC

Gemma 4 E2B 온디바이스 번역 PoC. 방향별 system prompt 전환 + 번역 결과 실시간 스트리밍 TTS까지 구현된 브랜치.

> STT(음성 입력) 및 SBD(문장 경계 감지) 연동은 미구현 — 다음 단계.

## 기능

- **번역 모드 4종**: 한→영 / 한→중 / 영→한 / 중→한. 드롭다운으로 전환하며, Engine은 유지한 채 Conversation만 재생성하므로 즉시 전환됨 (모드 전환 시 대화 이력 초기화)
- **스트리밍 TTS**: LLM 토큰 스트림을 문장 단위(`. ! ? 。！？` 및 줄바꿈)로 청킹해 생성 중에 순차 재생. `QUEUE_ADD` 기반, Android 플랫폼 TTS 사용
- **다시 듣기**: 마지막 응답 전체 재생
- **백엔드 선택**: GPU / CPU
- **Vision**: 이미지 체크박스 활성화 시 vision backend 포함 Engine 재로드, 이미지 첨부 전송
- **성능 지표**: TTFT, tok/s, 토큰 수를 상태바에 표시

## 모델 배치 (필수)

`gemma-4-E2B-it.litertlm` 파일을 아래 경로 중 한 곳에 넣는다. 탐색 순서:

```
1. /data/local/tmp/gemma-4-E2B-it.litertlm
2. /sdcard/Download/gemma-4-E2B-it.litertlm
3. /storage/emulated/0/Download/gemma-4-E2B-it.litertlm
```

위 경로에 없으면 `/sdcard/Download`에서 확장자 `.litertlm`인 첫 파일을 대신 사용한다 (파일명 무관).

adb 배치 예:

```bash
adb push gemma-4-E2B-it.litertlm /data/local/tmp/
# 또는
adb push gemma-4-E2B-it.litertlm /sdcard/Download/
```

## 요구 사항

- 테스트 기기: Galaxy S25 (Snapdragon 8 Elite) 기준
- Android TTS 엔진(Google Speech Services) + 출력 언어 voice 데이터 설치
  - 한→중 모드는 중국어(zh-CN) voice 데이터 필요: 설정 → 일반 → TTS 출력 → Google TTS 엔진 → 언어 데이터 설치
  - voice 미설치 시 상태바에 "TTS voice 없음" 표시되고 무음으로 동작
- 의존성: `com.google.ai.edge.litertlm` (LiteRT-LM)

## 사용 순서

1. 모델 파일 배치 후 앱 실행
2. 백엔드(GPU/CPU) 선택 → **모델 로드**
3. 번역 모드 선택
4. 텍스트 입력 → **전송** — 번역이 스트리밍 출력되며 동시에 TTS 재생
5. 필요 시 **다시 듣기** / **초기화**(대화 리셋) / **언로드**

## 파일 구성

| 파일 | 역할 |
|---|---|
| `MainActivity.kt` | 화면 상태 관리, Engine/Conversation 생명주기, 모델 로드·전송 로직, `TranslationMode` 정의 |
| `Components.kt` | Compose UI 컴포넌트 (StatusBar, BackendSelector, ModeSelector, ResponseArea, InputArea) |
| `StreamingTtsManager.kt` | 토큰 스트림 문장 청킹 + TTS 큐 관리, 모드별 출력 언어 매핑, 리플레이 |

## 파라미터

- `SamplerConfig(topK = 64, topP = 0.95, temperature = 1.0)`
- `maxNumTokens = 4096`
- 이미지 입력: 최대 1280px 리사이즈, JPEG 85%

## 알려진 제약

- 모드 전환 및 초기화 시 대화 이력이 사라짐 (Conversation 재생성 방식의 의도된 동작)
- TTS 문장 청킹은 구두점 기반 — 모델 출력에 구두점이 없으면 응답 완료 시점에 일괄 재생됨
- Vision 토글은 Engine 전체 재로드를 수반하므로 수 초 소요
