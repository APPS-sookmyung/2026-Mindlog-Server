# 배치·푸시 실행과 확인

## 실행 설정과 외부 연결

| 설정 | 적용 |
| --- | --- |
| `PHASE4_JOBS_ENABLED` | 기본 false. true로 켜면 After 알림 작업과 리포트 배치를 등록한다. false로 재시작하면 반복 작업을 제거하고 대기 중인 작업도 실행을 건너뛴다. |
| `FCM_ENABLED` | 기본 false. true이면 Firebase 전송 어댑터 활성화 |
| `FCM_PROJECT_ID` | Firebase 프로젝트 ID |
| `GOOGLE_APPLICATION_CREDENTIALS` | 서비스 계정 파일 경로를 서버 프로세스 환경 변수로 주입하거나 실행 환경의 ADC 사용. 키 파일은 저장소 밖에서 관리 |
| `SENTRY_DSN` | 설정 시 실패 메타데이터를 Sentry로 전송. 미설정 시 서버 로그에만 기록 |

등록과 중단 처리는 [PhaseFourJobs](../src/main/java/com/apps/mindlog/report/PhaseFourJobs.java), 발송 인증은 [FirebasePushConfiguration](../src/main/java/com/apps/mindlog/notification/push/FirebasePushConfiguration.java)에서 확인한다. 리포트의 LLM 키와 한도는 [LLM 설정](llm-client.md)을 따른다.

현재 배치·푸시는 자동 재시도하지 않는다. [스캐폴딩](https://app.notion.com/p/26267858ace183ce846681e296f1ff4b)에 남은 10분/30분 재시도 계획은 구현된 기능이 아니다. 특히 Firebase 수락 여부가 불명확하거나 발송 중 프로세스가 종료된 예약은 중복보다 누락을 택해 재전송하지 않는다. 이미 Firebase가 수락한 메시지는 취소할 수 없다.

## FCM 기기 확인

별도 테스트 계정과 실제 기기에서 확인한다. 호출 경로·입력 형식은 [API 명세 §7](https://app.notion.com/p/dec67858ace182a3b3d301a6cda55f54)을 따른다.

1. 실제 세션으로 로그인하고 기기의 FCM 토큰을 등록한다.
2. 테스트 DB에 기한이 지난 미완료 Before를 준비하고 알림 시각을 맞춘다. Before API는 과거 예정일 생성을 받지 않으므로 테스트 fixture를 사용한다.
3. 정기 작업의 예약·전송 후 **기기 화면 수신**을 확인한다. DB의 `notification_deliveries.status='sent'`만으로 수신 확인을 대신하지 않는다.
4. 토큰 삭제 또는 로그아웃 후 다음 대상 예약에서 제외되는지 확인한다.

## DB 통합과 추가 구조

배포 전 [DB 적용 점검](database.md)을 실행한다. 번호 충돌 대응과 V14 테이블 정의는 [최종 ERD의 페이즈 4 구현 추가 구조](https://app.notion.com/p/63667858ace18267ab3e015c8614b4b5)에서 확인한다.

검증 결과와 남은 실연동은 [PR #94](https://github.com/APPS-sookmyung/2026-Mindlog-Server/pull/94), 담당 일정은 [개발계획](https://app.notion.com/p/e5367858ace1839b839101befb91d69e)에서 관리한다.
