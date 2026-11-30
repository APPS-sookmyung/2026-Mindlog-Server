# LLM 실행 설정

현재 선택은 Google AI Studio API 키와 `gemini-3.5-flash-lite`다. 설정 기본값은 [application.yml](../src/main/resources/application.yml), 입력 양식은 [.env.example](../.env.example)에 있다.

## 로컬 키 입력

저장소 루트의 Git Bash에서 실행한다. 기존 `.env`는 덮어쓰지 않는다.

```bash
if [ ! -f .env ]; then cp .env.example .env; fi
notepad.exe .env
```

`GEMINI_API_KEY=` 뒤에 실제 키를 입력한다. 기존 `.env`를 사용하는 경우 예시의 네 설정 항목을 추가·수정한다. `.env.example`에는 제공자·모델과 로컬 확인용 `LLM_MAX_REQUESTS_PER_HOUR=10`이 설정돼 있다. 앱은 **실행 작업 디렉터리의 `.env`**를 Java properties로 읽으므로 따옴표나 `export`를 붙이지 않는다. IDE의 Working directory도 저장소 루트로 둔다.

실제 `.env`는 Git에서 제외된다. OS 환경 변수가 파일보다 우선하며 변경 후 앱을 재시작한다. 배포 서버에는 같은 이름의 Secret/환경 변수를 주입한다. GitHub Actions Secrets 등록만으로 실행 중인 서버에 전달되지는 않는다.

## Gemini 실제 연결 1회 확인

키 입력 후 저장소 루트에서 실행한다. DB·Docker 없이 가상 입력 한 건을 실제 모델로 보내 JSON 응답을 검증한다. API 한도를 사용하며 요금제에 따라 비용이 발생할 수 있다.

```bash
MINDLOG_LIVE_GEMINI_TEST=true ./gradlew test --tests '*GeminiLiveSmokeTest' --rerun-tasks
```

일반 `./gradlew test`는 제공자를 `none`으로 두며 위 실호출은 플래그가 없으면 생략한다. 직접 연결 테스트는 사용자별 DB 한도를 차감하지 않는다. 실제 연결 완료 여부와 테스트 결과는 [PR #94](https://github.com/APPS-sookmyung/2026-Mindlog-Server/pull/94)에서 관리한다.

## 한도와 제공자 변경

설정하지 않은 사용자별 시간당 한도는 0(차단)이다. 예시의 10은 개발 확인용이며 Google RPM·TPM·RPD나 운영 예산을 대신하지 않는다. 사용자 요청 작업은 등록할 때 차감하고 호출 실패 시 환급하지 않는다. 내부 RECORD_INSIGHT는 최종 저장을 되돌리지 않도록 실행 시작 때 차감하며, 임대 만료 후 다시 실행하면 추가 차감한다. 정상 중복 실행은 차감하지 않는다. 리포트 AI도 같은 사용자 한도를 사용한다.

Gemini 모델 변경은 `LLM_MODEL`로 설정한다. OpenAI로 변경할 때는 `LLM_PROVIDER=openai`, `OPENAI_API_KEY`, 호환 모델의 `LLM_MODEL`을 설정한다. 새 제공자는 `LlmTransport`와 조건부 설정 빈으로 연결하고 공통 JSON·도메인 검증을 유지한다. 해당 제공자의 구조화 출력 지원과 실제 응답을 확인한다.
