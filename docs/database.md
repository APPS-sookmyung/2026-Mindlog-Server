# DB 적용 전 점검

테이블·컬럼·삭제 규칙, V10 활동일 이관 한계와 페이즈 4 번호 대응은 [최종 ERD](https://app.notion.com/p/63667858ace18267ab3e015c8614b4b5)에서 확인한다. 실제 적용 파일은 [Flyway 마이그레이션](../src/main/resources/db/migration)에 있다.

## 실행 전

앱 시작 시 Flyway 적용 후 Hibernate가 매핑을 검증한다. JobRunr 내부 테이블도 Flyway 이후 초기화한다. 적용된 SQL은 수정하지 않고 새 버전으로 변경한다. `baseline-on-migrate=false`, `clean-disabled=true`를 유지한다.

기존 DB는 먼저 백업 복제본에서 이력을 확인하고 현재 파일과 version·script·checksum을 대조한다.

```sql
SELECT version, script, checksum, success
FROM flyway_schema_history
ORDER BY installed_rank;
```

이력 테이블이 없거나 파일과 맞지 않으면 자동 baseline·repair·이력 덮어쓰기를 하지 않는다. 기존 볼륨을 지우지 말고 별도의 빈 PostgreSQL 16 DB로 검증한다. 특히 유안 브랜치에서 먼저 배포한 DB는 ERD의 **페이즈 4 구현 추가 구조**에 적힌 버전 대응을 확인한 뒤 적용 경로를 검토한다.

## V5 프로필 사전 점검

V6는 다음 대상이 있으면 중단한다. V6 오류 메시지도 이 절차를 안내한다.

```sql
SELECT id FROM users
WHERE gender IS NULL OR birth_year IS NULL
   OR birth_year NOT BETWEEN 1900 AND EXTRACT(YEAR FROM created_at AT TIME ZONE 'Asia/Seoul')::int - 14;
```

조회된 계정은 실제 가입 정보로 정정한 뒤 다시 적용한다. 성별·출생연도에 임의 기본값을 채우지 않는다. 실패한 V6는 PostgreSQL 트랜잭션으로 롤백된다.
