# COM-02 신고 정책과 데이터 모델

게시글·사용자·댓글 신고 계약, 후속 단계의 제품 정책을 정리한다. D08은 입력·정렬·조치 등 남은 정책을, D18은 저장소 필드·키·조회 구조를 추적한다. Q16은 신고 흐름과 신고자 보호를, Q06은 타인 자원에 대한 접근 통제를 검증하는 기준이다. [PRD §6.7·6.10·8·12·14](https://github.com/louie-kury/louie-kury-document/blob/592a24227817075f0682b953630a97c21279b76c/docs/prd.md#67-커뮤니티--com) · [사용자 신고 #31](https://github.com/louie-kury/KJM-moderation-service/issues/31)

## 제품 정책

- 로그인한 사용자는 게시글에서 글이나 작성자를, 댓글 메뉴에서 댓글·대댓글을 신고한다. 사유 하나와 최대 2,000자의 상세 내용이 필수다. 초기 사유는 욕설·비방, 음란물, 광고·도배, 개인정보 노출, 기타다. 중지된 사유는 신규 선택에서 숨기고 기존 내역에 보존한다.
- 본인의 글·댓글·계정 신고를 거부한다. 같은 계정은 같은 게시글을 기간에 관계없이 한 번만 신고할 수 있다. 같은 신고자의 같은 댓글 신고도 한 건이다. 사용자 신고는 같은 신고자·대상 회원의 근거 게시글 없는 신고 한 건과 근거 게시글별 신고 한 건을 각각 허용한다. 접수된 신고는 신고자가 수정·취소할 수 없다.
- 대상자 및 공개 프로필·댓글에 신고자 정보를 노출하지 않는다. 신고자는 본인이 제출한 대상·사유·내용·접수일·처리 상태를 본다. 운영자는 접수 → 검토 중 → 처리 완료를 관리하고 조치 여부와 선택 메모를 기록한다. 신고자에게는 검토 완료만 알리고, 조치 결과·메모·운영자 ID는 본인 내역과 알림에서 제외한다.
- 대상이 삭제돼도 신고 내역은 유지한다. 운영자는 현재 저장된 콘텐츠로 검토하며 소프트 삭제된 본문은 운영자만 볼 수 있다. 접수 당시 콘텐츠 사본은 저장하지 않는다. 접수 자체로 숨기지 않으며 운영자가 숨김을 적용하면 일반 사용자의 직접 URL·댓글·첨부 접근도 차단한다.

## 게시글 및 사용자 신고 API

세 API 모두 인증이 필요하다. 아래는 컨트롤러 경로이며 Gateway에서는 앞에 `/moderation-service`가 붙는다. 계정 UUID는 Gateway가 전달한 내부 토큰과 신원 헤더를 검증해 얻는다. 세 API 모두 검증 키 미설정은 503, 잘못된 신원은 401을 반환한다. [API 공통 계약](https://github.com/louie-kury/louie-kury-document/blob/592a24227817075f0682b953630a97c21279b76c/docs/api/README.md#공통-계약) · [신고 사유 조회와 접수 API](https://github.com/louie-kury/louie-kury-document/blob/592a24227817075f0682b953630a97c21279b76c/docs/api/community.md#L518-L575)

| API | 입력과 성공 결과 | 주요 실패 |
| --- | --- | --- |
| `GET /api/report-reasons` | `targetType=POST`, `COMMENT`, `MEMBER`에 해당하는 활성 사유 코드·이름을 200으로 반환한다. | 400 `INVALID_TARGET_TYPE` |
| `POST /api/reports` | `Content-Type: application/json`, `Idempotency-Key`, `targetType`, `targetId`, `reasonCode`, `content`를 받는다. `POST`는 게시글 UUID를 `targetId`로 받고 `contextPostId` 생략·null을 허용한다. `MEMBER`는 대상 계정 UUID를 `targetId`로 받고 근거 게시글 UUID를 선택 입력 `postUuid`로 받는다. 201 응답에는 `reportId`, `receivedAt`을 담는다. | 400 `INVALID_REPORT_REASON`·`SELF_REPORT_NOT_ALLOWED`·`VALIDATION_ERROR`, 404 `NOT_FOUND`·`MEMBER_NOT_FOUND`·`MEMBER_WITHDRAWN`, 409 `REPORT_ALREADY_EXISTS`·`IDEMPOTENCY_CONFLICT`, 본문이 있는데 Content-Type이 없거나 미지원이면 415 `VALIDATION_ERROR` (`{code,message}`), 외부 조회 장애는 503 `SERVICE_UNAVAILABLE` |
| `GET /api/reports/me` | 본인의 이력 페이지를 200으로 반환한다. 기본 10개·최대 50개다. 유형을 생략하면 전체 신고를 조회한다. `targetType=POST|COMMENT|MEMBER`로 한 유형을 선택할 수 있다. 상태 조건을 함께 쓸 수 있다. | 잘못된 필터는 400 `VALIDATION_ERROR` |

- 신고 상태는 API 응답·목록 필터와 DB에서 접수 `RECEIVED`, 검토 중 `IN_PROGRESS`, 처리 완료 `COMPLETED`를 사용한다. 예를 들어 `GET /api/reports/me?status=IN_PROGRESS`는 검토 중인 신고를 조회한다. [본인 신고 내역 요청·응답 예시](https://github.com/louie-kury/louie-kury-document/blob/592a24227817075f0682b953630a97c21279b76c/docs/api/community.md#L577-L614) · [공통 문서 PR #52](https://github.com/louie-kury/louie-kury-document/pull/52)
- 게시글 신고에서 값이 있는 `contextPostId` 또는 `postUuid`는 400이다. 사용자 신고에서 값이 있는 `contextPostId`는 400이다. 사용자 신고는 대상 Member 프로필의 상태를 확인한다. `postUuid`가 있으면 기존 Board 상세 조회에서 미삭제 게시글과 실제 작성자 일치를 확인한다. Board 상세에서 글을 찾을 수 없으면 기존 404 `NOT_FOUND`를 반환한다.
- Moderation이 `lb://member-service`의 `GET /api/internal/members/{accountId}/status`를 직접 호출한다. `accountId`는 `targetId`다. 응답 `200`의 `data.status`가 `ACTIVE`일 때만 계속한다. `WITHDRAWN`은 404 `MEMBER_WITHDRAWN`, Member의 404 `errorCode=MEMBER_NOT_FOUND`는 404 `MEMBER_NOT_FOUND`로 반환한다. `SUSPENDED`는 정지 여부를 노출하지 않도록 미존재와 같은 404 `MEMBER_NOT_FOUND`로 처리한다. 회원 유형 검증과 수의사 신고는 V2 범위다.
- [Member PR #39](https://github.com/louie-kury/KJH-member-service/pull/39)의 서비스 인증에는 `MODERATION_INTERNAL_TOKEN_SECRET`(미정의 시에만 `INTERNAL_JWT_SECRET`)의 UTF-8 원문 바이트로 HS256 서명한 `X-Internal-Token`을 사용한다. `iss`와 `sub`는 `moderation-service`, `aud`는 `member-service`, `scope`는 `member-status:read`다. `iat`와 `exp`를 포함하고 수명은 최대 60초다. 서비스 인증 실패·시간 초과·조회 장애·해석할 수 없는 응답은 저장 없이 503 `SERVICE_UNAVAILABLE`로 처리한다.
- 초기 사유는 `ABUSE`·`SEXUAL_CONTENT`·`SPAM`·`PERSONAL_INFORMATION`·`OTHER`다. 접수 시 `POST`·`COMMENT` 또는 공통 `MEMBER` 사유가 활성인지 확인한다. 본문은 원문을 보존하며 공백 단독 및 유니코드 코드 포인트 2,000개 초과 입력을 거부한다.
- 내역과 전체 건수는 같은 신고자·유형·상태 조건을 적용하고, 접수일·공개 신고 ID 내림차순으로 정렬한다. `POST` 내역은 기존 `contextPostId: null`을 유지한다. `MEMBER` 내역은 근거 게시글을 저장한 경우 `postUuid`를 반환하며, 근거 게시글이 없으면 필드를 생략한다. 실제 삭제를 판정하는 조회 계약이 연결되기 전에는 `targetDeleted`가 false이며 이는 삭제 미확인을 뜻한다. 대상 및 근거 게시글 상태가 바뀌어도 내역과 저장한 맥락은 신고 DB에 남는다.
- 같은 사용자·메서드·경로에서 `report.created_at`과 접수증 `receivedAt`을 기준으로 24시간 미만이면 같은 키·같은 입력에 최초 접수증을 반환한다. 이 기간에 같은 키의 입력을 바꾸면 409 `IDEMPOTENCY_CONFLICT`다. 재전송은 기한을 연장하지 않는다. 업무상 같은 신고는 기한이나 키 변경과 무관하게 409 `REPORT_ALREADY_EXISTS`다. 게시글 신고는 기존 게시글 UUID·사유 코드·원문 본문으로 입력을 비교하며, 사용자 신고는 유형·대상 계정·선택 근거 게시글·사유 코드·원문 본문으로 비교한다. 성공 응답은 접수증 본문을 반환한다.
- 완료된 동일 요청은 대상 탈퇴·글 삭제·조회 장애 이후에도 Member·Board 재조회 없이 최초 201과 같은 접수증을 반환한다. 미저장 요청을 같은 키로 재시도하면 대상 상태를 다시 확인한다. 사용자 신고는 대상 유형 `CAREGIVER`, 상태 `RECEIVED`로 저장한다. `context_post_uuid`는 근거 글을 생략하면 NULL이다. 신고·활성 사유 연결·멱등 결과는 한 트랜잭션으로 저장한다. 신규 접수와 재전송 모두 outbox 적재와 Kafka 발행은 없다.

## 댓글·대댓글 신고 (#38)

- `POST /api/reports`의 `targetType=COMMENT`는 `targetId`로 댓글 또는 대댓글 UUID를 받는다. 값이 있는 `postUuid`와 `contextPostId`는 400이다. Comment의 `GET /api/comments/{commentUuid}`에서 실제 작성자와 원글을 확인한다. 자기 댓글·대댓글 신고는 400이다. 살아 있는 대댓글은 부모가 삭제되어도 Comment에서 조회 가능하다.
- Comment의 기본 내부 주소는 팀 Compose의 서비스 이름과 포트를 사용한 `http://comment-service:8080`이다. 원글 접근은 Board 조회 계약을 따른다. 댓글·원글이 없거나 조회에서 접근 불가가 확인되면 404, 조회 장애나 해석할 수 없는 응답은 503이다. 완료된 동일 요청은 Comment·Board 재조회 없이 같은 접수증을 반환한다.
- `report.target_uuid`는 댓글 UUID, `context_post_uuid`는 서버에서 확인한 원글 UUID다. 신고자·댓글 UUID 유일 키로 동시 중복을 막는다. [댓글 신고 SQL 검토안](sql/comment-report-upgrade.sql)은 #31 스키마 적용을 전제로 하며, 기존 댓글 행의 원글 맥락 누락이나 중복은 담당자가 먼저 확인한다. 신규 접수·재전송의 Kafka 발행과 Outbox 적재는 0건이다.
- `GET /api/reports/me`의 혼합 목록은 신고 행의 `targetType`으로 유형을 구분한다. `COMMENT` 항목의 `postUuid`에는 저장한 원글 UUID가 들어간다. 내역은 원본 서비스를 조회하지 않는다. 댓글·게시글·계정의 보존·삭제·숨김과 조치 정책은 각 소유 서비스가 결정한다. 명시적 삭제 표시는 별도 계약 범위다.

## 원본 ERD가 보장하는 제약

팀 DB는 검증된 `reporter_uuid`를 필수로 유지하며, 서버에서 유형을 확인할 수 없으면 `reporter_type`에 NULL을 저장한다. 값이 있으면 기존 CHECK의 `CAREGIVER`·`VETERINARIAN`만 허용한다. [게시글 신고 스키마 준비](../README.md#mysql-준비와-검증)

| V1·팀 원본 제약 | 3단계 구현과 후속 범위 |
| --- | --- |
| `svc_moderation.report`는 숫자 PK, 외부 `uuid` UNIQUE, 신고자·대상 유형/ID·상태·본문/접수시각 필수, 운영자·메모·검토시각 nullable이다. 본문은 `VARCHAR(2000)`이다. 대상·신고자·검토자에 서비스 간 FK가 없다. | 게시글 조회에는 Board의 `data.postUuid`와 `data.author.memberUuid`를 사용한다. V1의 새 사용자 신고는 활성 Member 대상을 내부 `target_type=CAREGIVER`로 저장하며 선택 근거 게시글은 `context_post_uuid`에 저장한다. 공개 유형은 `MEMBER`다. |
| `report_reason`에는 UUID와 `(target_type, code)`의 UNIQUE가 있다. `report_reason_pick`의 FK 2개와 `(report_id, report_reason_id)` UNIQUE는 존재와 동일 조합만 보장한다. | 게시글 신고용 팀 스키마에는 `report_id` 유일 키가 적용된다. #31 SQL 검토안은 기존 사유의 이름과 활성 상태를 보존하고 없는 공통 `MEMBER` 코드만 채운다. |
| `report`의 대상·신고자 인덱스는 일반 인덱스다. 중복 유일 키, 맥락 게시글, 멱등 결과는 원본에 없다. | 기존 POST 유일 키를 유지하고 신고자·대상 회원·근거 게시글의 유일 키를 추가한다. 근거 게시글이 없는 신고는 빈 키 값으로 정규화해 동시 중복을 막는다. 신고·사유 선택·성공 키는 같은 트랜잭션에서 커밋한다. |
| `vet_query.q_report`는 `report_uuid` PK, 상태·대상 유형·접수일 큐 인덱스와 신고자/대상 인덱스가 있다. `reason_codes`는 표시용이며 신고자 UUID/type을 포함한다. `outbox`는 `event_id` UNIQUE와 미발행 조회 인덱스를 제공한다. | `q_report`에는 본문·사유 이름·맥락·삭제 판정이 없다. 3단계 본인 내역은 원본 저장소를 읽는다. 운영 큐 사용 시 권한·동기화·지연을 합의한다. 완료 이벤트의 생성·발행·재처리·소비자 중복 처리는 별도 계약으로 정한다. |

[원본 ERD](https://github.com/louie-kury/louie-kury-document/blob/42d8fb94c67118ed35310282eebbad84cef6539a/docs/erd/svc_moderation.md) · [신고 조회 모델](https://github.com/louie-kury/louie-kury-document/blob/42d8fb94c67118ed35310282eebbad84cef6539a/docs/erd/vet_query.md#vet_queryq_report)

팀 개발 SQL의 `USE svc_moderation` 절에서 실제 CHECK를 확인한다. 신고자 유형은 `CAREGIVER`·`VETERINARIAN`, 대상 유형은 두 회원 유형과 `POST`·`COMMENT`다. 신고 사유 테이블에는 공통 `MEMBER` 사유를 저장한다. 상태 CHECK는 위 API의 세 값과 일치한다. #31의 SQL은 팀 검토 후보이며 배포 DB 적용은 검증되지 않았다. `dev` 머지 전에 신규 키와 사유가 대상 DB에 반영됐고 기존 신고와 사유 연결이 보존됐는지 확인한다. [사용자 신고 SQL 검토안](sql/member-report-upgrade.sql)

## 공통 API·ERD 변경 후보

각 행은 팀 합의 대기 상태다. 원본 절·현재 계약과 제안의 차이를 검증하고 팀 합의 후 공통 문서 저장소의 별도 PR로 반영한다. 해당 PR과 합의 결과를 이 문서에 연결한다.

| 원본 절과 현재 계약 | 제안 | 영향 서비스와 검증 |
| --- | --- | --- |
| 신고 ERD `report`·`report_reason_pick`, 커뮤니티 API §처리 규칙. 단일 사유·업무 중복·회원 신고 맥락 보존은 원본 제약에 없다. 회원 신고 대상 유형의 API·DB 표현이 다르다. | 기존 게시글 호환 필드와 사용자 신고의 선택 `postUuid`, 공통 사유, 중복 키를 공통 계약에 반영한다. | Moderation·DB·조회 모델·Frontend에서 기존 데이터, 동시 중복, 맥락별 접수와 상태 표시를 검증한다. |
| 공통 API §생성 재시도와 부분 실패, 신고 POST. 접수증과 키 충돌 응답이 제안돼 있다. | 게시글 신고의 24시간 재전송 기한을 공통 문서에 반영하고, 현재 구현의 키 경합·입력 비교·201 응답을 프론트와 공통 계약에 맞춘다. | Moderation·Gateway·Frontend에서 같은 키의 응답 유실 후 재전송, 다른 입력 충돌, 별도 키 중복을 검증한다. |
| 커뮤니티 API §처리 규칙. 실제 게시글 접근·작성자·삭제 확인 및 댓글 조회·권한 전달 계약을 정해야 한다. | 대상 소유 서비스의 조회 범위와 장애 처리, 신고자 유형·운영 권한의 신뢰 가능한 출처를 합의한다. | Moderation·Board·댓글 소유 서비스·Auth·Gateway에서 자기 신고, 불일치 맥락, 삭제·숨김·부재·연동 장애를 검증한다. |
| 커뮤니티 API §처리 규칙, `vet_query.q_report`, 알림 API §생성·조회·읽음 처리. 운영 결과·완료 알림 전달과 큐 동기화 구조가 미정이다. | 운영자 API·인가, 숨김 동기화, 완료 이벤트와 재처리의 역할을 정한다. | Moderation·Board·Media·Notification·Frontend에서 숨김 콘텐츠 접근, 이벤트 재전달, 신고자만 수신, 메모 비노출을 검증한다. [알림 명세](https://github.com/louie-kury/louie-kury-document/blob/592a24227817075f0682b953630a97c21279b76c/docs/api/notifications.md) |
