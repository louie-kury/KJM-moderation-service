# KJM-moderation-service

커뮤니티의 게시글·댓글·게시글 작성자에 대한 신고를 접수하고, 신고자가 자신의 처리 상태를 확인할 수 있도록 하는 서비스입니다. 실행 서비스 ID는 `moderation-service`입니다.

로컬 구현은 게시글 신고 사유 조회, 신고 접수, 본인 내역 조회를 제공합니다. 댓글·대댓글·게시글 작성자 신고와 운영 처리는 후속 단계입니다. [기능 이슈 #7](https://github.com/louie-kury/KJM-moderation-service/issues/7)

| 문서 | 확인할 내용 |
| --- | --- |
| [작업 규칙](AGENTS.md) | 승인 순서, 공통 기준, 참고할 서비스 코드와 인계 경로 |
| [개발 순서와 검증](docs/WORKFLOW.md) | PR별 사용자 결과, 개발 서버의 Eureka·공용 Swagger 확인, FE·BE 분담 및 테스트 방법 |
| [COM-02 신고 정책과 데이터](docs/moderation.md) | 신고 대상·사유·중복·공개 범위, API 초안, 원본 ERD와 보완할 제약 |

## 게시글 신고 API

| 메서드·서비스 경로 | 동작 |
| --- | --- |
| `GET /api/report-reasons?targetType=POST` | 활성 게시글 사유 코드와 이름을 반환합니다. |
| `POST /api/reports` | `Idempotency-Key`와 JSON의 `targetType=POST`, 게시글 UUID인 `targetId`, `reasonCode`, `content`가 필요합니다. 성공은 201이며 `data.reportId`와 UTC `data.receivedAt`을 반환합니다. |
| `GET /api/reports/me?page=0&size=10` | 인증된 계정의 목록·전체 건수만 반환합니다. 상태와 `targetType=POST`로 필터링할 수 있습니다. |

응답을 잃으면 같은 키·입력으로 재전송합니다. 최초 접수 시각부터 24시간 미만에만 기존 접수증을 반환합니다. 정확한 만료 시각부터는 본인 내역에서 확인하며, 같은 계정의 같은 글은 키를 바꿔도 409입니다.

팀 공용 Swagger UI에서 호출할 때는 **Authorize**에 Auth의 액세스 토큰을 입력합니다. Gateway가 외부 Bearer를 검증하고 내부 신원 헤더를 만들어 전달합니다. 외부 요청 경로는 `/moderation-service/api/…`이며 OpenAPI의 `paths`는 서비스 경로 `/api/…`를 사용합니다. 신고 문서의 상대 서버는 `/moderation-service`이고 Gateway 문서 프록시도 같은 값으로 설정합니다. 요청을 신고 앱 호스트로 직접 보내면 외부 Bearer만으로는 인증되지 않습니다. 조사한 Gateway dev에서는 신고 업무 라우트가 주석 상태여서 실제 개발 서버 호출은 미검증입니다. [Gateway 문서 프록시](https://github.com/louie-kury/gateway/blob/dcd288c5/src/main/java/com/example/gateway/config/ServiceApiDocsProxyController.java#L52-L56)

신고 앱은 Gateway가 전달한 `X-Account-Id`와 `X-Internal-Token`을 세 경로 모두에서 검증합니다. `MODERATION_INTERNAL_TOKEN_SECRET`에는 서비스용 Gateway 원문 키(UTF-8 32바이트 이상)를 비밀 관리 경로로 공급합니다. 신고 서비스의 내부 검증 키 미설정은 503, 잘못된 내부 신원은 401이며 둘 다 `{code,message}`입니다. Gateway 자체는 잘못된 외부 Bearer에 401 JSON을, 인증 의존 서비스의 장애 등에는 본문 없는 503을 반환할 수 있습니다. Board 주소는 `moderation.board.base-url`이며 기본값은 `http://board-service:8080`입니다. [Gateway 인증 필터](https://github.com/louie-kury/gateway/blob/dcd288c5/src/main/java/com/example/gateway/adapter/in/web/AccessIdentityGatewayFilter.java) · [신고 오류 계약](docs/moderation.md)

## 저장·조회와 Board 응답

팀 규칙에 따라 기본 저장·조회는 Spring Data JPA를 사용합니다. 엔티티에는 실제 테이블의 키와 관계를 매핑합니다. 내 신고 목록은 Querydsl로 신고·선택 사유를 조인하고 상태로 필터링합니다. 접수일 내림차순, 같은 시각이면 신고 UUID 내림차순으로 페이지를 나눕니다. 목록과 전체 건수가 같은 신고자·필터 조건을 사용하고, 잘못된 필드명이나 타입은 컴파일할 때 확인할 수 있습니다.

Flyway가 DB 스키마와 중복 방지용 고유 키를 관리하고 Hibernate는 매핑을 검증합니다. 테스트는 독립 SQL로 행·정렬·전체 건수를 조회해 API 결과와 비교합니다. [저장 방식 결정](docs/adr/post-report-persistence.md)

Board 응답에서 읽는 값은 요청한 게시글 ID와 작성자 ID입니다. 응답·게시글·작성자 DTO 각각에 `@JsonIgnoreProperties(ignoreUnknown = true)`를 적용해 Board가 다른 필드를 추가해도 읽을 수 있습니다. 게시글 ID가 요청 UUID와 다르거나 필수 작성자 UUID가 없거나 잘못되면 조회 실패로 처리합니다. [Board 응답 매핑](src/main/java/com/louiekury/moderation/report/adapter/out/http/BoardPostLookup.java)

## 새 클론에서 빌드하고 실행하기

JDK 17과 Gradle Wrapper 9.9.2를 사용합니다. 빌드에는 Spring Boot 4.1.2, Spring Cloud BOM 2025.1.4, springdoc 3.2.1을 지정했습니다. 실행 JAR는 `build/libs/moderation-service.jar`입니다. [빌드 설정](build.gradle) · [Wrapper 버전과 체크섬](gradle/wrapper/gradle-wrapper.properties)

1. 빈 격리 MySQL에서는 아래 SQL로 데이터베이스를 만듭니다. 팀 원본과 같은 문자 집합·정렬 규칙을 지정하면 V1이 만드는 테이블에도 같은 기본값이 적용됩니다.

   ```sql
   CREATE DATABASE svc_moderation CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
   ```

   앱을 처음 실행할 계정에는 이 DB의 Flyway 이력 테이블과 V1의 테이블·키·FK를 만들고 이력을 기록할 권한, V2~V6의 테이블 변경·생성, 임시 테이블 생성, 시드 삽입 권한이 필요합니다. 이미 팀 SQL로 초기화한 격리 복제본은 [기존 DB 확인 절차](#mysql과-flyway-확인)를 따릅니다.
2. 현재 셸에 `MYSQL_URL`(DB명까지 포함한 JDBC URL), `MYSQL_USERNAME`, `MYSQL_PASSWORD`를 설정합니다. URL 예시는 `jdbc:mysql://127.0.0.1:3306/svc_moderation`입니다. 비밀번호는 로컬 비밀 관리 도구 등으로 환경에 주입합니다.
3. 저장소 루트에서 아래 명령을 실행합니다. 로컬 단독 기동에서는 Eureka를 끄고 `local` 프로필로 Swagger UI를 엽니다.

**PowerShell**

```powershell
.\gradlew.bat --version
.\gradlew.bat clean test bootJar
$env:EUREKA_CLIENT_ENABLED = 'false'
$env:SPRING_PROFILES_ACTIVE = 'local'
.\gradlew.bat bootRun
```

**Linux 또는 macOS**

```sh
./gradlew --version
./gradlew clean test bootJar
EUREKA_CLIENT_ENABLED=false SPRING_PROFILES_ACTIVE=local ./gradlew bootRun
```

다른 터미널에서 `GET http://localhost:8080/actuator/health`가 HTTP 200과 `status=UP`을 반환하는지 확인합니다. `GET http://localhost:8080/api/docs`에서 `openapi`와 `info.title=Moderation Service API`를 확인하고 브라우저에서 `http://localhost:8080/swagger-ui/index.html`을 엽니다. HTTP 포트를 변경할 때는 `SERVER_PORT`와 확인 URL을 함께 바꿉니다. 실제 MySQL을 포함한 검증은 아래 테스트용 Docker 절차를 따릅니다. [앱 설정](src/main/resources/application.yaml) · [OpenAPI 제목 설정](src/main/java/com/louiekury/moderation/config/OpenApiConfiguration.java)

| 프로필 | 내부 OpenAPI JSON | 서비스 자체 Swagger UI |
| --- | --- | --- |
| 기본(팀 Compose) | `/api/docs` | 비활성 |
| `local`, `dev` | `/api/docs` | 활성 |
| `prod`(다른 프로필과 함께 설정한 경우 포함) | 비활성 | 비활성 |

## MySQL과 Flyway 확인

**빈 DB.** 앱이 V1~V6을 순서대로 적용합니다. V1은 기본 스키마, V2는 신고자 유형 NULL 허용, V3·V4는 게시글 중복과 사유 선택 제약, V5는 멱등 결과 저장, V6는 누락된 POST 사유 시드입니다. `SELECT version, type, success FROM flyway_schema_history ORDER BY installed_rank;`로 성공 이력을 확인하고 다시 기동해 추가 적용 건수가 0인지 확인합니다. [마이그레이션 SQL](src/main/resources/db/migration)

**팀 SQL로 초기화한 격리 복제본.** 자동 baseline은 꺼져 있습니다. 기존 이력이 없으면 먼저 연결 대상을 확인하고, 네 테이블 각각의 `SHOW CREATE TABLE` 결과를 비교용 빈 DB에 V1까지만 적용한 결과와 대조합니다. 이때 `report.reporter_type`은 `NOT NULL`입니다. 열·타입·NULL·기본값, PK·유일 키·일반 인덱스, FK와 CHECK까지 확인합니다. 시드는 팀 원본 `../deploy/mysql/init/03_seed.sql`의 신고 스키마 부분과 대조하고, 비교용 행 수·키를 기록합니다. 테이블·제약이 다르면 차이를 기록하고 중단합니다.

비교를 통과한 **전용 복제본에만** Flyway CLI의 `baseline`을 한 번 명시적으로 실행합니다. MySQL 지원 CLI를 준비하고 `FLYWAY_URL`·`FLYWAY_USER`·`FLYWAY_PASSWORD`를 복제본의 JDBC URL과 마이그레이션 계정으로 공급합니다. 실행 직전 URL·스키마를 재확인합니다.

```sh
flyway -baselineVersion=1 baseline
```

앱을 기동해 V2~V6을 적용합니다. 버전 1의 `BASELINE`과 버전 2~6의 성공한 `SQL` 이력을 확인하고, Flyway `validate`와 재기동으로 재적용 0건을 확인합니다. 기존 신고·선택과 사유 이름·활성 상태를 대조합니다. V3은 사유가 0개 또는 여러 개인 기존 신고가 있으면 중단합니다. 이미 이력이 있는 DB는 이력을 먼저 검토합니다. 팀 `../deploy/mysql/init/04_grants.sql`의 DML 권한만으로는 이 마이그레이션을 실행할 수 없어 개발 DB에 적용할 권한과 경로를 별도로 확인해야 합니다.

**팀 개발 DB 최초 적용.** `svc_moderation`에 기존 테이블이 있고 Flyway 이력이 없다는 오류로 서비스가 중단되면, 다음 순서로 전환합니다.

1. 배포 서비스가 연결하는 MySQL 서버와 스키마를 확인합니다. DB 담당자와 적용 시점 및 이력 테이블 생성과 V2~V6 적용 권한이 있는 계정을 확인합니다. 기존 이력이 보이면 `flyway info`로 확인한 버전을 기준으로 후속 적용 범위를 판단합니다.
2. 팀 DB를 백업해 격리 DB로 복원합니다. 위 절차대로 V1 테이블 정의와 기존 시드를 대조합니다. 복제본의 스키마를 기본 스키마로 선택하고 아래 조회를 실행해 두 건수가 모두 `0`인지 확인합니다. 구조가 다르거나 건수가 `0`보다 크면 적용을 멈추고 차이를 확인합니다.

```sql
SELECT COUNT(*) AS reports_with_invalid_reason_count
FROM (
    SELECT r.id
    FROM report r
    LEFT JOIN report_reason_pick p ON p.report_id = r.id
    GROUP BY r.id
    HAVING COUNT(p.id) <> 1
) AS invalid_reasons;

SELECT COUNT(*) AS duplicate_post_report_groups
FROM (
    SELECT reporter_uuid, target_uuid
    FROM report
    WHERE target_type = 'POST'
    GROUP BY reporter_uuid, target_uuid
    HAVING COUNT(*) > 1
) AS duplicate_reports;
```

3. 배포 이미지와 같은 V1~V6 SQL이 들어 있는 디렉터리를 `FLYWAY_LOCATIONS`에 `filesystem:` 경로로 지정합니다. 복제본 JDBC URL과 마이그레이션 계정을 `FLYWAY_URL`·`FLYWAY_USER`·`FLYWAY_PASSWORD`에 설정하고, `flyway info`에서 대상 DB와 버전을 확인합니다. 이력이 없는 V1 상태에서 아래 명령을 순서대로 실행합니다. 각 명령이 성공하면 다음 명령을 실행합니다.

```sh
flyway -baselineVersion=1 baseline
flyway -target=6 migrate
flyway validate
```

4. 복제본의 기존 신고·선택과 사유 데이터가 보존됐는지 확인합니다. 복제본 검증이 통과하면 합의한 시점에 팀 DB의 연결 대상·이력·사전 조회 결과를 다시 확인하고 같은 명령을 실행합니다. 이력에서 V1 `BASELINE`과 V2~V6 `SQL`의 성공 및 `flyway validate` 결과를 기록합니다. 적용 오류가 나면 이력과 오류를 확인한 뒤 재시도 여부를 결정합니다.
5. 적용 결과를 배포 담당자에게 전달합니다. 담당자는 기존 서비스를 재기동하고 시작 로그, `/actuator/health`의 HTTP 200 및 `UP`, 아래 개발 서버 검증 결과를 확인합니다. [개발 서버 검증](#이미지와-개발-서버-검증)

**로컬 Docker MySQL을 포함한 테스트(PowerShell 7).** 테스트 전용 인스턴스의 `127.0.0.1` 공개 포트와 `root` 비밀번호를 입력합니다. 각 테스트는 고유한 임시 스키마를 생성하고 끝나면 삭제합니다.

```powershell
$env:MODERATION_TEST_MYSQL_PORT = Read-Host '테스트 전용 MySQL 포트'
$env:MODERATION_TEST_MYSQL_PASSWORD = Read-Host '테스트 전용 MySQL root 비밀번호' -MaskInput
.\gradlew.bat clean test bootJar
```

**Docker MySQL 없이 실행할 때**는 다음 명령을 사용합니다. MySQL 마이그레이션·접수·앱 HTTP 통합 테스트는 건너뜁니다.

```powershell
Remove-Item Env:MODERATION_TEST_MYSQL_PORT, Env:MODERATION_TEST_MYSQL_PASSWORD -ErrorAction SilentlyContinue
.\gradlew.bat clean test bootJar
```

## 이미지와 개발 서버 검증

`bootJar` 후 저장소 루트에서 `docker build -t moderation-service:local .`을 실행합니다. 격리 DB에 접근 가능한 네트워크에서 로컬 태그로 실행하고 위의 health와 OpenAPI 제목을 다시 확인합니다. Dockerfile은 비루트 사용자로 컨테이너 내부 8080 포트를 사용합니다. [Dockerfile](Dockerfile)

팀 Compose 원본과 실행 중인 팀 컨테이너는 읽기 전용입니다. 기존 이미지 참조는 `benefried/moderation:latest`, 네트워크는 `louiekury-network`입니다. 서비스는 팀이 제공하는 `MYSQL_*`, `EUREKA_SERVER_URL`, `EUREKA_INSTANCE_HOSTNAME`을 읽습니다. 프로필과 호스트 포트 게시가 없는 팀 기본 환경에서 Gateway는 등록된 서비스의 내부 문서를 읽습니다.

조사한 Gateway `dev@dcd288c5`의 신고 업무 라우트는 주석 상태이며 팀 Compose의 신고 블록에는 내부 토큰 검증 키가 없습니다. 실제 Auth·Gateway·Board, 개발 DB와 프론트 화면 연동은 미검증입니다. 팀 절차로 배포되면 배포 커밋·이미지 식별자·시각과 다음 세 결과를 기록합니다.

1. 개발 Eureka에서 `GET /eureka/apps/MODERATION-SERVICE`를 조회해 해당 인스턴스 상태가 `UP`, 등록 호스트가 `moderation-service`인지 확인합니다.
2. 같은 배포에서 Gateway의 `GET /moderation-service/api/docs`가 HTTP 200과 제목 `Moderation Service API`인 OpenAPI 문서를 반환하는지 확인합니다.
3. 팀 공용 Swagger UI의 서비스 목록에서 `moderation-service`를 선택해 같은 문서가 열리는지 확인합니다. [배포 후 검증 기준](docs/WORKFLOW.md)
