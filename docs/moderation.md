# COM-02 신고 정책과 데이터 모델

이 문서는 구현 전 기준이다. PRD의 확정 정책은 제품 동작을, API 초안은 제안된 HTTP 표현을 설명한다. D08은 입력·정렬·조치 등 남은 정책을, D18은 저장소 필드·키·조회 구조를 추적한다. Q16은 신고 흐름과 신고자 보호를, Q06은 타인 자원에 대한 접근 통제를 검증하는 기준이다. [PRD §6.7·6.10·8·12·14](https://github.com/louie-kury/louie-kury-document/blob/592a24227817075f0682b953630a97c21279b76c/docs/prd.md#67-커뮤니티--com)

## 제품 정책

- 로그인한 사용자는 게시글에서 글이나 작성자를, 댓글 메뉴에서 댓글·대댓글을 신고한다. 사유 하나와 최대 2,000자의 상세 내용이 필수다. 초기 사유는 욕설·비방, 음란물, 광고·도배, 개인정보 노출, 기타다. 중지된 사유는 신규 선택에서 숨기고 기존 내역에 보존한다.
- 본인의 글·댓글·계정 신고를 거부한다. 같은 신고자가 같은 글·댓글에 제출할 수 있는 신고는 한 건이다. 회원 신고는 신고자·대상 회원·관련 게시글 조합당 한 건이다. 접수된 신고는 신고자가 수정·취소할 수 없다.
- 대상자 및 공개 프로필·댓글에 신고자 정보를 노출하지 않는다. 신고자는 본인이 제출한 대상·사유·내용·접수일·처리 상태를 본다. 운영자는 접수 → 검토 중 → 처리 완료를 관리하고 조치 여부와 선택 메모를 기록한다. 신고자에게는 검토 완료만 알리고, 조치 결과·메모·운영자 ID는 본인 내역과 알림에서 제외한다.
- 대상이 삭제돼도 신고 내역은 유지한다. 운영자는 현재 저장된 콘텐츠로 검토하며 소프트 삭제된 본문은 운영자만 볼 수 있다. 접수 당시 콘텐츠 사본은 저장하지 않는다. 접수 자체로 숨기지 않으며 운영자가 숨김을 적용하면 일반 사용자의 직접 URL·댓글·첨부 접근도 차단한다.

## API 초안

세 API 모두 인증이 필요하다. 아래는 컨트롤러 경로이며 Gateway에서는 앞에 `/moderation-service`가 붙는다. 요청의 신고자는 검증한 인증 주체에서 얻는다. [API 공통 계약](https://github.com/louie-kury/louie-kury-document/blob/592a24227817075f0682b953630a97c21279b76c/docs/api/README.md#공통-계약) · [신고 사유 조회와 접수 API](https://github.com/louie-kury/louie-kury-document/blob/592a24227817075f0682b953630a97c21279b76c/docs/api/community.md#L518-L575)

| API | 입력과 성공 결과 | 주요 실패 |
| --- | --- | --- |
| `GET /api/report-reasons` | 대상 유형별 활성 사유 코드·이름을 200으로 반환한다. | 400 `INVALID_TARGET_TYPE` |
| `POST /api/reports` | `targetType`, `targetId`, `reasonCode`, `content`와 회원 신고의 `contextPostId`를 받는다. 201 응답에는 `reportId`, `receivedAt`을 담는다. | 400 `INVALID_REPORT_REASON`·`SELF_REPORT_NOT_ALLOWED`, 404 `NOT_FOUND`, 409 `REPORT_ALREADY_EXISTS` |
| `GET /api/reports/me` | 본인의 이력 페이지를 200으로 반환한다. 기본 10개·최대 50개이며 상태·유형 필터를 함께 쓸 수 있다. | 잘못된 필터는 400 `VALIDATION_ERROR` |

- 신고 상태는 API 응답·목록 필터와 DB에서 접수 `RECEIVED`, 검토 중 `IN_PROGRESS`, 처리 완료 `COMPLETED`를 사용한다. 예를 들어 `GET /api/reports/me?status=IN_PROGRESS`는 검토 중인 신고를 조회한다. [본인 신고 내역 요청·응답 예시](https://github.com/louie-kury/louie-kury-document/blob/592a24227817075f0682b953630a97c21279b76c/docs/api/community.md#L577-L614) · [공통 문서 PR #52](https://github.com/louie-kury/louie-kury-document/pull/52)
- 제안 코드는 대상 `POST`·`COMMENT`·`MEMBER`, 사유 `ABUSE`·`SEXUAL_CONTENT`·`SPAM`·`PERSONAL_INFORMATION`·`OTHER`다. 대댓글은 `COMMENT`로 처리한다. 사유는 활성 상태·대상 유형과 일치해야 한다. 공백만 있는 본문은 거부하고, 길이 측정 단위와 앞뒤 공백 보관은 D08에서 정한다.
- 회원 신고에서는 신고자가 접근할 수 있는 `contextPostId`의 실제 작성자와 `targetId` 일치를 확인한다. 회원 내역에는 관련 게시글 ID를 반환하고 글·댓글 신고 내역의 해당 필드는 null이다. `targetDeleted`는 삭제를 확인한 경우만 true다. 숨김·권한 부족·외부 장애는 현재 접근 조건에 따라 처리한다. 정렬 초안은 접수일 내림차순, 같은 시각이면 `reportId` 내림차순이다.
- 같은 사용자·메서드·경로에서 같은 `Idempotency-Key`와 같은 입력을 다시 보내면 기존 접수 결과를 돌려준다. 같은 키의 다른 입력은 409 `IDEMPOTENCY_CONFLICT`, 다른 키로 같은 신고 조합을 제출하면 409 `REPORT_ALREADY_EXISTS`다. 동일 키의 진행 중 응답, 키 보관 기간·필수 여부, 본문 비교 기준과 201 `Location` 적용은 합의가 필요하다.

## 원본 ERD가 보장하는 제약

| 원본 제약 | 구현 전 보완할 항목 |
| --- | --- |
| `svc_moderation.report`는 숫자 PK, 외부 `uuid` UNIQUE, 신고자·대상 유형/ID·상태·본문/접수시각 필수, 운영자·메모·검토시각 nullable이다. 본문은 `VARCHAR(2000)`이다. 대상·신고자·검토자에 서비스 간 FK가 없다. | 자기 신고·대상/작성자/접근 가능 여부를 인증 주체와 소유 서비스 정보로 확인한다. 공백·길이 단위와 `contextPostId` 저장을 설계한다. 운영 결과를 기록할 구조와 각 상태로 전이할 조건을 정한다. |
| `report_reason`에는 UUID와 `(target_type, code)`의 UNIQUE가 있다. `report_reason_pick`의 FK 2개와 `(report_id, report_reason_id)` UNIQUE는 존재와 동일 조합만 보장한다. | 원본은 신고당 0개 또는 여러 사유를 허용한다. DB의 단일 관계와 쓰기 트랜잭션으로 정확히 하나를 보장할 구조를 비교한다. 활성 여부·대상 유형을 확인하고 과거 사유 표시를 보존한다. |
| `report`의 대상·신고자 인덱스는 일반 인덱스다. 중복 유일 키, 맥락 게시글, 멱등 결과는 원본에 없다. | 유형별 업무 유일성을 DB에서 보장한다. nullable `contextPostId`를 동일한 UNIQUE에 그대로 넣으면 MySQL에서 게시글·댓글 중복이 허용될 수 있다. 연동 확인은 쓰기 트랜잭션 밖에서 하고, 접수·사유·재시도 결과를 원자적으로 커밋하는 방안을 제안한다. 충돌 제약별 오류 변환과 응답 유실 후 재시도를 검증한다. |
| `vet_query.q_report`는 `report_uuid` PK, 상태·대상 유형·접수일 큐 인덱스와 신고자/대상 인덱스가 있다. `reason_codes`는 표시용이며 신고자 UUID/type을 포함한다. `outbox`는 `event_id` UNIQUE와 미발행 조회 인덱스를 제공한다. | `q_report`에는 본문·사유 이름·맥락·삭제 판정이 없다. 본인 내역의 초기 구현은 원본 저장소를 읽는 안을 제안한다. 운영 큐 사용 시 권한·동기화·지연을 합의한다. 완료 이벤트의 생성·발행·재처리·소비자 중복 처리는 별도 계약으로 정한다. |

[원본 ERD](https://github.com/louie-kury/louie-kury-document/blob/42d8fb94c67118ed35310282eebbad84cef6539a/docs/erd/svc_moderation.md) · [신고 조회 모델](https://github.com/louie-kury/louie-kury-document/blob/42d8fb94c67118ed35310282eebbad84cef6539a/docs/erd/vet_query.md#vet_queryq_report)

팀 개발 SQL을 대조할 때는 `deploy/mysql/init/01_write.sql`의 `USE svc_moderation` 절을 읽는다. 해당 파일에는 ERD 표에 생략된 CHECK가 있다. 신고자 유형은 `CAREGIVER`·`VETERINARIAN`, 대상 유형은 두 회원 유형과 `POST`·`COMMENT`다. 공개 API 초안의 `MEMBER`와 DB의 두 회원 유형을 어떻게 대응시킬지는 미정이다. DB의 상태 CHECK는 위 API 상태 세 값과 일치한다. `03_seed.sql`의 사유 두 건은 POST 샘플이며 `02_read.sql`의 신고 큐 컬럼과 인덱스는 조회 ERD와 일치한다. 기존 개발 DB에 실제 적용된 스키마·권한·데이터는 기동 단계에서 확인한다.

## 공통 API·ERD 변경 후보

각 행은 팀 합의 대기 상태다. 원본 절·현재 계약과 제안의 차이를 검증하고 팀 합의 후 공통 문서 저장소의 별도 PR로 반영한다. 해당 PR과 합의 결과를 이 문서에 연결한다.

| 원본 절과 현재 계약 | 제안 | 영향 서비스와 검증 |
| --- | --- | --- |
| 신고 ERD `report`·`report_reason_pick`, 커뮤니티 API §처리 규칙. 단일 사유·업무 중복·회원 신고 맥락 보존은 원본 제약에 없다. 회원 신고 대상 유형의 API·DB 표현이 다르다. | 단일 사유·유형별 중복 키·맥락·운영 결과·재시도 결과 저장을 설계하고, 회원 신고 대상 유형의 매핑과 마이그레이션 범위를 정한다. | Moderation·DB·조회 모델·Frontend에서 기존 데이터, 동시 중복, 맥락별 접수와 상태 표시를 검증한다. |
| 공통 API §생성 재시도와 부분 실패, 신고 POST. 접수증과 키 충돌 응답이 제안돼 있다. | 진행 중 응답·만료·입력 비교·201 헤더를 합의한다. | Moderation·Gateway·Frontend에서 같은 키의 응답 유실 후 재전송, 다른 입력 충돌, 별도 키 중복을 검증한다. |
| 커뮤니티 API §처리 규칙. 실제 게시글 접근·작성자·삭제 확인 및 댓글 조회·권한 전달 계약을 정해야 한다. | 대상 소유 서비스의 조회 범위와 장애 처리, 신고자 유형·운영 권한의 신뢰 가능한 출처를 합의한다. | Moderation·Board·댓글 소유 서비스·Auth·Gateway에서 자기 신고, 불일치 맥락, 삭제·숨김·부재·연동 장애를 검증한다. |
| 커뮤니티 API §처리 규칙, `vet_query.q_report`, 알림 API §생성·조회·읽음 처리. 운영 결과·완료 알림 전달과 큐 동기화 구조가 미정이다. | 운영자 API·인가, 숨김 동기화, 완료 이벤트와 재처리의 역할을 정한다. | Moderation·Board·Media·Notification·Frontend에서 숨김 콘텐츠 접근, 이벤트 재전달, 신고자만 수신, 메모 비노출을 검증한다. [알림 명세](https://github.com/louie-kury/louie-kury-document/blob/592a24227817075f0682b953630a97c21279b76c/docs/api/notifications.md) |
