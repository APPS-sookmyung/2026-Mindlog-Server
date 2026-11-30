# 2026-Mindlog-Server
사회적 행동 도움 서비스 &lt;MindLog> Backend Repository

## 로컬 실행 (Git Bash)

Java 21과 실행 중인 Docker Desktop이 필요합니다.

```bash
docker compose up -d --wait
export SPRING_PROFILES_ACTIVE=local
# 개발용으로 처음 한 번 생성. 운영 키는 비밀 설정에서 불러오고 인스턴스 간 동일하게 유지한다.
export MINDLOG_AUTH_MASTER_KEY="$(openssl rand -base64 32)"
./gradlew bootRun
```

서버는 기본적으로 `http://localhost:8080`에서 실행됩니다. API 요청에는 `X-API-Version: 1`을 보내며,
인증이 필요한 경로는 로그인으로 받은 Bearer 토큰을 사용합니다. 키를 바꾸면 기존 토큰이 무효화됩니다.

개발용 PostgreSQL 16은 `localhost:15432`를 사용합니다. DB 이름과 사용자는
`mindlog`, 비밀번호는 `mindlog-local-only`입니다. 이 공개된 개발용 계정은
로컬 전용이며 DB 포트는 `127.0.0.1`에만 열립니다. 데이터는 전용 Docker 볼륨에 보관됩니다.
`DB_URL`, `DB_USERNAME`, `DB_PASSWORD` 환경변수가 있으면 로컬 기본값보다 우선합니다.
운영 환경에서는 `local` 프로필을 사용하지 않고 세 환경변수를 별도로 설정해야 합니다.

기존 DB를 연결하기 전에는 [DB 적용 점검](docs/database.md)을 진행합니다.
Gemini 키 입력과 실제 호출 확인은 [LLM 실행 설정](docs/llm-client.md)을 따릅니다.

## 테스트

```bash
./gradlew test
```

Docker Desktop을 실행한 상태에서 테스트합니다. 기동 및 스키마 테스트는 Testcontainers로
별도의 PostgreSQL 16을 사용하므로 개발용 DB와 볼륨을 변경하지 않습니다.

DB 종료는 `docker compose stop`, 컨테이너 제거는 `docker compose down`입니다.
볼륨은 유지되므로 다시 실행하면 기존 데이터로 시작합니다.

## 문서

기능·화면은 [최종 기능명세서](https://app.notion.com/p/f3067858ace1826ea48781fb048bf958),
요청·응답은 [API 명세](https://app.notion.com/p/dec67858ace182a3b3d301a6cda55f54)와 [공통 규약](https://app.notion.com/p/2a167858ace183a480690145647a89e9),
데이터 구조는 [최종 ERD](https://app.notion.com/p/63667858ace18267ab3e015c8614b4b5)를 참고합니다.
일정·진행 상태는 [개발계획](https://app.notion.com/p/e5367858ace1839b839101befb91d69e)과 해당 PR에서 관리합니다.

| 필요한 작업 | 저장소 안내 |
| --- | --- |
| DB 적용·기존 데이터 점검 | [database.md](docs/database.md) |
| Gemini 키·모델 설정·실제 호출 | [llm-client.md](docs/llm-client.md) |
| 배치·FCM·Sentry 실행 | [phase4-handoff.md](docs/phase4-handoff.md) |
| AI 작업 연결·중단 복구 | [ai-jobs.md](docs/ai-jobs.md) |
| 멱등 처리 연결 | [idempotency.md](docs/idempotency.md) |
| 시드 변경 시 원문 확인 | [reference-seed.md](docs/reference-seed.md) |
