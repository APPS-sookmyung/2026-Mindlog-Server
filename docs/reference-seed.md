# 마스터 시드 출처

콘텐츠 변경 시 적용할 SQL과 검수 원문을 연결한다. 항목 목록·문구·표시 순서는 링크의 원문을 기준으로 확인한다.

| 적용 파일 | 대조할 원문 |
| --- | --- |
| [V3](../src/main/resources/db/migration/V3__confirmed_reference_seed.sql) 감정·상황·증상 | [기능명세서 §2·§4](https://app.notion.com/p/f3067858ace1826ea48781fb048bf958) |
| [V7](../src/main/resources/db/migration/V7__reviewed_reference_catalogs.sql) 왜곡 가이드·공통 카드 | [기능명세서 §6.3](https://app.notion.com/p/f3067858ace1826ea48781fb048bf958), [API §8](https://app.notion.com/p/dec67858ace182a3b3d301a6cda55f54), [가이드 디자인](https://www.figma.com/design/J81yFs4b2ExRxqVAU588IY?node-id=23-14171), [대처 카드 디자인](https://www.figma.com/design/J81yFs4b2ExRxqVAU588IY?node-id=23-10973) |
| [V8](../src/main/resources/db/migration/V8__complete_catastrophizing_guide.sql) 파국화 상세 보정 | [기능명세서 §6.3의 2026-11-16 확정 문구](https://app.notion.com/p/f3067858ace1826ea48781fb048bf958) |

[V9](../src/main/resources/db/migration/V9__align_reviewed_catalog_visibility.sql)는 기존 참조 ID를 삭제하지 않고 표시 상태만 보정한다. 공통 카드 중복은 기존 활성 행, 같은 상태면 작은 ID를 우선한다. 신규 DB와 업그레이드 DB의 ID가 같다고 가정하지 않는다. 적용 절차는 [DB 점검](database.md)을 따른다.
