# 2026-Mindlog-Server
사회적 행동 도움 서비스 &lt;MindLog> Backend Repository

## 로컬 실행 (Windows PowerShell)

Java 21과 실행 중인 Docker Desktop이 필요합니다.

```powershell
docker compose up -d --wait
$env:SPRING_PROFILES_ACTIVE = 'local'
# 개발용으로 처음 한 번 생성. 운영 키는 비밀 설정에서 불러오고 인스턴스 간 동일하게 유지한다.
$keyBytes = New-Object byte[] 32
$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
$rng.GetBytes($keyBytes)
$rng.Dispose()
$env:MINDLOG_AUTH_MASTER_KEY = [Convert]::ToBase64String($keyBytes)
.\gradlew.bat bootRun
```

서버는 기본적으로 `http://localhost:8080`에서 실행됩니다. API 요청에는 `X-API-Version: 1`을 보내며,
인증이 필요한 경로는 로그인으로 받은 Bearer 토큰을 사용합니다. 키를 바꾸면 기존 토큰이 무효화됩니다.

개발용 PostgreSQL 16은 `localhost:15432`를 사용합니다. DB 이름과 사용자는
`mindlog`, 비밀번호는 `mindlog-local-only`입니다. 이 공개된 개발용 계정은
로컬 전용이며 DB 포트는 `127.0.0.1`에만 열립니다. 데이터는 전용 Docker 볼륨에 보관됩니다.
`DB_URL`, `DB_USERNAME`, `DB_PASSWORD` 환경변수가 있으면 로컬 기본값보다 우선합니다.
운영 환경에서는 `local` 프로필을 사용하지 않고 세 환경변수를 별도로 설정해야 합니다.

## 데이터베이스 마이그레이션
빈 DB에는 Flyway V1~V14가 순서대로 적용되고 Hibernate가 매핑을 검증합니다.
기존 테이블에 Flyway 이력이 없으면 자동 baseline 없이 시작을 중단합니다.
기존 DB를 삭제하지 말고 [초기 스키마와 적용 정책](docs/database.md)을 확인하세요.

## Gemini 연결

저장소 루트의 `.env.example`을 `.env`로 복사하고 Google AI Studio의 키를 `GEMINI_API_KEY`에 입력합니다.
예시에는 `LLM_PROVIDER=gemini`, `LLM_MODEL=gemini-3.5-flash-lite`가 설정되어 있습니다.
기존 `.env`가 있으면 덮어쓰지 말고 필요한 항목만 추가합니다. 실제 `.env`는 Git에서 제외되며 앱 실행 시 읽습니다.
배포 서버는 같은 이름의 환경 변수/Secret을 설정합니다. [설정과 실제 호출 1회 확인](docs/llm-client.md)을 참고하세요.

## 테스트

DB 연결이 필요한 애플리케이션 기동 테스트를 포함한 전체 테스트:

```powershell
.\gradlew.bat test
```

Docker Desktop을 실행한 상태에서 테스트합니다. 기동 및 스키마 테스트는 Testcontainers로
별도의 PostgreSQL 16을 사용하므로 개발용 DB와 볼륨을 변경하지 않습니다.

DB 없이 공통 예외 처리 테스트만 실행:

```powershell
.\gradlew.bat test --tests com.apps.mindlog.global.error.GlobalExceptionHandlerTest
```

DB 종료는 `docker compose stop`, 컨테이너 제거는 `docker compose down`입니다.
볼륨은 유지되므로 다시 실행하면 기존 데이터로 시작합니다.

## 비동기 작업과 매일 계산

JobRunr는 애플리케이션 PostgreSQL DataSource에 자체 실행 테이블을 생성합니다.
가상 스레드 워커는 기본 8개이며 `JOBRUNR_WORKER_COUNT`로 조정합니다.
대시보드는 기본 비활성화입니다. 내구성이 필요한 AI 작업은 `JobScheduler`로 등록하고,
`@Async`로 내구성·재시도를 대신하지 않습니다.

`PHASE4_JOBS_ENABLED=true`로 실행하면 서울 시간 매일 04:00 리포트 배치와 매분 After 알림 후보·푸시 작업을 등록합니다.
같은 ID로 재등록되며 리포트는 사용자·데이터 세대·종류·기준일별 한 번만 실행합니다. 자동 재시도는 하지 않습니다.
기본값은 false이며, 끄고 재시작하면 해당 반복 작업을 제거하고 기존 대기 작업도 실행을 건너뜁니다.
FCM 전송은 별도로 `FCM_ENABLED=true`와 프로젝트·ADC 인증 설정이 필요합니다.
[페이즈 4 인계](docs/phase4-handoff.md)에 API 예시, 설정, 검증 범위와 DB 통합 주의점을 모았습니다.

## 스프린트 7 구현과 연결 현황

리뷰 순서와 아직 필요한 실제 연결은 [구현·리뷰 안내](docs/sprint7-handoff.md)를 확인하세요.
