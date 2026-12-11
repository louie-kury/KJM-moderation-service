package com.louiekury.moderation.config;

import java.util.List;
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
            requireUniqueKey(jdbc, "report", "uk_report_member_once",
                List.of("reporter_uuid", "reported_member_uuid", "member_context_key"));
            requireUniqueKey(jdbc, "report_reason_pick", "uk_pick_report", List.of("report_id"));
            requireUniqueKey(jdbc, "report_submission_key", "PRIMARY", List.of("reporter_uuid", "key_digest"));
        };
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
