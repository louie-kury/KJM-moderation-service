package com.louiekury.moderation.config;

import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

@Configuration(proxyBeanMethods = false)
public class ModerationSchemaConfiguration {

    @Bean
    InitializingBean verifyModerationSchema(JdbcTemplate jdbc) {
        return () -> {
            requireUniqueKey(jdbc, "report", "uk_report_post_once", List.of("reporter_uuid", "reported_post_uuid"));
            requireUniqueKey(jdbc, "report", "uk_report_comment_once", List.of("reporter_uuid", "reported_comment_uuid"));
            requireCommentConstraints(jdbc);
            requireUniqueKey(jdbc, "report", "uk_report_member_once",
                List.of("reporter_uuid", "reported_member_uuid", "member_context_key"));
            requireUniqueKey(jdbc, "report_reason_pick", "uk_pick_report", List.of("report_id"));
            requireUniqueKey(jdbc, "report_submission_key", "PRIMARY", List.of("reporter_uuid", "key_digest"));
        };
    }

    private static void requireCommentConstraints(JdbcTemplate jdbc) {
        List<String> generation = jdbc.queryForList("""
            SELECT GENERATION_EXPRESSION
            FROM INFORMATION_SCHEMA.COLUMNS
            WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'report'
              AND COLUMN_NAME = 'reported_comment_uuid' AND EXTRA = 'STORED GENERATED'
            """, String.class);
        if (generation.size() != 1 || !normalizeCommentExpression(generation.get(0))
                .equals("casewhentarget_type='@'thentarget_uuidend")) {
            throw new IllegalStateException("신고 DB의 댓글 중복 방지 생성 열 정의가 일치하지 않습니다. reported_comment_uuid");
        }

        List<String> checks = jdbc.queryForList("""
            SELECT checks.CHECK_CLAUSE
            FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS constraints
            JOIN INFORMATION_SCHEMA.CHECK_CONSTRAINTS checks
              ON checks.CONSTRAINT_SCHEMA = constraints.CONSTRAINT_SCHEMA
              AND checks.CONSTRAINT_NAME = constraints.CONSTRAINT_NAME
            WHERE constraints.TABLE_SCHEMA = DATABASE() AND constraints.TABLE_NAME = 'report'
              AND constraints.CONSTRAINT_NAME = 'chk_report_comment_context'
              AND constraints.ENFORCED = 'YES'
            """, String.class);
        if (checks.size() != 1 || !normalizeCommentExpression(checks.get(0))
                .equals("target_type<>'@'orcontext_post_uuidisnotnull")) {
            throw new IllegalStateException("신고 DB의 댓글 원글 필수 제약 정의가 일치하지 않습니다. chk_report_comment_context");
        }
    }

    private static String normalizeCommentExpression(String expression) {
        // MySQL prints generated expressions with quoted identifiers and charset introducers.
        return expression.replaceAll("[\\s()`]", "")
            .replace("\\'", "'")
            .replaceAll("_[A-Za-z0-9]+(?='COMMENT')", "")
            .replace("'COMMENT'", "'@'")
            .toLowerCase(Locale.ROOT);
    }

    private static void requireUniqueKey(JdbcTemplate jdbc, String table, String key, List<String> expectedColumns) {
        List<String> indexedColumns = jdbc.queryForList("""
            SELECT CASE WHEN SUB_PART IS NULL THEN COLUMN_NAME END
            FROM INFORMATION_SCHEMA.STATISTICS
            WHERE TABLE_SCHEMA = DATABASE()
              AND CAST(TABLE_SCHEMA AS BINARY) = CAST(DATABASE() AS BINARY)
              AND CAST(TABLE_NAME AS BINARY) = ?
              AND CAST(INDEX_NAME AS BINARY) = ?
              AND NON_UNIQUE = 0
            ORDER BY SEQ_IN_INDEX
            """, String.class, table, key);
        if (!expectedColumns.equals(indexedColumns)) {
            throw new IllegalStateException("신고 DB 필수 고유 키가 없거나 정의가 일치하지 않습니다. %s.%s".formatted(table, key));
        }
    }
}
