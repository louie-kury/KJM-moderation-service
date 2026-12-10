# 3단계 실행 계획서 — 게시글 신고 접수와 본인 내역

**[이슈 #7](https://github.com/louie-kury/KJM-moderation-service/issues/7) · [기능 PR #8](https://github.com/louie-kury/KJM-moderation-service/pull/8) 게시 · JPA·Querydsl 전환 후 로컬 검증**

로그인한 사용자가 타인의 게시글에서 활성 사유 하나를 선택해 신고하고, 응답을 잃어도 한 번만 접수되며, 본인 내역에서 같은 접수 번호와 `RECEIVED` 상태를 확인한다. 아래 세 API와 검증을 신고 서비스의 기능 PR 하나로 묶는다. 프론트 화면과 다른 팀 서비스의 변경은 담당 저장소에서 합의한다. 댓글·대댓글·게시글 작성자 신고는 4단계, 운영 검토·조치·완료 알림은 5단계다. [로드맵과 프론트 분담](../WORKFLOW.md) · [COM-02 정책](../moderation.md)

## 시작 기준

- 신고 저장소는 `C:/workspace/louie-kury/KJM-moderation-service`다. 조사 시작 시 원격 `dev`는 `6f11417`, 로컬은 `docs/5-post-author-report-roadmap@3a958cc`였다. 미추적 `docs/plans/2026-12-05-com-02.md`와 `docs/plans/2026-12-05-moderation-startup.md`는 기존 작업이다. 로드맵 PR #6이 머지되고 문서 이슈 #5가 종료됐다. 이 계획의 기준은 머지 후 원격 기본 브랜치 `dev@ecbae445238543733fccf0c6ba2b7fd9e0ae98e9`다. 2026-12-06 이 커밋에서 로컬 `feat/7-post-report`를 생성하고 전환했다. [로드맵 PR #6](https://github.com/louie-kury/KJM-moderation-service/pull/6) · [문서 이슈 #5](https://github.com/louie-kury/KJM-moderation-service/issues/5)
- 계약 기준은 조사 당시 공통 문서 PR #52의 `592a2422`다. PRD §6.7·6.10의 COM-02, §8의 소유권, D08·D18과 Q06·Q16을 적용한다. 아래 HTTP 표현은 공통 API 초안이며, 실제 배포 결과는 별도로 확인한다. [PR #52](https://github.com/louie-kury/louie-kury-document/pull/52) · [PRD](https://github.com/louie-kury/louie-kury-document/blob/592a2422/docs/prd.md#67-커뮤니티--com) · [공통 계약](https://github.com/louie-kury/louie-kury-document/blob/592a2422/docs/api/README.md#공통-계약) · [신고 API](https://github.com/louie-kury/louie-kury-document/blob/592a2422/docs/api/community.md#L518-L614)

## 실제 서비스에서 확인한 신원과 게시글

| 확인한 코드 | 이번 흐름에 미치는 영향 |
| --- | --- |
| Auth `dev@2cd24606`의 `RsaJwtSigner`는 RS256 서명에 `iss/aud/sub/iat/exp`를 담고 JWKS를 제공한다. `sub`는 계정 UUID다. [Auth 발급 코드](https://github.com/louie-kury/KJH-auth-service/blob/2cd24606/src/main/java/com/kjh/auth/login/adapter/out/crypto/RsaJwtSigner.java) | 계정 UUID는 토큰으로 식별할 수 있다. 토큰 내 신고자 유형은 없다. 보호자 기본값을 채우거나 클라이언트가 보낸 역할을 저장하면 실제 계정 유형을 보장할 수 없다. |
| Gateway `dev@dcd288c5`는 외부 토큰을 JWKS로 검증하고 클라이언트가 보낸 내부 신원 헤더를 제거한 뒤 `X-Account-Id`, HMAC 서명의 `X-Internal-Token`을 전달한다. 내부 토큰에는 `iss=gateway`, 서비스별 `aud`, UUID인 `sub`와 `accountId`, `jti/iat/exp`가 있다. [외부 토큰 검증](https://github.com/louie-kury/gateway/blob/dcd288c5/src/main/java/com/example/gateway/adapter/out/jwt/JwksAccessTokenVerifier.java) · [헤더 전달](https://github.com/louie-kury/gateway/blob/dcd288c5/src/main/java/com/example/gateway/adapter/in/web/AccessIdentityGatewayFilter.java) · [내부 토큰 발급](https://github.com/louie-kury/gateway/blob/dcd288c5/src/main/java/com/example/gateway/adapter/out/jwt/HmacInternalTokenIssuer.java) | 신고는 서명·발급자·자기 서비스용 대상·유효시간과 헤더 UUID의 `sub/accountId` 일치를 검증한다. Gateway 업무 라우트는 주석이고 팀 `deploy-service/docker-compose.yml`의 신고 서비스 블록에는 MySQL·Redis·Kafka·Eureka 설정만 있다. 기존 배포에서 검증 키를 공급할 수 있는지 담당자 확인이 필요하다. [Gateway 라우트](https://github.com/louie-kury/gateway/blob/dcd288c5/src/main/resources/application.yaml#L48) |
| Board `dev@eb0bc036`의 `GET /api/posts/{postId}`는 공개 상세다. `findDetail`은 게시글 UUID와 `deleted_at IS NULL`을 조건으로 조회한다. 응답 매퍼는 `p.author_uuid`를 `data.author.memberId`로 보낸다. [PostController](https://github.com/louie-kury/KGB-board-service/blob/eb0bc036/src/main/java/com/louiekury/board/post/adapter/in/web/PostController.java) · [PostReadRepository](https://github.com/louie-kury/KGB-board-service/blob/eb0bc036/src/main/java/com/louiekury/board/post/adapter/out/mysql/repository/PostReadRepository.java) · [PostVoMapper](https://github.com/louie-kury/KGB-board-service/blob/eb0bc036/src/main/java/com/louiekury/board/post/adapter/in/web/mapper/PostVoMapper.java) | 2026-12-06 사용자가 모든 게시글은 공개라고 확정했다. 신규 접수에는 이 상세 조회를 사용하고, `data.author.memberId`를 인증된 신고자의 계정 UUID와 비교한다. 공개 상세의 404만으로 미존재·숨김·삭제를 구분할 수 없다. 소유 서비스가 삭제 사실을 전달하는 경로는 아직 연결되지 않았다. |

2026-12-06 재확인 결과, Auth `dev@cbb1ad9c`는 계정 UUID를 토큰 주체로 발급하고 Member `dev@0bbfddf8`는 `GET /api/members/me`로 프로필을 반환하지만 두 응답 모두 보호자·수의사 유형을 제공하지 않으며, Gateway와 Board의 `dev`는 위 표의 커밋과 일치했다. [Auth 발급 코드](https://github.com/louie-kury/KJH-auth-service/blob/cbb1ad9c/src/main/java/com/kjh/auth/login/adapter/out/crypto/RsaJwtSigner.java) · [Member 조회](https://github.com/louie-kury/KJH-member-service/blob/0bbfddf8/src/main/java/com/kjh/member/profile/adapter/in/web/ProfileController.java) · [Member 응답 필드](https://github.com/louie-kury/KJH-member-service/blob/0bbfddf8/src/main/java/com/kjh/member/profile/adapter/in/web/ProfileResponse.java)

프론트 지정 경로 `C:/workspace/louie-kury/louie-kury-frontend`의 로컬 `main@92aa202`은 README만 있다. 원격 `dev@80756c5c`에는 Next.js App Router·인증·홈 피드가 있고 게시글 상세·신고·내역 라우트는 없다. 프론트는 게시글 메뉴 진입점, 폼, 내역 화면을 담당한다. 서버 인증 세션의 `token.springAccessToken`을 Gateway용으로 전달하고 프론트가 자체 발급한 `session.accessToken`과 구분하는 방안을 제안한다. 현재 credentials 로그인 분기에서 Spring 토큰을 보관한다. 소셜 분기에서는 프론트 자체 토큰만 확인되어 소셜 로그인에 쓸 Gateway 인증 계약을 따로 합의해야 한다. 프론트 구현 전에는 UI 수용 기준을 HTTP 검증과 별도로 기록한다. [프론트 dev 앱 구조](https://github.com/louie-kury/louie-kury-frontend/tree/80756c5c/src/app) · [인증 토큰 처리](https://github.com/louie-kury/louie-kury-frontend/blob/80756c5c/src/lib/authOptions.ts#L119-L136) · [홈 피드](https://github.com/louie-kury/louie-kury-frontend/blob/80756c5c/src/components/organisms/home-feed.tsx)

## 화면 행동과 API

클라이언트 계약은 Bearer 토큰으로 Gateway의 `/moderation-service` 접두 경로를 호출하는 것이다. 로컬 서비스는 미디어 개발 구현을 참고해 Gateway 원문 키의 UTF-8 바이트로 HMAC 서명을 검증한다. 내부 검증 키 미설정은 세 API 모두 503, 누락·오류 신원은 401이며 조회·접수를 진행하지 않는다. 두 GET 요청에는 멱등 키가 필요 없다. 아래 경로는 신고 서비스가 받는 경로다. 성공은 `{data}`, 서비스 오류는 `{code,message}` 형식을 따른다.

| 화면 행동 | 백엔드 계약 | 프론트 담당 |
| --- | --- | --- |
| 게시글 메뉴에서 신고 열기 | `GET /api/report-reasons?targetType=POST` → 200. POST에 활성인 사유의 `reasonCode`, `name`만 반환 | 비로그인 안내, 로딩·빈 목록·조회 실패·재조회. 화면에 사유를 고정하지 않는다. |
| 사유 하나와 본문 제출 | `POST /api/reports`는 `Idempotency-Key` 헤더가 필수다. 본문에 `targetType=POST`, 게시글 UUID인 `targetId`, `reasonCode`, `content`를 보낸다. 201에 `reportId`, `receivedAt` 반환. 신규 상태는 `RECEIVED` | 제출 단위로 `Idempotency-Key`를 보관한다. 201에서 완료 표시, 최초 성공 후 24시간 안에는 같은 입력·키로 재전송하고, 만료 뒤에는 본인 내역에서 확인한다. 자기 신고·중복·유효성 오류를 구분하고 사유 중지 시 다시 조회한다. |
| 본인 내역 열기 | `GET /api/reports/me?page=0&size=10` → 200. 인증 주체로 행과 집계를 제한한 뒤 `status`·`targetType` 필터를 함께 적용. 기본 10, 최대 50. 상태는 `RECEIVED/IN_PROGRESS/COMPLETED` | 제출 후 목록 갱신, 상태·빈 목록·페이지·실패 안내. 목록에서는 삭제 확인 여부를 표시하고, 링크를 눌렀을 때 Board 상세 응답으로 이동 가능 여부를 판단한다. |

내역에는 신고 ID·대상 유형/ID·`targetDeleted`·`contextPostId`(게시글은 null)·사유 코드/이름·본문·상태·접수일을 반환한다. 운영자 ID, 조치 결과·메모, 신고자 식별 필드는 응답에서 제외한다. 원본 신고 테이블을 조회하므로 사유가 중지되거나 게시글이 삭제돼도 행과 전체 건수를 보존한다. 공통 API 처리 규칙에 따라 접수일 내림차순, 동시각이면 공개 `reportId` 내림차순으로 정렬한다.

목록의 `targetDeleted=true`는 소유 서비스가 삭제를 명확히 확인한 경우에만 반환하고 화면에 ‘삭제된 게시글’을 표시한다. `false`는 삭제 미확인을 뜻하며 글을 열 수 있다는 보장은 없다. 현재 구현은 삭제 확인 경로가 없어 모든 행에 `false`를 반환한다. 아래 클릭 동작은 프론트 검증 대상이다. 사용자가 글 링크를 누르면 프론트는 Board 상세의 200에서 글을 열고, 원인을 구분할 수 없는 404에서는 ‘현재 볼 수 없는 게시글입니다’를 표시한다. 타임아웃·5xx에서는 일시적 실패를 안내하고 재시도를 제공한다. 어떤 경우에도 목록의 신고 행과 집계를 보존한다.

### 공개 Swagger 문서의 근거

- Pet `dev@6a1d50f2`는 OpenAPI 설정에 HTTP Bearer JWT 스킴을 등록하고 메서드별로 인증과 오류 스키마를 표시한다. 서버 URL은 해당 설정에서 지정하지 않는다. Pet은 자체적으로 Auth JWKS로 외부 토큰을 검증하며 업무 오류는 신고와 같은 `{code,message}`다. [OpenAPI 설정](https://github.com/louie-kury/JYJ-pet-service/blob/6a1d50f2/src/main/java/com/louiekury/pet/global/config/OpenApiConfig.java#L13-L16) · [메서드별 계약](https://github.com/louie-kury/JYJ-pet-service/blob/6a1d50f2/src/main/java/com/louiekury/pet/global/swagger/PetControllerDocs.java#L16-L37) · [토큰 검증](https://github.com/louie-kury/JYJ-pet-service/blob/6a1d50f2/src/main/java/com/louiekury/pet/global/security/AuthenticatedMember.java#L33-L64) · [오류 응답](https://github.com/louie-kury/JYJ-pet-service/blob/6a1d50f2/src/main/java/com/louiekury/pet/global/web/exception/GlobalExceptionHandler.java#L23-L35)
- Board `dev@eb0bc036`는 서버 `/`와 전역 Bearer를 선언하고 공개 게시글 목록·상세에는 메서드의 빈 보안 선언을 쓴다. 게시글 생성은 내부 `X-Account-Id`를 받으며, 오류 래퍼는 숫자 `status`·`message`·`data`를 사용한다. 신고의 세 경로에는 모두 인증이 필요하다. [서버·보안 스킴](https://github.com/louie-kury/KGB-board-service/blob/eb0bc036/src/main/java/com/louiekury/board/common/swagger/SwaggerConfig.java#L12-L17) · [공개·인증 메서드](https://github.com/louie-kury/KGB-board-service/blob/eb0bc036/src/main/java/com/louiekury/board/post/adapter/in/web/PostController.java#L63-L86) · [게시글 오류](https://github.com/louie-kury/KGB-board-service/blob/eb0bc036/src/main/java/com/louiekury/board/post/adapter/in/web/exception/PostExceptionHandler.java#L22-L31) · [응답 필드](https://github.com/louie-kury/KGB-board-service/blob/eb0bc036/src/main/java/com/louiekury/board/common/response/BaseResponseEntity.java#L7-L15)
- 신고의 사용자용 입력은 Auth의 RS256 액세스 토큰이다. Gateway `dev@dcd288c5`가 외부 Bearer를 검증하고 기존 내부 신원 헤더를 제거한 뒤 검증한 신원을 전달한다. Gateway의 401(`UNAUTHORIZED`, ‘인증이 필요합니다.’)과 본문 없는 503은 신고 서비스가 생성하는 401·503 JSON과 구분한다. 신고 명세는 `servers=/moderation-service`와 서비스 경로 `/api/…`를 사용한다. 공용 Swagger 문서에서는 Gateway 프록시가 같은 서버 값으로 교체한다. [외부 토큰 검증](https://github.com/louie-kury/gateway/blob/dcd288c5/src/main/java/com/example/gateway/adapter/out/jwt/JwksAccessTokenVerifier.java) · [인증 필터](https://github.com/louie-kury/gateway/blob/dcd288c5/src/main/java/com/example/gateway/adapter/in/web/AccessIdentityGatewayFilter.java) · [문서 프록시](https://github.com/louie-kury/gateway/blob/dcd288c5/src/main/java/com/example/gateway/config/ServiceApiDocsProxyController.java#L52-L56)

## 저장소 근거와 한 PR의 변경

[Flyway V1](../../src/main/resources/db/migration/V1__create_moderation_schema.sql), 팀 `deploy/mysql/init/01_write.sql`의 `USE svc_moderation` 절과 `03_seed.sql`, [신고 ERD](https://github.com/louie-kury/louie-kury-document/blob/592a2422/docs/erd/svc_moderation.md)를 대조했다.

| V1·팀 원본 SQL의 제약 | 로컬에 적용한 마이그레이션 |
| --- | --- |
| `report`의 숫자 PK와 외부 `uuid`는 유일하다. 신고자 UUID/유형, 대상 UUID/유형, 본문(`VARCHAR(2000)`), 상태·접수일이 필수다. CHECK는 신고자 `CAREGIVER/VETERINARIAN`, 대상 두 회원 유형 및 `POST/COMMENT`, 상태 세 값을 허용한다. 대상·신고자에 외부 FK가 없고 업무 중복 인덱스도 없다. | V3은 POST일 때만 값이 있는 생성 열 `reported_post_uuid`와 `reporter_uuid`의 복합 UNIQUE를 적용한다. 같은 글에 여러 신고자가 신고할 수 있고, 이후 회원 신고의 맥락 키도 막지 않는다. UUID 생성 충돌·다른 무결성 오류를 업무 중복으로 바꾸지 않는다. |
| V1에서 `report.reporter_uuid`와 `report.reporter_type`은 모두 `NOT NULL`이다. 유형이 없는 신고 행을 저장할 수 없다. | **2026-12-06 사용자 승인.** 검증된 `reporter_uuid`는 필수다. 서버가 신뢰할 수 있는 유형을 확인하면 해당 값을, 확인할 수 없으면 `reporter_type`에 `NULL`을 저장한다. V1을 유지하고 신규 Flyway V2에서 `report.reporter_type` 한 열의 NULL 허용 여부만 변경한다. 기존 두 유형(`CAREGIVER`, `VETERINARIAN`)에 대한 CHECK, 다른 열·제약, 기존 행과 값은 보존한다. |
| `report_reason`의 `(target_type,code)`는 유일하다. `report_reason_pick`의 FK 둘과 `(report_id,report_reason_id)` UNIQUE는 사유 0개·여러 개를 허용한다. | V3에서 기존 신고당 사유가 정확히 하나인지 점검한다. V4에서 `pick.report_id`에 UNIQUE를 추가하고, 사유 활성·대상 유형을 마지막으로 확인한 뒤 report와 한 개의 pick을 한 트랜잭션에서 저장한다. 사유 상태 변경과 제출이 겹칠 때는 같은 사유 행을 잠가 순서를 정한다. 이 조합으로 정상 쓰기에서 정확히 하나가 커밋된다. |
| V1에 시드와 멱등 결과가 없다. 팀 시드는 POST 사유 SPAM(스팸), ABUSE(욕설) 및 기존 신고·선택 예시를 포함한다. | V5는 `POST /api/reports` 전용 `report_submission_key`의 `(reporter_uuid,key_digest)`에 입력 지문·성공 신고·만료 시각을 연결한다. V6은 `ABUSE`, `SEXUAL_CONTENT`, `SPAM`, `PERSONAL_INFORMATION`, `OTHER` 중 누락된 POST 사유만 추가하고, 팀 시드의 기존 이름·활성 값은 보존한다. |

1. 인증 후 `Idempotency-Key`가 없으면 쓰기 전에 거부한다. 신규 신고에 UTC로 저장한 `report.created_at`(접수증의 `receivedAt`)을 T로 두고, 현재 시각이 T+24시간 **미만**일 때 같은 주체·키·입력의 요청에는 Board 재조회 없이 최초 `reportId`와 `receivedAt`을 반환한다. 이 기간에 같은 키로 입력을 바꾸면 409 `IDEMPOTENCY_CONFLICT`다. 재전송은 만료 시각을 연장하지 않는다. 정확히 T+24시간부터 접수증 재전송을 종료한다. 이후 기존 신고는 본인 내역에서 확인하며, 같은 계정이 같은 게시글을 다시 신고하면 기존 키와 새 키 모두 409 `REPORT_ALREADY_EXISTS`다. 신고와 내역 집계는 그대로 유지한다.
2. 신규 요청은 본문과 대상 유형을 검증한 뒤 쓰기 트랜잭션 밖에서 Board `GET /api/posts/{postId}`를 호출한다. 공개 글의 `data.author.memberId`가 인증 주체와 같으면 400 `SELF_REPORT_NOT_ALLOWED`다. Board 404면 신규 접수를 404 `NOT_FOUND`로 거부한다. 타임아웃·5xx면 일시적 연동 실패로 응답해 같은 키·입력으로 재시도할 수 있게 한다. 작성자 누락도 연동 실패다. 신규 접수가 실패하면 report·사유 선택(pick)·성공 키의 증가분은 각각 0이다.
3. 짧은 쓰기 트랜잭션에서 멱등 키를 확보하고, 사유·신고·선택·접수 결과를 함께 확정한다. 같은 키 경합은 롤백 후 새 읽기에서 승자의 커밋과 입력 지문을 확인한다. 다른 키의 같은 업무 대상은 DB 유일 제약으로 409 `REPORT_ALREADY_EXISTS`를 반환한다. 접수 중 오류면 부분 행과 키 예약을 함께 롤백한다.
4. V2 적용 전후의 열·제약과 기존 데이터를 대조한다. V3~V6 적용 전에는 기존 POST 중복, 사유 선택 0건/복수, 코드 충돌과 Flyway 이력을 조사한다. 팀 DB 정렬 규칙은 `utf8mb4_0900_ai_ci`다. 멱등 키 원문의 UTF-8 바이트를 SHA-256으로 해시해 대소문자를 구분한다. 기존 행이나 시드가 신규 제약에 맞지 않으면 건수와 차이를 보고하고 정리·매핑을 합의한다. 자동 삭제하지 않는다. 기존 시드의 문자열 ID도 조회할 수 있어야 한다.

### 구현 위치와 책임

| 파일·메서드 | 책임 |
| --- | --- |
| `report/adapter/in/web/ReportController`, `ReportVoMapper`, `GatewayAuthentication` | 세 경로의 내부 토큰과 `X-Account-Id`를 검사한다. 검증한 계정 UUID로 신고·본인 내역을 처리하고, 신고자 유형은 NULL로 저장한다. |
| `report/application/port/out/PostAuthorLookup.findAuthor`, `report/adapter/out/http/BoardPostLookup` | 독립 조회 클라이언트가 Board 상세의 게시글 ID와 작성자 UUID를 확인한다. 404면 빈 결과, 통신 오류나 잘못된 응답이면 조회 실패를 반환한다. [앱 설정](../../src/main/resources/application.yaml)의 `moderation.board.base-url` 기본값은 `http://board-service:8080`이며 환경에 맞게 Spring 설정으로 지정할 수 있다. `SubmitReportService.submit`에서 이 결과로 자기 신고와 신규 접수 가능 여부를 판단한다. |
| `report/adapter/out/mysql/JpaPostReportStore`, `entity/`, `repository/` | `ReportRepository.saveAndFlush`로 신고를 저장하고 선택 사유와 멱등 키를 같은 트랜잭션에서 확정한다. 키 예약은 `ReportSubmissionKeyRepository.acquire`가 MySQL 원자적 upsert로 수행한다. 신고 PK·사유 FK·멱등 복합 키는 V1~V6 스키마에 맞춘다. |
| `report/application/service/query/GetMyReportsService`, `report/adapter/out/mysql/repository/JpaPostReportQuery` | 활성 사유는 `ReportReasonRepository`로 조회한다. Querydsl 목록과 건수는 `ownedPosts` 조건을 공유하고 한 읽기 트랜잭션에서 실행한다. 목록은 사유 조인 후 접수일·공개 신고 ID 내림차순으로 페이징하고 공개 DTO 필드만 반환한다. |

경로는 `src/main/java/com/louiekury/moderation/` 기준이다. 최초 JDBC 저장·조회 어댑터는 PR #8에서 Spring Data JPA와 Querydsl로 전환했다. Flyway가 고유 키를 관리하고 Hibernate는 `ddl-auto=validate`로 엔티티를 검사한다. [저장 방식 결정](../adr/post-report-persistence.md)

명시적 생성자, VO 매퍼, 포트 DTO, 트랜잭션과 외부 연동 분리, 비밀·본문 로그 제외를 적용한다. 구현에 맞춰 README와 OpenAPI의 상태·필드·오류를 동기화한다. [백엔드 컨벤션](https://github.com/louie-kury/louie-kury-document/blob/592a2422/docs/convension/BACKEND_CODE_CONVENTIONS.md) · [서비스 적용 사례](../../AGENTS.md#구현-방법을-결정하기-전에)

## 실제 연동·공통 문서 반영 전 확인할 사항

| 담당 | 합의할 결정 |
| --- | --- |
| Auth·Gateway·신고·배포 | 검증된 계정 UUID 전달, 업무 라우트·내부 토큰 대상·키 주입 경로와 배포 버전을 확인한다. UUID를 검증할 수 없으면 접수를 거부한다. UUID가 검증되면 서버가 확인할 수 없는 유형은 승인된 정책에 따라 NULL로 저장한다. 팀 Compose 원본과 실행 중인 프로젝트는 읽기 전용이다. |
| Board·신고 | 삭제 표시 정책은 확정됐다. 소유 서비스가 삭제를 확인한 근거를 신고 내역에 전달할 경로는 미연결이다. 해당 경로를 정하고 연결한 뒤 실제 삭제 확정 사례를 검증한다. |
| 프론트·신고 | 본문은 유니코드 코드 포인트 2,000개까지 원문을 보존하고 공백 단독·문자열 외 값을 거부한다. POST 대상과 null 또는 생략된 `contextPostId`만 허용한다. 공개 UUID·사유 코드·원문 본문으로 같은 입력을 판정하며 201은 접수증을 반환한다. 프론트의 같은 키 재사용·오류 안내·실제 로그인 경로는 연동 검증이 필요하다. |
| DB·공통 문서 담당 | 공용·팀 DB에 V2~V6을 배포하려면 DDL 적용 경로와 별도 배포 승인이 필요하다. 공통 문서·ERD 변경도 별도로 합의한다. 팀 `deploy/mysql/init/02_read.sql`의 `vet_query.q_report.reporter_type`은 `NOT NULL`이다. 3단계 본인 내역은 원본을 읽으며, 향후 조회 모델 연동 전에 유형 미확인 건을 어떻게 반영할지 별도로 합의한다. |

## 완료 조건과 검증 순서

| 환경 | 입력과 확인할 결과 |
| --- | --- |
| 단위·웹 계약 | 제출 키 누락은 Board·저장 포트 호출 전에 거부하고 report·pick·성공 키 증가분이 각각 0인지 확인한다. 두 GET은 키 없이 정상 조회한다. 검증된 신고자와 Board 대역의 작성자가 같으면 자기 신고 오류를 반환하며 신규 행은 없다. 사유 하나 필수, 빈 값·공백·2,001자 거부와 1자·2,000자 허용(이모지 포함). 없는 사유·중지된 사유·다른 대상용 사유는 400 `INVALID_REPORT_REASON`. 인증 실패, 잘못된 유형·필터·페이지, 사유 로딩 후 중지된 경우도 검증한다. |
| 로컬 Docker · 테스트 전용 실제 MySQL | 이슈 승인 후 저장·조회 코드가 생기는 시점부터 검증한다. 공용 DB와 팀 Compose는 사용하지 않는다. 빈 DB와 팀 SQL로 초기화한 로컬 복제본에서 Flyway 적용·재기동·기존 데이터 보존을 확인한다. 합성 계정 A·B, 게시글, 활성·중지 사유를 fixture로 준비한다. |
| 같은 MySQL · V2와 신고자 유형 | V1→V2 전후 `SHOW CREATE TABLE`과 fixture 행을 대조해 `report.reporter_type`만 NULL 허용으로 바뀌고 기존 값·제약이 보존되는지 확인한다. `reporter_uuid` 누락과 허용 목록 밖의 비NULL 유형은 거부돼야 한다. 검증된 UUID로 `NULL`과 기존 두 유형을 저장하고, 접수·조회 구현 시 유형 미확인 신고도 본인 목록·집계에 포함되는지 확인한다. |
| 같은 MySQL · 접수와 재시도 | 두 독립 연결에서 동시에 제출한다. 같은 키·같은 입력은 같은 접수 결과, 같은 키·다른 입력은 409 멱등 충돌, 다른 키·같은 대상은 성공 1회와 409 업무 중복이다. 응답 유실 후 같은 키로 재시도해도 SQL에서 report·pick·성공 키 각 1건이다. 커밋 직전 실패를 주입하면 각 0건이고 재시도하면 각 1건이다. |
| 같은 MySQL · 만료 경계 | 테스트 시계를 고정해 T+24시간 직전에는 같은 접수 번호·시각을 받고, 정확한 경계와 그 이후에는 재전송이 종료되는지 확인한다. 만료 직전 재시도로 기한이 늘어나지 않아야 한다. 만료 시각에 기존 키·새 키를 독립 연결에서 동시에 제출하면 둘 다 409 업무 중복이고 report·pick·본인 내역·전체 건수는 각 1건으로 유지돼야 한다. |
| 같은 MySQL · 본인 내역 | A·B가 같은 제3자 글을 동일한 키 문자열로 각각 신고한다. 두 접수가 독립적으로 성공해야 한다. 상태와 게시글이 다른 fixture를 더한 뒤 각 계정으로 조회 서비스를 호출한다. 목록의 신고 ID와 전체 건수가 해당 신고자·필터로 조회한 SQL 결과와 일치하는지, 다음 페이지에도 상대 신고가 없는지 확인한다. |
| 직접 HTTP(격리 앱·MySQL, 외부 의존은 대역) | 세 경로의 상태 코드와 응답 필드, 201 접수값과 내역 일치, 헤더 누락·불일치 거부, 의존 서비스 오류 시 롤백을 검증한다. 이 결과는 외부 시스템이 실제로 같은 방식으로 동작하는지 확인하지 않는다. |
| 실제 Auth·Gateway·Board | 합성 계정 A·B와 각자 쓴 게시글을 준비한다. A의 자기 신고는 400과 DB 0건, B 글 신고는 201과 1건. 새 제출에서 공개 상세 404는 404 `NOT_FOUND`, 타임아웃·5xx는 재시도 가능한 실패이며 report·pick·성공 키 증가분이 각각 0인지 확인한다. 멱등 결과 보관 기간 내 같은 키·입력으로 재시도하면 이미 성공한 접수는 글이 사라진 뒤에도 원래 접수 번호·시각을 반환하고 기존 행 수를 유지해야 한다. 유효한 로그인·내부 신원, 만료·잘못된 대상·신원 불일치 거부를 각 서비스 버전과 함께 기록한다. |
| 본인 내역·화면 QA | 두 계정의 동일 키 접수가 각각 201인지, 각 토큰으로 연 화면에 본인의 접수만 보이고 운영 정보가 제외되는지 확인한다. 새 사용자 빈 목록, 동시각 정렬, 사유 중지 후 내역 유지, 삭제된 글의 내역 보존을 확인한다. 삭제가 확인된 fixture는 목록에 ‘삭제된 게시글’로 표시한다. 삭제 미확인 fixture는 `false`이며 링크 클릭 시 원인 불명 404에는 ‘현재 볼 수 없는 게시글입니다’, 타임아웃·5xx에는 재시도 안내가 보여야 한다. 모든 경우 기존 목록·전체 건수가 유지되는지 확인한다. 실제 로그인 유형과 프론트·백엔드 배포 버전을 기록한다. 실제 화면에서 메뉴 → 사유 조회 → 제출 → 목록 갱신을 별도 확인한다. |

이슈 승인 뒤 tester가 기대 결과를 먼저 작성해 미구현 실패를 확인하고, implementer가 구현한 뒤 같은 검사를 반복한다. JDK 17에서 `.\gradlew.bat clean test bootJar`를 실행하고, [README](../../README.md#mysql과-flyway-확인)의 절차로 격리 DB와 앱을 준비해 실제 HTTP 결과를 기록한다. 독립 코드 리뷰와 블랙박스 QA는 별도 reviewer가 담당한다. 배포 환경이나 외부 기능이 없으면 해당 확인은 차단으로 기록한다. 머지된 [기동 PR #4](https://github.com/louie-kury/KJM-moderation-service/pull/4)에서 통과한 테스트 4개와 JAR 빌드는 이전 단계 증거다. 개발 서버의 Eureka 등록·Gateway 문서 응답·공용 Swagger UI 확인은 열린 [기동 이슈 #3](https://github.com/louie-kury/KJM-moderation-service/issues/3)에서 추적한다.

### PR #8의 JPA·Querydsl 전환 전 검증

**2026-12-06 V2 검증 결과.** JDK 17과 로컬 Docker MySQL 8.4.13에서 V1의 신고자 유형 NULL 저장 거부를 재현했다. V2 적용 후 통합 테스트를 포함한 5건이 모두 통과했고 오류·건너뜀은 0건이었다. `bootJar`도 통과했다. 팀 원본 `01_write.sql`·`03_seed.sql`의 신고 절로 만든 격리 복제본에서 네 테이블의 `SHOW CREATE TABLE` 결과가 V1과 일치했다. 버전 1을 명시적으로 baseline한 뒤 V2가 한 번 적용됐고, 다시 실행했을 때 적용 건수는 0이었다. Flyway `validate`가 성공했고 사유 2건·신고 1건·사유 선택 1건의 모든 값과 빈 outbox가 유지됐다. 리뷰 후 테스트의 마이그레이션 목표 버전만 2로 고정하고 해당 MySQL 통합 테스트 1건을 다시 실행해 통과했다.

**2026-12-06 Board 조회 클라이언트 검증 결과.** 루프백 주소에 띄운 HTTP 테스트 서버로 작성자 조회, 404, 서버·연결 오류, 게시글 ID 불일치, 잘못된 응답을 포함한 9건이 통과했다. JDK 17에서 `clean test bootJar`를 실행해 테스트 13건과 JAR 빌드가 통과했다. 이 실행에서는 선택 실행하는 MySQL 테스트 1건을 건너뛰었으며, 앞선 Docker MySQL 검증에서는 통과했다. 리뷰 후 응답 헤더가 3초 읽기 제한을 넘겨 지연되면 404와 구분해 조회 실패로 처리하는 테스트 1건을 추가했고, 단독 재실행에서 통과했다. [Board 조회 테스트](../../src/test/java/com/louiekury/moderation/report/adapter/out/http/BoardPostLookupTest.java)

**2026-12-06 세 API 검증 결과.** JDK 17에서 테스트 전용 Docker MySQL을 활성화하고 `clean test bootJar`를 실행해 전체 30건과 JAR 빌드가 통과했다. 팀 SQL 격리 복제본에서 baseline 1 이후 V2~V6 적용과 Flyway `validate`가 성공했고 재실행 적용 건수는 0이었다. 중복 POST, 사유 0개·2개를 각각 준비한 V2 스키마 세 개에서는 V3이 중단되고 원 데이터와 V2 구조가 유지됐다. 리뷰 수정 뒤에는 500 응답의 공개 오류 필드, 숫자·불리언 본문에 대한 400과 내역·키 미생성 등 해당 테스트 3건을 실행해 통과했고 최신 JAR를 생성했다.

**독립 HTTP QA.** 최종 JAR와 전용 MySQL 8.4.13에 합성 신원과 Board HTTP 대역을 연결했다. 활성 사유 5개를 조회하고 두 계정이 각각 201로 접수했다. 이후 Board 404에서 기존 키는 원래 접수증, 새 키는 409였고 각 계정은 자신의 내역·전체 건수 1건만 조회했다. 한 계정의 키만 만료시키자 해당 계정은 기존·새 키 모두 409이고 내역은 유지됐으며 다른 계정은 접수증 재전송이 가능했다. 정확한 24시간 경계는 MySQL 통합 테스트에서 별도로 확인했다. 팀 개발 DB·Compose 배포·실제 Auth/Gateway/Board·프론트 화면 흐름은 미검증이다.

**게시 전 추가 검증.** 두 지적을 확인하기 위해 사례 3건을 먼저 추가했다. 본인 내역은 두 계정의 필터별 페이지·정렬·총계를 독립 SQL과 대조했고 사유 중지 전후에도 각자의 기존 내역이 보존됐다. 커밋 직전 실패를 주입한 경우 별도 연결에서 신고·사유 선택·성공 키가 모두 0건이고, 같은 키·입력으로 재시도한 뒤에만 각 1건이 저장됐다. 신규 사례는 첫 실행부터 통과해 제품 코드를 추가로 수정할 필요가 없었다.

JDK 17·로컬 Docker MySQL 8.4.13에서 `.\gradlew.bat test --rerun --tests '*ReportHttpIntegrationTest' --tests '*SubmitReportMySqlIntegrationTest'`로 해당 두 클래스를 다시 실행했다. HTTP 10건과 MySQL 접수 11건, 총 21건이 통과했고 건너뜀은 0건이었다. 독립 코드 리뷰에서 두 지적이 해결됐고 추가 지적은 없었다.

### PR #8의 JPA·Querydsl 전환 후 검증

JDK 17과 전용 Docker MySQL 8.4.13에서 `clean test bootJar`를 실행해 전체 37건과 JAR 빌드가 통과했다. HTTP 11건에는 기존 비UUID 식별자의 내역 조회가 포함됐다. MySQL 신고 접수 11건은 동시 요청·롤백·최초 성공 후 24시간의 만료 경계를 포함했다. Board 조회 10건, V2 마이그레이션 1건, 기동 검사 4건도 통과했다.

독립 HTTP QA에서는 합성 신원과 Board 대역으로 두 동시 제출이 동일한 접수증과 201을 반환하고, 입력 충돌과 중복 신고는 각각 409인 것을 확인했다. A·B 계정은 각자 자기 신고 1건만 조회했다. A의 키만 만료한 뒤에도 B의 재전송은 201이었다. 실제 배포된 Auth·Gateway·Board 및 프론트 화면 연동은 미검증이다.

**로그 수정 후 대상 검증.** 기존 WARN 설정에서 중복 키 경합 시 DB 진단 로그에 식별자가 노출되는 것을 재현하고 해당 로그 카테고리만 비활성화했다. 실제 MySQL 경합 3건과 롤백·재시도 1건이 모두 통과했고 건너뜀은 0건이었다. `bootJar`와 독립 리뷰의 수정 확인도 통과했다.

### PR #8의 생성 OpenAPI 검증

기준 커밋 `c22053c`의 실제 `GET /api/docs` 응답에서 공개 Bearer 인증과 경로별 응답 계약을 확인하는 테스트 2건이 실패했다. 첫 수정 후 HTTP 테스트 13건 중 12건이 통과했다. 클래스와 POST 메서드에 함께 선언한 503 응답이 겹쳐 POST의 Board 조회 장애 설명이 사라진 문제를 메서드별 503 선언으로 수정했다. 독립 QA에서 POST 필수 `Idempotency-Key` 헤더의 타입 스키마 누락도 확인했다.

최종 수정 후 JDK 17·전용 Docker MySQL 8.4.13에서 `.\gradlew.bat test --tests '*ReportHttpIntegrationTest' bootJar`를 실행해 HTTP 테스트 13건과 JAR 빌드가 통과했다(건너뜀 0건). 생성 JSON에서 세 경로의 HTTP Bearer JWT 보안, 내부 헤더 비노출, POST 전용 필수 문자열 키, GET 200·POST 201의 `data` 구조를 확인했다. 경로별 400·401·500·503 및 POST 404·409의 오류 스키마·예시와 실제 신고 API 응답을 검증했다. 독립 QA도 최종 JAR(`77F4F517`)의 생성 문서에서 `Idempotency-Key`의 이름, 헤더 위치, 필수 여부, 문자열 타입을 확인했다. 개발 서버의 실제 Gateway·Auth·Board·공용 Swagger UI 연동은 미검증이다.

**요청 명세와 공백 본문 검증.** `28a58a0`에서 새 테스트 4건이 실패했다. 생성 JSON에는 POST 본문·GET 조회 조건이 충분히 명시되지 않았고, NEL(`U+0085`) 단독 또는 다른 공백과 섞인 본문이 각각 201로 접수됐다. 수정 후 신고 본문은 `targetType=POST`, UUID인 `targetId`, `reasonCode`, 1~2,000자의 `content`가 필수이며 `contextPostId`는 생략하거나 null만 허용한다고 명시한다. 사유 조회의 필수 POST 유형과 내역의 선택 필터·페이지 범위를 표시한다. NEL을 포함해 공백뿐인 본문은 400이고 신고·사유 선택·멱등 키는 증가하지 않는다. 유효한 내용 양쪽에 같은 공백이 있으면 내역에 원문이 보존된다.

JDK 17·전용 Docker MySQL 8.4.13에서 첫 수정 후 HTTP 17건과 MySQL 접수 11건 중 27건이 통과했다. 조회 명세에 빠진 `page`·`size` 기본값을 각각 정수 0·10으로 명시한 뒤, 남은 조회 문서 테스트 1건과 `bootJar`가 통과했다. 실제 개발 URL과 공용 Swagger UI는 미검증이다.

**POST 415 오류 계약.** `f8f182e`에서 합성 신원과 격리 Docker MySQL 8.4.13을 사용해 재현했다. 본문을 `text/plain`으로 보내거나 Content-Type을 생략한 두 요청은 415였지만 응답에 `code`가 없었고, 생성 OpenAPI에도 POST 415가 없어 3건이 실패했다. 같은 `{}`를 `application/json`으로 보내 필수 필드가 누락된 경우의 기존 400 검사는 통과했다. 수정 범위는 415를 기존 `{code,message}` 형식의 `VALIDATION_ERROR`로 반환하고 POST 명세에 문서화하는 것이다.

수정 후 JDK 17·격리 Docker MySQL 8.4.13에서 `.\gradlew.bat test --tests '*ReportHttpIntegrationTest' bootJar`를 실행해 HTTP 20건이 모두 통과했고 실패·오류·건너뜀은 0건이었다. JAR 빌드도 통과했다. 415 응답의 `Accept` 헤더가 `application/json`을 안내하고 JSON의 `code`·한국어 `message`가 생성 OpenAPI 예제와 일치했다. 독립 코드 리뷰에서 추가 지적은 없었다. 팀 배포 환경과 개발 서버 Gateway는 미검증이다.

## 승인 상태

2026-12-05 사용자가 이 실행 계획을 승인해 기능 이슈 #7을 작성했다. 2026-12-06 사용자가 이슈 #7을 승인했다. 공개 게시글의 신규 접수 경로는 확정했다. 같은 날 사용자가 신고자 UUID 필수·유형 미확인 시 NULL 저장 정책을 승인했다. 기간에 관계없이 같은 계정·게시글은 한 번만 접수하고, 필수 멱등 키로 최초 성공 후 24시간 미만에만 접수증을 재전송하기로 확정했다. 신규 접수의 404 거부, 내역 보존, 확정된 삭제·원인 불명 404·일시 장애의 표시 정책도 확정했다. 삭제 근거를 전달할 경로와 공용·팀 DB 배포, 공통 문서 변경은 별도 합의 사항이다. 세션 제목의 기능 번호는 #7이다. 사용자가 게시를 승인했고 `dev` 대상 기능 PR #8을 열었다. 사용자 요청에 따라 같은 PR에서 저장·조회 방식을 JPA·Querydsl로 전환한다. GitHub Approve와 최종 머지는 사람이 한다. [기능 PR #8](https://github.com/louie-kury/KJM-moderation-service/pull/8) · [기능 이슈 #7](https://github.com/louie-kury/KJM-moderation-service/issues/7)
