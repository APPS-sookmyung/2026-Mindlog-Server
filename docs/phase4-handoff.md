# 페이즈 4 · 리포트·After 알림·푸시

[이슈 #93](https://github.com/APPS-sookmyung/2026-Mindlog-Server/issues/93) · [개발계획](https://app.notion.com/p/e5367858ace1839b839101befb91d69e) · [API 명세](https://app.notion.com/p/dec67858ace182a3b3d301a6cda55f54)

## 통합 기준

- 예선 페이즈 3: `feat/78-ai` / `d7f0a48c2ec0a7eb9aa90e63221cf330903c9dde` (#79).
- 유안 최신 통합: `integration/yuan-backend-ai` / `13a4bd9c30020b56e61c7c9512108507bc8ddcd1` (#92와 동일).
- 두 브랜치를 `feat/93-phase4`에서 병합했다. main과 동료 브랜치, 기존 PR은 이 작업에서 변경하지 않는다.
- 실제 JWT·AccountAccess·Before 소유권 어댑터로 After를 연결했다. 제거된 `expected_score_comment` JPA 참조를 제거하고 기존 테스트의 성별·출생연도 fixture를 최종 스키마에 맞췄다.
- 홈 주간 요약은 `WeeklySummaryCalculator`, 최근 기록은 리포트 조회, 알림은 `NotificationService`를 공유한다. 한 영역의 오류는 해당 영역만 null과 failedSections로 반환한다. DRAFT와 IN_PROGRESS는 응답에서는 구분하고 화면에서는 모두 진행중이다.

## 확정한 기준과 이유

| 항목 | 적용 기준 | 이유 |
| --- | --- | --- |
| 상황별 분석 기간 | 서울 시간 전날까지의 **전체 FINALIZED 기록**. 시작일은 최초 완료일, 종료일은 어제 | 2026-11-30 예선 확정. 주간으로 제한하지 않음 |
| 왜곡 통계 | 전날까지 누적, 같은 기록·같은 유형은 한 번, 활성 카탈로그만 | 여러 인용 때문에 횟수가 부풀지 않도록 함 |
| 성장 | 지난달 전체와 이번 달 1일~어제의 실제 평균 비교 | 감소율 `(지난달-이번달)/지난달*100`; 음수는 증가, 0점과 기록 없음 구분 |
| 읽음 | 목록 응답에 실린 페이지의 알림만 읽음 | 21개 중 size=20이면 한 개는 미읽음으로 남음 |
| 카드 닫기 | 해당 카드 영구 종료, 전체 카드 600초 억제. 읽음은 변경하지 않음 | 명세의 “카드를 닫아도 hasUnread는 바뀌지 않음” 유지 |
| 미읽음 범위 | 예정 시각이 된 pending·shown·dismissed. cancelled 제외, After 리마인더 꺼짐 제외 | API 7-11의 기존 pending·shown 목록과 닫기 설명이 모순되어, 기능명세·홈 설명에 맞춰 dismissed를 포함하고 API 문서도 수정 |
| 푸시 중복 | 사용자·서울 날짜·FCM 토큰 SHA-256별 한 번의 발송 시도 예약 | 같은 토큰의 로그아웃·재등록에도 같은 날 재발송하지 않음. 물리 기기 ID가 없으므로 토큰 교체는 별도 대상으로 취급 |
| 실패 | 자동 재시도 없음. 성장 실패는 직전 산출본 유지, 상황별 AI 문구 실패는 숫자+insight:null | 기존 결과를 0이나 빈 기록으로 덮지 않음 |

## 조회와 호출 순서

모든 API는 `X-API-Version: 1`, `Authorization: Bearer <accessToken>`을 사용한다. 홈·리포트·알림 카드/이력은 온보딩 완료가 필요하다. 설정·토큰 등록은 인증된 계정이면 사용할 수 있다. 요청에 userId를 받지 않는다.

| Method / 경로 | 용도 |
| --- | --- |
| GET `/api/reports/calendar?month=2026-11` | Before 작성일·FINALIZED After 완료일의 점, 활동일 streak |
| GET `/api/reports/daily-records?date=2026-11-30` | 같은 날의 Before 작성·After 완료 이벤트. 같은 묶음의 두 이벤트도 각각 반환 |
| GET `/api/reports/logs?from=2026-11-01&to=2026-11-30&situationTypeId=1&page=0&size=20` | Before 묶음 기준 히스토리, 선택 필터·페이징 |
| GET `/api/reports/weekly-summary` | 홈과 동일한 주간 요약 |
| GET `/api/reports/distortion-stats` | 최신 완료 누적 왜곡 통계 |
| GET `/api/reports/situation-comparisons` | 최신 완료 상황별 평균·문구 |
| GET `/api/reports/growth` | 최신 완료 월간 비교 |
| GET `/api/notifications/active` | 현재 카드 조회. 생성·노출·읽음을 변경하지 않음 |
| POST `/api/notifications/{id}/exposures` | 실제로 카드가 화면에 표시됐을 때 호출 |
| POST `/api/notifications/{id}/dismissal` | X로 닫기. 재호출해도 최초 닫기 시각+600초 유지 |
| GET `/api/notifications?page=0&size=20` | 목록과 반환된 항목만 읽음 처리, Cache-Control: no-store |
| GET `/api/notifications/unread-status` | 주황 점 여부. 읽음을 변경하지 않음 |
| GET / PATCH `/api/notifications/settings` | HH:mm 기본 21:00, afterReminderEnabled 기본 true |
| PUT / DELETE `/api/notifications/device-tokens` | 현재 로그인 세션의 FCM 토큰 등록·본인 토큰 삭제 |

프론트는 히스토리 필터를 바꿀 때 `page=0`으로 요청한다. 서버는 페이지 상태를 저장하지 않는다. `totalRecordCount`는 필터 없는 Before 묶음 수, `page.totalElements`는 필터 적용 수다. size는 100으로 제한한다.

1. 로그인·온보딩 후 Before를 저장한다. 실제 AI와 Before→After 흐름은 [페이즈 3](phase3-handoff.md), [LLM 연결](llm-client.md)을 참고한다.
2. After 초안은 `POST /api/after-logs`로 저장하고 분석·초안 조회 후 최종 저장한다. DRAFT의 실제 점수는 null이다. 기존 [최종 저장 계약](final-diary.md)을 따른다.
3. 캘린더·날짜별 목록·히스토리·홈을 조회한다. After 최종 저장 전후로 actualScore:null→실제 수치, hasFinalDiary:false→true를 대조한다.
4. 알림 검증에서는 테스트 DB에 `scheduled_at <= 서울 오늘-3일`인 Before를 준비한다. 현재 Before API는 과거 예정일 생성을 받지 않으므로 운영 API 규칙을 바꾸지 말고 테스트 fixture를 쓴다. 매분 작업이 후보를 생성한 뒤 active→exposures→dismissal 순서로 호출한다.
5. 매월 1일에는 이번 달 1일~어제 구간이 비므로 currentMonthStart가 currentMonthEnd보다 뒤이고, 이번 달 평균·감소율·direction은 null이다. 화면에는 기록 부족으로 표시한다.

서울 04:00 배치 이후 computedAt·periodEnd를 확인한다. 미산출이면 필드가 모두 null이고, 완료했지만 기록이 없으면 content 안에 0/빈 배열·기록 부족 문구가 들어간다.

```json
{
  "content": [{
    "beforeLogId": 41, "afterLogId": 77, "recordStatus": "FINALIZED",
    "title": "발표", "description": "발표가 걱정돼요.", "date": "2026-11-29",
    "situationTypeId": 1, "situationTypeName": "발표", "expectedScore": 80,
    "actualScore": 0, "hasFinalDiary": true, "topDistortionTagName": null
  }],
  "totalRecordCount": 1,
  "page": {"size": 20, "number": 0, "totalElements": 1, "totalPages": 1}
}
```

```json
{
  "computedAt": "2026-11-30T04:00:00+09:00",
  "periodStart": "2026-10-01", "periodEnd": "2026-11-29",
  "content": [{"situationTypeId": 1, "situationTypeName": "발표",
    "averageExpectedScore": 70, "averageActualScore": 30, "recordCount": 2, "insight": null}]
}
```

```json
{"notification":{"id":15,"type":"after_induce","beforeLogId":41,"title":"저번 불안은 어땠나요?","subtitle":"After를 기록해 볼까요?","targetScreen":"4-3-1"},"suppressedUntil":null}
```

```json
{"id":15,"status":"dismissed","dismissedAt":"2026-11-30T09:00:00+09:00","suppressedUntil":"2026-11-30T09:10:00+09:00"}
```

설정 PATCH 예: `{"notificationTime":"21:00","afterReminderEnabled":true}`. 토큰 PUT 예: `{"deviceToken":"<FCM 토큰>","platform":"android"}`; DELETE는 `{"deviceToken":"<FCM 토큰>"}`. platform은 ios/android/web이며 등록에는 실제 로그인 세션의 JWT가 필요하다. 존재하지 않거나 다른 계정의 토큰을 DELETE해도 204이며 다른 계정 토큰은 삭제하지 않는다.

오류는 application/problem+json이다. 예를 들어 기간 역전·잘못된 날짜·size=0은 400 validation-error, 인증 누락은 401 invalid-token, 온보딩 미완료는 409 onboarding-required, 다른 사용자의 카드 ID는 404 resource-not-found, 종료·억제 상태에서 노출 요청은 409 notification-not-actionable이다. 모든 type은 `https://api.mindlog.com/problems/` 접두사다.

## 실행 설정과 외부 연결

| 설정 | 의미 / 기본값 |
| --- | --- |
| `MINDLOG_AUTH_MASTER_KEY` | Base64 32바이트 키, 필수. 환경별 비밀 설정에서 관리 |
| `PHASE4_JOBS_ENABLED` | 기본 false. true이면 매분 After 알림 작업, 서울 매일 04:00 리포트 등록. false로 재시작하면 반복 작업 제거, 이미 대기 중인 작업도 실행 생략 |
| `FCM_ENABLED` | 기본 false. true이면 Firebase Admin SDK 전송 어댑터 활성화 |
| `FCM_PROJECT_ID` | Firebase 프로젝트 ID |
| `GOOGLE_APPLICATION_CREDENTIALS` | 런타임에 주입한 서비스 계정 파일 경로 또는 환경의 Application Default Credentials 사용. 저장소에 키 파일을 넣지 않음 |
| `SENTRY_DSN` | 미설정이면 운영 실패 메타데이터만 서버 로그에 남음. 설정하면 Sentry에도 전송 |
| `LLM_PROVIDER`, `GEMINI_API_KEY`, `LLM_MODEL` | 현재 선택은 `gemini` + `gemini-3.5-flash-lite`. Google AI Studio 키를 `.env` 또는 서버 비밀 설정에 입력. 기존 OpenAI도 선택 가능. [LLM 설정·실제 1회 호출](llm-client.md) 참고 |
| `LLM_MAX_REQUESTS_PER_HOUR` | 기본 0(차단). 리포트 문구도 사용자별 한도를 예약하므로 실제 사용에 맞게 설정 |

리포트 AI에는 서버가 계산한 평균·건수·상황 이름만 보낸다. 원문·이메일·토큰은 보내지 않는다. 배치·푸시 오류는 userId·작업 종류·날짜·고정 사유 코드만 Sentry에 보내며 원본 예외, SQL 바인딩, 원문을 전송하지 않는다.

발송 직전에 토큰 소유자·버전, 유효 세션, 계정 데이터 세대, 알림 상태, 완료 여부, 설정 시각·날짜를 다시 확인한다. 등록·소유권 이동·로그아웃은 기기→세션 순서로 잠가 충돌 시 교착을 피한다. 다른 계정이 같은 토큰을 등록하면 이전 계정 세션의 기기 참조와 대기 발송을 해제한다. 이미 Firebase가 수락한 메시지를 취소하는 기능은 없으며, 응답 불명확·중간 종료인 발송은 재전송하지 않아 중복보다 누락을 택한다.

FCM 실제 확인: 별도 테스트 계정으로 로그인→실제 FCM 토큰 PUT→기한이 지난 미완료 Before 준비→알림 시각 설정→기기 수신 확인→토큰 DELETE 또는 로그아웃→다음 대상 예약에서 제외되는지 확인한다. `notification_deliveries.status='sent'`만으로 실제 화면 수신까지 확인됐다고 기록하지 않는다.

## DB 통합과 추가 구조

기존 main/페이즈 3의 V1~V10 파일은 바꾸지 않았다. 유안 브랜치의 **미병합 파일** V6(request_rate_limits)·V7(signup_idempotency_records)·V8(email_login_failures)는 번호 충돌 때문에 V11·V12·V13으로 이동했고 SQL 본문은 유지했다. V14는 다음을 추가한다.

- `notification_deliveries`: delivery_date, recipient_user_id, data_generation, device_version, device_fingerprint. 사용자·날짜·토큰 해시 unique로 하루 중복을 막고 토큰 삭제 후에도 예약 이력을 유지한다.
- `report_batch_runs`: 사용자·데이터 세대·종류·기준일 PK, processing/completed/failed, 산출 기간·JSON snapshot·시각. 빈 상황 목록도 완료 상태로 표현하고 GET은 현재 세대의 최신 completed만 읽는다. 사용자 삭제에 CASCADE한다.
- 기존 user_insights의 종류별 결과 저장도 유지한다. 초기화 구현 시 해당 행과 report_batch_runs를 함께 정리한다. data_generation 검사로 초기화 전 늦은 결과는 저장하지 않는다.
- `report_narrative` AI 작업 종류를 허용한다. 일일 배치의 중복 예약은 report_batch_runs에서 처리하며 ai_jobs에 재시도용 사용자 작업을 만들지 않는다.

**유안 배포 DB에 옛 V6~V8이 이미 적용됐다면 이 브랜치를 그대로 배포하지 않는다.** `flyway_schema_history`의 version/script/checksum을 확인하고, 백업 복제 DB에서 번호 대응·프로필 사전 점검·적용 순서를 검토해야 한다. 자동 repair·기존 이력 덮어쓰기·DB 삭제는 하지 않았다. 빈 DB와 main V10 DB 업그레이드만 이 변경의 자동 적용 경로다. V5 프로필 사전 점검은 [DB 문서](database.md)를 따른다.

## 검증 결과 · 2026-11-30

Java 21 / Gradle 9.7.1. Docker가 없는 실행 환경이므로 테스트 소스의 컨테이너 생성 부분만 임시 복사본에서 로컬 PostgreSQL 16.2에 연결했다. 테스트 단언과 운영 코드는 유지했고, Mockito javaagent만 실행 설정에 추가했다. 저장소에는 원래 PostgreSQL Testcontainers 테스트를 그대로 유지한다.

- 전체 **423개 통과, 실패·생략 0개**. 새 검증 42개 포함(기존 381개).
- 서울 자정·주·연말·윤년 경계, FINALIZED/DRAFT/다른 소유자, 실제 0과 null, 홈과 리포트 주간 응답 일치.
- 예정일+3일, 599초/600초, 반복 노출·닫기, 21건/20건 페이지 읽음, 홈 GET의 무변경.
- 동시 워커의 한 번 발송, 토큰 삭제·소유권 이전·로그아웃·재등록·교체, 완료·설정·데이터 세대 재확인, 실패 발송 무재시도.
- 같은 날 동시 배치의 한 번 예약·한도 차감, 누적 집계·태그 중복 제거, 성장 부호·0/기록 없음·월초, AI 실패 시 직전 성장 보존·상황 숫자 유지, 초기화 중 늦은 결과 차단.
- 실제 JWT와 Before 어댑터로 After 생성→리포트/홈 표시를 검증. 실제 계정·기기 세션으로 로그아웃/전송 제외를 검증.
- Sentry는 로컬 HTTP 수신 서버에서 envelope와 개인정보 제외를 검증했다. 운영 Sentry 수신 확인은 별도다.
- V1~V14 빈 DB, main V10→V14, 기존 V5→최신 경로 및 기존 마이그레이션 checksum 보존 검증.
- 원본 저장소의 `compileTestJava bootJar` 통과. 이후 최근 기록의 DRAFT 상태를 최종 API와 맞춘 변경은 `ReportReadModelsTest` 전체 재실행으로 확인했다.

남은 실연동: Docker에서 저장소 그대로 `./gradlew test`, 실제 Gemini 키·모델 호출, 실제 Firebase 프로젝트·기기 수신, 운영 Sentry 확인. 이 환경에는 해당 비밀 설정과 기기 토큰이 없어 실행하지 않았다. PR은 실연동 확인 전 draft로 둔다.
