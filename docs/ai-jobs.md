# AI 작업 연결·복구

요청·폴링·만료 응답은 [공통 규약 §0·§8](https://app.notion.com/p/2a167858ace183a480690145647a89e9)을 따른다.

## 작업을 추가할 때

- `ai_jobs`가 업무 상태의 원본이며 API 작업 ID와 JobRunr ID는 별개다. 요청 키를 작업 UUID로 변환하지 않는다.
- 계정 → 기록 → AI 작업 순서로 잠근다. `JobStore.submit`은 멱등 처리의 최초 실행 트랜잭션 안에서 호출하고, 사용자 요청의 한도 차감도 함께 커밋한다.
- 종류마다 `JobHandler`를 하나 등록한다. `compute`의 외부 호출은 DB 트랜잭션 밖에서, `apply`의 결과 저장은 COMPLETED 전환과 같은 트랜잭션에서 실행한다. 실행 준비와 결과 적용 직전의 `lockAndIsCurrent` 검사를 모두 유지한다.

## 작업이 멈췄을 때

`JobDispatcher`는 30초마다 준비된 종류별 최대 100건을 큐에 전달한다. 큐 등록 실패나 프로세스 종료에도 DB의 PENDING 행은 남는다. PROCESSING의 10분 임대가 만료되면 재전달하며 이전 실행의 결과는 시도 토큰으로 거른다. LLM 호출 제한을 이 임대보다 길게 설정하지 않는다.

FAILED는 임대 복구 대상이 아니다. `retryable=true`도 자동 재등록을 뜻하지 않으며 JobRunr 재시도는 0이다. 큐에서 강제로 재실행하기 전에 `ai_jobs.status`, `lease_until`, `failure_reason`과 해당 핸들러의 `ready()`를 확인한다. 테스트에서 쓰는 `mindlog.ai.dispatch-enabled=false`가 운영에 남아 있는지도 확인한다.

구현: [JobDispatcher](../src/main/java/com/apps/mindlog/ai/job/JobDispatcher.java), [JobStore](../src/main/java/com/apps/mindlog/ai/job/JobStore.java), [JobHandler](../src/main/java/com/apps/mindlog/ai/job/JobHandler.java). 호출 설정은 [LLM 연결](llm-client.md)을 참고한다.
