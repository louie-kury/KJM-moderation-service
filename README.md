# KJM-moderation-service

커뮤니티의 게시글·댓글·게시글 작성자에 대한 신고를 접수하고, 신고자가 자신의 처리 상태를 확인할 수 있도록 하는 서비스입니다. 실행 서비스 ID는 `moderation-service`입니다.

현재 구현 범위는 MySQL·Flyway 기동, health, Eureka 등록과 OpenAPI 문서 제공입니다. 게시글 신고 접수와 본인 내역은 다음 개발 단계입니다. [기동 이슈 #3](https://github.com/louie-kury/KJM-moderation-service/issues/3)

| 문서 | 확인할 내용 |
| --- | --- |
| [작업 규칙](AGENTS.md) | 승인 순서, 공통 기준, 참고할 서비스 코드와 인계 경로 |
| [개발 순서와 검증](docs/WORKFLOW.md) | PR별 사용자 결과, 개발 서버의 Eureka·공용 Swagger 확인, FE·BE 분담 및 테스트 방법 |
| [COM-02 신고 정책과 데이터](docs/moderation.md) | 신고 대상·사유·중복·공개 범위, API 초안, 원본 ERD와 보완할 제약 |

## 새 클론에서 빌드하고 실행하기

JDK 17과 Gradle Wrapper 9.9.2를 사용합니다. 빌드에는 Spring Boot 4.1.2, Spring Cloud BOM 2025.1.4, springdoc 3.2.1을 지정했습니다. 실행 JAR는 `build/libs/moderation-service.jar`입니다. [빌드 설정](build.gradle) · [Wrapper 버전과 체크섬](gradle/wrapper/gradle-wrapper.properties)

1. 빈 격리 MySQL에서는 아래 SQL로 데이터베이스를 만듭니다. 팀 원본과 같은 문자 집합·정렬 규칙을 지정하면 V1이 만드는 테이블에도 같은 기본값이 적용됩니다.

   ```sql
   CREATE DATABASE svc_moderation CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
   ```

   앱을 처음 실행할 계정에는 이 DB의 Flyway 이력 테이블과 V1의 테이블·키·FK를 만들고 이력을 기록할 권한이 필요합니다. 이미 팀 SQL로 초기화한 격리 복제본은 [기존 DB 확인 절차](#mysql과-flyway-확인)를 따릅니다.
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

다른 터미널에서 `GET http://localhost:8080/actuator/health`가 HTTP 200과 `status=UP`을 반환하는지 확인합니다. `GET http://localhost:8080/api/docs`에서 `openapi`와 `info.title=Moderation Service API`를 확인하고 브라우저에서 `http://localhost:8080/swagger-ui/index.html`을 엽니다. HTTP 포트를 변경할 때는 `SERVER_PORT`와 확인 URL을 함께 바꿉니다. Gradle 테스트는 설정 매핑과 연결 실패 등을 검사하며 실제 MySQL에 대한 성공 검증은 별도로 실행합니다. [앱 설정](src/main/resources/application.yaml) · [OpenAPI 제목 설정](src/main/java/com/louiekury/moderation/config/OpenApiConfiguration.java)

| 프로필 | 내부 OpenAPI JSON | 서비스 자체 Swagger UI |
| --- | --- | --- |
| 기본(팀 Compose) | `/api/docs` | 비활성 |
| `local`, `dev` | `/api/docs` | 활성 |
| `prod`(다른 프로필과 함께 설정한 경우 포함) | 비활성 | 비활성 |

## MySQL과 Flyway 확인

**빈 DB.** 앱이 V1을 실행합니다. `SELECT version, type, success FROM flyway_schema_history ORDER BY installed_rank;`의 결과에서 버전 1의 SQL 마이그레이션 성공을 확인합니다. `report_reason`, `report`, `report_reason_pick`, `outbox`가 생성됐는지 확인하고, 같은 DB에서 앱을 재기동해 이력 건수가 그대로인지 확인합니다. V1은 테이블과 제약만 생성합니다. [V1 스키마](src/main/resources/db/migration/V1__create_moderation_schema.sql)

**팀 SQL로 초기화한 격리 복제본.** 자동 baseline은 꺼져 있습니다. 기존 이력이 없으면 먼저 연결 대상을 확인하고, 네 테이블 각각의 `SHOW CREATE TABLE` 결과를 빈 DB에 V1 적용 후의 결과와 대조합니다. 열·타입·NULL·기본값, PK·유일 키·일반 인덱스, FK와 CHECK까지 확인합니다. 시드는 팀 원본 `../deploy/mysql/init/03_seed.sql`의 신고 스키마 부분과 대조하고, 비교용 행 수·키를 기록합니다. 테이블·제약이 다르면 차이를 기록하고 중단합니다.

비교를 통과한 **전용 복제본에만** Flyway CLI의 `baseline`을 한 번 명시적으로 실행합니다. MySQL 지원 CLI를 준비하고 `FLYWAY_URL`·`FLYWAY_USER`·`FLYWAY_PASSWORD`를 복제본의 JDBC URL과 마이그레이션 계정으로 공급합니다. 실행 직전 URL·스키마를 재확인합니다.

```sh
flyway -baselineVersion=1 baseline
```

앱을 두 차례 기동해 이력의 버전 1이 `BASELINE` 한 건이고 기존 행 수·키·제약이 보존되는지 확인합니다. 이미 이력이 있는 DB는 이력을 먼저 검토합니다. 팀 원본 `../deploy/mysql/init/04_grants.sql`에 기재된 신고 스키마 DML 권한만으로는 이력 테이블을 생성할 수 없습니다. 개발 DB의 기존 이력이나 배포 담당자가 사용할 수 있는 마이그레이션 경로가 확인되지 않으면 그 항목을 차단으로 기록합니다.

## 이미지와 개발 서버 검증

`bootJar` 후 저장소 루트에서 `docker build -t moderation-service:local .`을 실행합니다. 격리 DB에 접근 가능한 네트워크에서 로컬 태그로 실행하고 위의 health와 OpenAPI 제목을 다시 확인합니다. Dockerfile은 비루트 사용자로 컨테이너 내부 8080 포트를 사용합니다. [Dockerfile](Dockerfile)

팀 Compose 원본과 실행 중인 팀 컨테이너는 읽기 전용입니다. 기존 이미지 참조는 `benefried/moderation:latest`, 네트워크는 `louiekury-network`입니다. 서비스는 팀이 제공하는 `MYSQL_*`, `EUREKA_SERVER_URL`, `EUREKA_INSTANCE_HOSTNAME`을 읽습니다. 프로필과 호스트 포트 게시가 없는 팀 기본 환경에서 Gateway는 등록된 서비스의 내부 문서를 읽습니다.

팀 절차로 배포되면 배포 커밋·이미지 식별자·시각과 다음 세 결과를 기록합니다. 현재 개발 서버와 운영 배포 결과는 미검증입니다.

1. 개발 Eureka에서 `GET /eureka/apps/MODERATION-SERVICE`를 조회해 해당 인스턴스 상태가 `UP`, 등록 호스트가 `moderation-service`인지 확인합니다.
2. 같은 배포에서 Gateway의 `GET /moderation-service/api/docs`가 HTTP 200과 제목 `Moderation Service API`인 OpenAPI 문서를 반환하는지 확인합니다.
3. 팀 공용 Swagger UI의 서비스 목록에서 `moderation-service`를 선택해 같은 문서가 열리는지 확인합니다. [배포 후 검증 기준](docs/WORKFLOW.md)
