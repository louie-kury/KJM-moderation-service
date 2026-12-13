# 개발 순서와 검증

## PR별 사용자 결과

2026-12-05에 문서 PR #6이 머지되어 3단계 게시글 신고와 4단계 댓글·대댓글·게시글 작성자 신고의 범위가 `dev@ecbae445`에 반영됐다. 같은 날 사용자가 3단계 실행 계획을 승인했다. 2026-12-06 사용자가 기능 이슈 #7을 승인해 `dev@ecbae445`에서 로컬 `feat/7-post-report` 브랜치를 만들었다. 이 브랜치에서 3단계의 세 API를 로컬로 구현했다. 기능 PR #8을 게시했으며 실제 배포·화면 검증은 남아 있다. [문서 PR #6](https://github.com/louie-kury/KJM-moderation-service/pull/6) · [기능 PR #8](https://github.com/louie-kury/KJM-moderation-service/pull/8) · [기능 이슈 #7](https://github.com/louie-kury/KJM-moderation-service/issues/7)

| 순서 | 범위와 완료 기준 |
| --- | --- |
| 1. 문서 정리 | README에서 작업 규칙·개발 순서·신고 정책으로 이동한다. 고정 커밋의 공통 기준, API 초안, 원본 DB 제약, 미정 사항을 대조한다. 네 문서의 링크와 Git 변경 범위·공백을 검사한다. |
| 2. 로컬 기동과 개발 서버 연동 | 새 클론에서 Gradle Wrapper로 빌드하고, 팀 SQL로 준비한 격리 MySQL에 앱을 연결해 health와 개발용 Swagger를 확인한다. JDK·Wrapper 버전과 실제 명령은 README에 기록한다. 같은 PR에서 Eureka 등록과 문서 제공 설정을 구현하고, 배포 후 아래 세 항목을 확인한다. |
| 3. 게시글 신고 접수와 본인 내역 | 활성 사유 조회 → 게시글 신고 → 본인 내역의 접수 상태를 확인한다. 단위 테스트로 사유·본문 경계와 자기 신고 거부를 검증한다. 저장·조회 구현 단계부터 로컬 Docker의 테스트 전용 MySQL에 fixture를 넣어 동시 중복·재시도·롤백과 두 사용자의 목록·전체 건수 격리를 확인한다. 실제 Auth·Gateway 신원 전달과 Board 접근·작성자 확인은 별도 연동 검증으로 기록한다. |
| 4. 사용자 신고와 후속 대상 확장 | 첫 PR은 보호자 사용자 신고와 기존 게시글 신고 회귀 검증이다. [#38](https://github.com/louie-kury/KJM-moderation-service/issues/38)은 댓글·대댓글 접수와 전체·유형별 본인 내역을 다룬다. 삭제 표시와 게시글 신고의 `contextPostId` 전환은 별도 작업이다. 수의사 신고와 회원 유형 검증은 V2에서 다룬다. |
| 5. 운영 검토·조치와 완료 알림 | 운영자가 검토와 조치 결과를 기록하면 신고자가 완료 사실을 확인한다. Board·Media의 숨김 접근 차단, 완료 이벤트 재처리와 수신자별 중복 방지, 운영 정보 비노출을 검증한다. |

알림 서비스와 같이 첫 PR은 문서, 두 번째 PR은 기동에 집중한다. 이후 각 사용자 흐름의 의존성과 수용 기준을 구체화한 뒤 계획 승인을 받는다. [알림 문서 PR](https://github.com/louie-kury/KJM-notification-service/pull/2) · [알림 기동 PR](https://github.com/louie-kury/KJM-notification-service/pull/4)

## 4단계 게시글 작성자 신고

[사용자 신고 #31](https://github.com/louie-kury/KJM-moderation-service/issues/31)은 근거 글이 없는 신고도 지원한다. 2026-12-11 결정에 따라 Moderation에서 직접 접수하고 [Member 상태 API](https://github.com/louie-kury/KJH-member-service/pull/39)를 호출한다. [공개 API와 오류 계약](moderation.md#게시글-및-사용자-신고-api)

- `POST /api/reports`에서 검증된 신고자와 `MEMBER` 대상 계정 UUID를 사용한다. 자기 신고를 거부하고 사유 목록과 접수에 같은 활성 사유를 적용한다. 활성 회원이며 `postUuid`가 있을 때만 Board에서 미삭제 게시글과 작성자 일치를 확인한다.
- 완료된 동일 요청은 멱등 기간 안에 외부 조회 없이 최초 접수증을 반환한다. 미저장 요청을 재시도하면 회원 상태를 다시 확인한다. 탈퇴·부재·정지와 조회 장애 시 저장하지 않는다. 정지와 부재는 모두 404 `MEMBER_NOT_FOUND`로 응답한다.
- 같은 신고자·대상 회원에 대해 근거 글 없는 한 건과 글별 한 건을 허용한다. 격리 MySQL에서 동시 중복·전체 롤백·기존 이력 보존을 확인한다. 접수와 재전송에서 outbox 적재·Kafka 발행은 없다.
- 대상 검증은 동기 HTTP로 처리한다. Member·Board와 후속 Comment는 조회만 제공한다. Member JWT는 기존 `MODERATION_INTERNAL_TOKEN_SECRET`으로 서명한다. 개발 배포 설정의 매핑을 확인했으며 실제 주입과 인증은 미검증이다.
- 후속 운영자 검토 완료 시에만 상태 변경과 Outbox 저장을 같은 트랜잭션에서 처리하고 Kafka로 알림 서비스에 전달한다.
- 개발 DB의 신규 컬럼·유일 키·공통 사유 시드와 기존 데이터 보존을 머지 전에 읽기 전용으로 확인한다. 격리 검증과 실제 Gateway·Moderation·Member·Board 검증을 구분한다. [개발 검증 절차](../README.md#mysql-준비와-검증)

## 두 번째 PR의 Eureka·Swagger 연동

1. 팀 `deploy-service/docker-compose.yml`의 `moderation-service` 블록에서 이미지 `benefried/moderation:latest`, 네트워크 `louiekury-network`, `MYSQL_*`, `REDIS_*`, `KAFKA_BOOTSTRAP_SERVERS`와 Eureka 변수를 확인한다. Compose는 읽기 전용이다. 이 블록에는 별도의 프로필·호스트 포트 게시가 없으므로 서비스 설정을 기존 실행 환경에 맞춘다.
2. 신고 앱에 Eureka 클라이언트와 OpenAPI 문서 제공 설정을 구현한다. `spring.application.name=moderation-service`를 사용하고 기존 `EUREKA_SERVER_URL`을 Eureka 서버 주소에, `EUREKA_INSTANCE_HOSTNAME`을 인스턴스 호스트명에 연결한다. 팀 Compose의 기본 환경에서 서비스 내부 `GET /api/docs`가 OpenAPI 문서를 반환하게 한다.
3. 로컬에서는 팀 SQL로 준비한 격리 DB에서 앱 기동, 등록 설정, 내부 HTTP 문서를 확인한다. 개발 서버에서는 DB 담당자의 스키마·시드 적용을 확인한 뒤 `dev`에 머지해 자동 배포를 시작한다. 배포 후 아래 세 결과를 기록한다. [MySQL 준비 절차](../README.md#mysql-준비와-검증)

| 배포 후 확인할 곳 | 완료 기준 |
| --- | --- |
| 개발 서버 Eureka | `MODERATION-SERVICE` 인스턴스 상태가 `UP`이고 등록 호스트가 `moderation-service`다. |
| 개발 서버 Gateway | `GET /moderation-service/api/docs`가 HTTP 200이며 응답 본문이 신고 서비스 OpenAPI 문서다. |
| 팀 공용 Swagger UI | 서비스 목록에서 `moderation-service`를 선택하면 해당 문서가 열린다. |

배포 버전·확인 시각·Eureka 상태와 호스트·HTTP 상태·UI 결과를 함께 기록한다. 배포 대기, 서비스 미등록, 문서 조회 실패 등은 해당 항목에 차단 이유와 함께 남긴다. Gateway의 ServiceApiDocsCatalog는 Eureka에서 조회한 서비스 이름을 소문자로 정규화해 접미사가 `-service`인 항목을 Swagger 목록에 싣는다. 문서 프록시는 해당 서비스의 내부 `/api/docs`를 조회한다. 조사한 Gateway 커밋에서 신고 **업무 API** 라우트는 주석 상태이므로, 실제 신고 호출은 첫 기능 PR에서 담당자와 경로·인증을 확인하고 검증한다. [서비스 문서 목록](https://github.com/louie-kury/gateway/blob/514f1a497011bef926cc7a9d1ade9c3ed96dda12/src/main/java/com/example/gateway/config/ServiceApiDocsCatalog.java) · [Gateway 문서 프록시](https://github.com/louie-kury/gateway/blob/514f1a497011bef926cc7a9d1ade9c3ed96dda12/src/main/java/com/example/gateway/config/ServiceApiDocsProxyController.java) · [업무 라우트 설정](https://github.com/louie-kury/gateway/blob/514f1a497011bef926cc7a9d1ade9c3ed96dda12/src/main/resources/application.yaml#L48)

## 첫 기능의 프론트엔드·백엔드 분담

3단계 백엔드는 신원·대상 검증, 저장과 응답을 담당한다. 아래 메뉴·입력·전송·화면 갱신은 프론트에서 연결하고 실제 화면에서 확인할 항목이다.

| 화면 행동 | 호출 API | 화면 갱신 | 검증 기준 |
| --- | --- | --- | --- |
| 로그인 후 글 메뉴에서 신고 열기 | `GET /moderation-service/api/report-reasons?targetType=POST` | 활성 사유와 상세 내용 입력 표시 | 비로그인 안내, 사유 로딩·실패·재조회 |
| 사유 하나와 상세 내용 제출 | `POST /moderation-service/api/reports` | 201이면 접수 완료, 사유 변경이면 최신 사유 재선택, 응답 유실이면 같은 키로 재시도 | 자기 신고·중복·입력 오류 표시, 응답 유실 후 같은 receipt와 DB 한 건 |
| 본인 신고 내역 열기 | `GET /moderation-service/api/reports/me` | 새 신고 상태·필터·빈 목록·실패 표시 | 두 계정이 각자의 내역만 조회, 전체·유형별 필터, 운영 필드 제외 및 페이지 순서 |

## 코드 변경과 검증 보고

1. 수정 전에 로드맵 위치, 이번 PR에서 바꿀 파일과 공통 컨벤션 절, 기대 사용자 결과, 대표 요청이 거치는 계층과 완료 테스트를 제시한다. 대표 접수는 인증·웹 VO → 입력 포트·유스케이스 → 대상 확인 포트·도메인 규칙 → MySQL 저장 → 접수 응답 VO로 이어진다.
2. 이슈 승인 뒤 tester가 정상·경계·실패 테스트에 입력, 기대 결과, 확인할 업무 규칙을 적고 구현 전에 실행한다. 테스트 환경·준비 오류를 해결한 뒤 미구현 또는 기존 결함이 의도한 이유로 실패하는지 본다. 처음부터 통과한 테스트는 실제 기존 동작과 단언을 확인한다.
3. 구현 뒤 같은 테스트와 영향받는 회귀 검사를 실행한다. 단위 테스트는 도메인·유스케이스·웹 계약을 확인한다. 실제 MySQL에서는 스키마·유일성·동시성·롤백을, 직접 HTTP에서는 상태·필드·권한을 확인한다. 실제 Auth·Gateway·Board·Notification·화면 연동은 상대 서비스 버전과 관측 결과를 기록한다.
4. 코드·권한·계약 변경은 독립 리뷰, 사용자 흐름은 별도 QA로 확인한다. 발견한 문제를 수정하고 해당 실패 조건을 다시 확인한다. 범위별로 실행 환경·명령·결과·미검증 항목을 남긴다.
5. 핵심 파일·클래스·메서드 2~4개를 골라 대표 요청에서 맡은 책임, 해당 계층을 선택한 이유, 실패 조건과 확인한 테스트를 연결한다. 게시 승인 후 이슈에 연결한 PR을 올린다.
