package com.louiekury.moderation;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@EnabledIfEnvironmentVariable(named = "MODERATION_TEST_MYSQL_PORT", matches = "[0-9]+")
class ReportSchemaStartupIntegrationTest {

    @ParameterizedTest(name = "{0}.{1} — {3}")
    @CsvSource(delimiter = '|', value = {
        "report|uk_report_post_once|ALTER TABLE report DROP INDEX uk_report_post_once|누락",
        "report|uk_report_post_once|ALTER TABLE report DROP INDEX uk_report_post_once, "
            + "ADD INDEX uk_report_post_once (reporter_uuid, reported_post_uuid)|고유성 누락",
        "report|uk_report_comment_once|ALTER TABLE report DROP INDEX uk_report_comment_once|누락",
        "report|uk_report_comment_once|ALTER TABLE report DROP INDEX uk_report_comment_once, "
            + "ADD UNIQUE INDEX uk_report_comment_once (reported_comment_uuid, reporter_uuid)|복합 키 불일치",
        "report|reported_comment_uuid|ALTER TABLE report MODIFY COLUMN reported_comment_uuid CHAR(36) "
            + "GENERATED ALWAYS AS (CASE WHEN target_type = 'POST' THEN target_uuid END) STORED|생성식 불일치",
        "report|reported_comment_uuid|ALTER TABLE report DROP INDEX uk_report_comment_once, "
            + "DROP COLUMN reported_comment_uuid, ADD COLUMN reported_comment_uuid CHAR(36) "
            + "GENERATED ALWAYS AS (CASE WHEN target_type = 'COMMENT' THEN target_uuid END) VIRTUAL, "
            + "ADD UNIQUE INDEX uk_report_comment_once (reporter_uuid, reported_comment_uuid)|STORED 아님",
        "report|chk_report_comment_context|ALTER TABLE report DROP CHECK chk_report_comment_context|누락",
        "report|chk_report_comment_context|ALTER TABLE report ALTER CHECK chk_report_comment_context NOT ENFORCED|미적용",
        "report|chk_report_comment_context|ALTER TABLE report DROP CHECK chk_report_comment_context, "
            + "ADD CONSTRAINT chk_report_comment_context CHECK (target_type <> 'COMMENT' OR target_uuid IS NOT NULL)|조건 불일치",
        "report|uk_report_member_once|ALTER TABLE report DROP INDEX uk_report_member_once|누락",
        "report|uk_report_member_once|ALTER TABLE report DROP INDEX uk_report_member_once, "
            + "ADD UNIQUE INDEX uk_report_member_once (reporter_uuid, member_context_key, reported_member_uuid)|복합 키 불일치",
        "report_reason_pick|uk_pick_report|ALTER TABLE report_reason_pick DROP INDEX uk_pick_report|누락",
        "report_submission_key|PRIMARY|ALTER TABLE report_submission_key DROP PRIMARY KEY, "
            + "ADD PRIMARY KEY (reporter_uuid)|복합 키 불일치"
    })
    @DisplayName("필수 키가 누락되거나 잘못되면 DML 계정 기동이 실패하고 해당 키를 알린다")
    void failsToStartWhenRequiredKeyIsInvalid(String table, String key, String alter, String condition)
        throws SQLException {
        int port = Integer.parseInt(System.getenv("MODERATION_TEST_MYSQL_PORT"));
        String mysqlUrl = "jdbc:mysql://127.0.0.1:" + port + "/";
        String rootPassword = System.getenv("MODERATION_TEST_MYSQL_PASSWORD");
        String suffix = UUID.randomUUID().toString().replace("-", "");
        String schema = "moderationtest" + suffix;
        String appUser = "moderation_" + suffix.substring(0, 16);
        String appPassword = UUID.randomUUID().toString();

        var admin = new JdbcTemplate(new DriverManagerDataSource(mysqlUrl, "root", rootPassword));
        admin.execute("CREATE DATABASE " + schema + " CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        try {
            String schemaUrl = mysqlUrl + schema;
            var schemaSource = new DriverManagerDataSource(schemaUrl, "root", rootPassword);
            ModerationTestSchema.initialize(schemaSource);
            new JdbcTemplate(schemaSource).execute(alter);
            admin.execute("CREATE USER '%s'@'%%' IDENTIFIED BY '%s'".formatted(appUser, appPassword));
            admin.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON %s.* TO '%s'@'%%'".formatted(schema, appUser));

            var failure = assertThrows(RuntimeException.class, () -> {
                try (var ignored = new SpringApplicationBuilder(ModerationApplication.class)
                    .web(WebApplicationType.NONE)
                    .run("--spring.datasource.url=" + schemaUrl,
                        "--spring.datasource.username=" + appUser,
                        "--spring.datasource.password=" + appPassword,
                        "--moderation.board.base-url=http://127.0.0.1:1",
                        "--eureka.client.enabled=false")) {
                    // A context returned here means startup unexpectedly succeeded.
                }
            });

            String expectedKey = key.toLowerCase(Locale.ROOT);
            assertTrue(Stream.<Throwable>iterate(failure, Objects::nonNull, Throwable::getCause)
                .map(Throwable::getMessage)
                .filter(Objects::nonNull)
                .map(message -> message.toLowerCase(Locale.ROOT))
                .anyMatch(message -> message.contains(table) && message.contains(expectedKey)),
                () -> "Expected the startup error to name " + table + "." + key + " (" + condition + ")");
        } finally {
            try {
                admin.execute("DROP USER IF EXISTS '%s'@'%%'".formatted(appUser));
            } finally {
                admin.execute("DROP DATABASE " + schema);
            }
        }
    }
}
