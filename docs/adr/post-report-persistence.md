# 게시글 신고의 저장과 내역 조회

이슈 #7의 초기 구현은 JDBC로 신고·사유·멱등 키를 저장하고 목록과 건수를 각각 조회했다. PR #8에서 팀 백엔드 컨벤션에 맞춰 MySQL 어댑터를 Spring Data JPA와 Querydsl로 전환한다. [기능 PR #8](https://github.com/louie-kury/KJM-moderation-service/pull/8) · [백엔드 컨벤션](https://github.com/louie-kury/louie-kury-document/blob/592a2422/docs/convension/BACKEND_CODE_CONVENTIONS.md)

- 엔티티는 팀 SQL이 만든 키에 맞춰 매핑한다. 신고의 내부 PK는 숫자 `report.id`이고 API의 `reportId`는 `report.uuid`다. 선택 사유는 실제 FK로 연결하며 멱등 키는 신고자 UUID와 키 해시의 복합 PK를 쓴다. 앱은 `ddl-auto: none`으로 준비된 스키마를 사용하고, 매핑과 제약은 MySQL 통합 테스트에서 확인한다. [스키마 관리](https://github.com/louie-kury/docker-compose)
- 단순 저장과 활성 사유 조회는 Spring Data 리포지토리가 담당한다. 본인 내역은 Querydsl로 신고·선택 사유·사유를 조인하고, 같은 신고자·POST·상태 조건을 목록과 건수에 적용한다. 조건을 한 곳에서 관리하므로 필터가 달라져 일부 페이지에서 총계가 어긋나는 문제를 줄인다.
- 최초 제출과 동시 재전송이 같은 키 행을 잠가야 하므로 멱등 키 예약에 MySQL의 `INSERT … ON DUPLICATE KEY UPDATE`를 사용한다. 접수 시각은 MySQL의 UTC 시계로 기록하고, `expires_at > UTC_TIMESTAMP(6)`일 때만 접수증을 재전송한다. 이 두 동작은 MySQL에 의존하므로 전용 MySQL로 검증한다.
- 외부 검증은 HTTP 응답과 독립 SQL로 수행한다. 서비스의 Querydsl 조건을 테스트에 복사하지 않고, 전용 MySQL에서 소유권·정렬·총계·쓰기 트랜잭션의 결과를 대조한다.
