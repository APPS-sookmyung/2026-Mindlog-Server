# 멱등 처리 연결 시 주의점

클라이언트의 키 재사용·입력 버전 규칙은 [공통 규약 §8](https://app.notion.com/p/2a167858ace183a480690145647a89e9)에서 관리한다.

## 새 엔드포인트를 연결할 때

- `Scope`는 인증 사용자·현재 데이터 세대·대상 ID를 포함한 서버 작업명으로 만든다. 예: `after:77:finalize`.
- `accessCheck`는 응답 재생 전에도 실행된다. 여기서 현재 소유권·계정 상태·세대를 확인하고 계정/기록 잠금을 획득한다. DRAFT 여부나 현재 입력 버전처럼 **최초 실행에만 필요한 조건은 `action` 안에서** 확인해야 이미 성공한 재전송을 막지 않는다.
- `action`의 도메인 변경과 성공 응답 저장은 같은 DataSource·트랜잭션을 사용한다. 외부 HTTP 호출이나 별도 `REQUIRES_NEW` 커밋을 넣지 않는다. 동시 요청은 UNIQUE 예약에서 대기하고 실패한 예약은 도메인 변경과 함께 롤백된다.

## 입력과 보관

키는 공백 없는 ASCII 1~255자다. JSON 객체 키 순서와 서식 공백만 정규화하며 배열 순서·문자열 공백은 보존한다. 숫자는 BigInteger/BigDecimal로 읽고 중복 JSON 속성·후속 JSON은 거부한다. 요청 원문은 SHA-256으로 요약한다.

성공 응답 본문은 사용자 기록을 포함할 수 있다. 재생 헤더는 Content-Type·Location·Retry-After만 허용한다. 자동 만료로 같은 요청이 다시 실행되지 않도록 현재 보관 TTL은 두지 않는다. 초기화는 계정 잠금 아래 세대 증가와 `deleteForUser`를 함께 처리하고, 탈퇴는 FK CASCADE로 정리한다.

구현·호출 계약: [IdempotencyService](../src/main/java/com/apps/mindlog/global/idempotency/IdempotencyService.java), [IdempotencyRecord](../src/main/java/com/apps/mindlog/global/idempotency/IdempotencyRecord.java). 회귀 확인: [IdempotencyTest](../src/test/java/com/apps/mindlog/global/idempotency/IdempotencyTest.java).
