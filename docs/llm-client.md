# LLM 연결과 호출 한도

## 제공자와 교체 경계

현재 선택은 **Google AI Studio API 키 + Gemini 3.5 Flash-Lite**다. 모델 ID는 `gemini-3.5-flash-lite`다. `GeminiLlmTransport`가 Gemini Developer API의 `generateContent`를 호출한다. 프로젝트 ID나 서비스 계정 파일은 이 LLM 연결에 필요하지 않다. 키는 `x-goog-api-key` 헤더로만 전달하고 URL에는 넣지 않는다.

`ValidatingLlmClient`, 공통 `RecordJsonSchema`, 도메인 워커·멱등 처리·호출 한도는 제공자에 의존하지 않는다. 모델 식별자는 `gemini/<LLM_MODEL>`로 기록한다. 모델 변경은 `LLM_MODEL` 설정으로 처리하고 해당 모델의 구조화 출력 지원을 확인한다. 기존 OpenAI 어댑터도 유지하며 `LLM_PROVIDER=openai`, `OPENAI_API_KEY`, `LLM_MODEL`로 선택한다. 두 제공자는 동시에 등록되지 않는다. 제3의 제공자는 새 `LlmTransport`와 조건부 설정 빈을 추가해 연결한다.

## 키 입력과 실행

GitHub에는 `.env.example`만 커밋한다. 실제 `.env`와 `.env.*`는 Git에서 제외된다. 앱은 **실행 작업 디렉터리의 `.env`**를 Java properties 형식으로 읽는다. 각 줄은 `이름=값`이며 따옴표나 `export`를 붙이지 않는다. OS 환경 변수는 이 파일보다 우선한다.

Windows PowerShell에서 저장소 루트 기준으로 처음 한 번:

```powershell
Copy-Item .env.example .env
notepad .env
```

기존 `.env`가 있으면 복사로 덮어쓰지 말고 아래 항목을 추가·수정한다.

```properties
LLM_PROVIDER=gemini
LLM_MODEL=gemini-3.5-flash-lite
GEMINI_API_KEY=여기에_발급받은_실제_키_입력
LLM_MAX_REQUESTS_PER_HOUR=10
```

10은 로컬 개발 확인용 사용자별 시간당 한도이며 운영값이나 Google의 RPM·TPM·RPD 한도가 아니다. API 기능은 [README](../README.md)의 DB·인증 키 설정 후 저장소 루트에서 실행한다. IDE의 Working directory도 저장소 루트로 맞춘다. 키는 채팅·PR·클라이언트 코드에 넣지 않는다.

배포 서버에는 같은 변수들을 배포 플랫폼의 Secret/환경 변수 설정에 직접 등록한다. GitHub에 `.env`를 올릴 필요가 없다. **GitHub Actions Secrets에만 등록해도 실행 중인 서버로 자동 전달되지는 않는다.** 배포 과정이 서버/컨테이너에 변수를 주입해야 한다. 모델·키 변경 후 앱을 재시작한다.

## 실행 설정

| 환경 변수 | 기본값 | 용도 |
| --- | --- | --- |
| `LLM_PROVIDER` | `none` | 현재 선택 `gemini`; 기존 `openai`도 지원 |
| `GEMINI_API_KEY` | 없음 | Google AI Studio에서 발급한 API 키 |
| `LLM_MODEL` | 없음 | 현재 선택 `gemini-3.5-flash-lite` |
| `LLM_MAX_REQUESTS_PER_HOUR` | `0` | 사용자별 시간당 작업 예약 한도 |
| `GEMINI_BASE_URL` | `https://generativelanguage.googleapis.com/v1beta/` | HTTPS 기본 주소; 로컬 테스트만 loopback HTTP 허용 |
| `OPENAI_API_KEY` | 없음 | `openai` 선택 시에만 필요 |
| `OPENAI_BASE_URL` | `https://api.openai.com/v1/` | `openai` 선택 시에만 사용 |
| `LLM_TIMEOUT` | `90s` | 호출 전체 제한, 요청별 timeout과 비교해 짧은 값 적용 |
| `LLM_CONNECT_TIMEOUT` | `10s` | 연결 제한 |
| `LLM_MAX_OUTPUT_TOKENS` | `4096` | 한 응답의 출력 토큰 상한 |
| `LLM_MAX_RESPONSE_BYTES` | `1000000` | JSON 파싱 전 HTTP 응답 크기 상한 |

제공자를 선택했는데 해당 키·모델이 없으면 기동을 실패시킨다. `none`은 실제 어댑터를 등록하지 않는다. 키·일기 원문·제공자 오류 본문은 로그나 공개 실패 응답에 넣지 않는다. Gemini에는 `responseMimeType=application/json`과 `responseJsonSchema`를 전달한다. 종료 이유가 `STOP`인 단일 후보의 텍스트만 사용하고 thinking 파트는 제외한다. 토큰 부족으로 끊긴 응답을 완성된 결과로 저장하지 않는다. OpenAI 전용 `store`·`stream` 설정은 Gemini에 전달하지 않는다.

전체 호출 제한에는 헤더 대기와 본문 수신을 포함하며 AI 작업 임대 10분보다 짧다. 성공 응답도 상한보다 한 바이트 이상 읽지 않고 차단한다. 오류 본문은 읽어 반환하지 않는다. HTTP 자동 재시도는 하지 않는다. 공통 계층은 JSON 객체·중복 키·후속 JSON·알 수 없는 필드·Bean Validation을 검증한다. 원문 인용 여부나 허용 왜곡 유형 같은 의미 검증은 도메인 워커가 수행한다.

- 정상 응답의 잘못된 결과 JSON·도메인 검증 실패·모델 거절: `INVALID_OUTPUT`, 재시도 불가.
- 타임아웃·연결 오류·HTTP 401/429/5xx·잘못된 제공자 응답 형식·출력 토큰 한도로 미완료: `PROVIDER_UNAVAILABLE`, 재시도 가능. 401은 키 설정을 먼저 고쳐야 한다.
- 서버 사용자별 한도 초과: 기존 `RATE_LIMITED` 처리. 제공자 429와 별개다.

## 호출 한도

`mindlog.ai.max-requests-per-hour`는 사용자당 모든 AI 종류를 합친 시간당 예약 한도다. 사용자 요청은 등록할 때, 최종 저장 후 내부 인사이트는 실행할 때 예약한다. 운영값 미결정이므로 기본 0은 요청 차단이다. 승인된 값으로 설정하기 전 실제 AI 기능을 활성화하지 않는다. 정시 경계의 고정 시간창 정책은 구현 선택이며 제공자 자체 토큰/전역 요금 한도를 대체하지 않는다.

IdempotencyService의 최초 실행 callback 안에서 quota.consume를 호출한 뒤 JobStore.submit을 실행한다. 같은 트랜잭션이므로 제출 실패는 한도 차감도 롤백하며 같은 키 재전송은 다시 차감하지 않는다. 실제 호출 실패는 등록 한도를 환급하지 않는다. 사용자 요청 작업의 서버 중단 재실행은 새 사용자 요청이 아니므로 추가 차감하지 않는다. 내부 RECORD_INSIGHT는 최종 저장을 한도 실패로 되돌리지 않기 위해 시작 트랜잭션에서 매 실행 시도마다 차감한다. 정상 중복 실행은 claim되지 않아 추가 차감하지 않는다. 자세한 정책은 [인사이트 워커](record-insight.md)를 참고한다.

V5는 사용자별 현재 시간창 하나만 유지한다. 여러 서버의 동시 예약은 DB 조건부 갱신으로 보호한다. 계정 초기화는 이 행을 지우지 않아 한도 우회를 막고, 탈퇴는 FK CASCADE로 삭제한다. 현재 계정의 소유권·상태 검증과 잠금은 호출 서비스 책임이다. 429에는 다음 시간창까지 남은 초를 Retry-After로 반환한다.

## 검증

`./gradlew test`는 Testcontainers PostgreSQL 16과 로컬 HTTP 응답 서버를 사용한다. `AfterAiFlowTest`는 실제 RestClient 어댑터를 거쳐 분석 → 초안 → 최종 저장 → 인사이트를 실행한다. 같은 키로 동시에 분석을 요청해 동일한 202를 받고, 중복 실행·최종 저장 재전송 뒤에도 작업 3개 종류에 대한 한도 차감이 총 3회인지 확인한다. 인사이트 3종은 한 작업에서 한 번 저장한다.

실제 OpenAI 검증은 Docker가 실행 중인 환경에서 서버 환경 변수 `OPENAI_API_KEY`, `LLM_MODEL`을 설정한 뒤 아래 명령으로 명시적으로 실행한다. 테스트 전용 가상 기록을 사용하며, 호출 비용이 발생한다. 테스트 내부의 한도 20은 운영 권장값이 아니다.

```bash
MINDLOG_LIVE_LLM_TEST=true ./gradlew test --tests '*AfterAiFlowTest' --rerun-tasks
```

### Gemini 실제 연결 1회 확인

`.env`에 키·모델을 입력한 뒤 저장소 루트에서 실행한다. **DB·Docker 없이**, 실제 어댑터를 통해 가상 입력 한 건의 JSON 응답과 검증을 확인한다. 운영 DB나 사용자 일기를 사용하지 않는다. API 한도를 사용하며 요금제에 따라 비용이 발생할 수 있다. 이 직접 연결 테스트는 DB 기반 사용자별 한도 차감과는 별개다.

```powershell
$env:MINDLOG_LIVE_GEMINI_TEST = 'true'
try {
    .\gradlew.bat test --tests '*GeminiLiveSmokeTest' --rerun-tasks
} finally {
    Remove-Item Env:MINDLOG_LIVE_GEMINI_TEST -ErrorAction SilentlyContinue
}
```

macOS/Linux에서는 `MINDLOG_LIVE_GEMINI_TEST=true ./gradlew test --tests '*GeminiLiveSmokeTest' --rerun-tasks`로 실행한다. 키와 모델은 동일한 `.env` 또는 OS 환경 변수에서 읽는다.

일반 `./gradlew test`는 기본 제공자를 `none`으로 고정하여 개발자 `.env` 때문에 실제 호출이 켜지지 않게 한다. 명시적으로 제공자를 선택한 HTTP 테스트는 로컬 응답 서버를 사용하고, 위 실호출 테스트는 플래그가 없으면 건너뛴다. Gemini 테스트는 키의 헤더 전달·모델 경로·JSON Schema·응답 차단·잘못된 JSON·중복 키·출력 잘림·헤더/본문 타임아웃·응답 크기 제한·리다이렉트 차단을 검증한다.

현재 실제 키를 넣은 Gemini/OpenAI 호출 결과는 미확인이다. 페이즈 1의 실제 LLM 연결 확인은 위 테스트 통과 후 완료 처리한다. 페이즈 3 집계 함수·DB 변경은 [인계 문서](phase3-handoff.md)를 참고한다.

구현 근거: [Gemini 3.5 Flash-Lite](https://ai.google.dev/gemini-api/docs/models/gemini-3.5-flash-lite), [Gemini generateContent](https://ai.google.dev/api/generate-content), [Gemini 구조화 출력](https://ai.google.dev/gemini-api/docs/structured-output), [Spring 외부 설정](https://docs.spring.io/spring-boot/reference/features/external-config.html), [OpenAI Responses API](https://developers.openai.com/api/reference/resources/responses/methods/create).
