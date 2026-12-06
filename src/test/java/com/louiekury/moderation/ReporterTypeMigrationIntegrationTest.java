package com.louiekury.moderation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.SQLException;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@EnabledIfEnvironmentVariable(named = "MODERATION_TEST_MYSQL_PORT", matches = "[0-9]+")
class ReporterTypeMigrationIntegrationTest {

    @Test
    void preservesExistingReporterTypesAndAllowsAnUnknownTypeWithoutLosingIdentity() {
        int port = Integer.parseInt(System.getenv("MODERATION_TEST_MYSQL_PORT"));
        String url = "jdbc:mysql://127.0.0.1:" + port + "/";
        String password = System.getenv("MODERATION_TEST_MYSQL_PASSWORD");
        String schema = "moderation_test_" + UUID.randomUUID().toString().replace("-", "");
        JdbcTemplate server = new JdbcTemplate(new DriverManagerDataSource(url, "root", password));
        server.execute("CREATE DATABASE " + schema + " CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        try {
            var source = new DriverManagerDataSource(url + schema, "root", password);
            JdbcTemplate db = new JdbcTemplate(source);
            Flyway.configure().dataSource(source).target("1").load().migrate();
            String caregiver = UUID.randomUUID().toString();
            String vet = UUID.randomUUID().toString();
            String first = insertReport(db, caregiver, "CAREGIVER");
            String second = insertReport(db, vet, "VETERINARIAN");

            var flyway = Flyway.configure().dataSource(source).target("2").load();
            flyway.migrate();
            assertEquals(0, flyway.migrate().migrationsExecuted);
            assertEquals("CAREGIVER", typeOf(db, first));
            assertEquals("VETERINARIAN", typeOf(db, second));
            String unknown = insertReport(db, caregiver, null);
            assertNull(typeOf(db, unknown));
            assertEquals(caregiver, db.queryForObject(
                "SELECT reporter_uuid FROM report WHERE uuid = ?", String.class, unknown));

            var missingIdentity = assertThrows(DataAccessException.class,
                () -> insertReport(db, null, null));
            assertEquals(1048, ((SQLException) missingIdentity.getMostSpecificCause()).getErrorCode());
            var invalidType = assertThrows(DataAccessException.class,
                () -> insertReport(db, vet, "UNKNOWN"));
            assertEquals(3819, ((SQLException) invalidType.getMostSpecificCause()).getErrorCode());
            assertEquals(3, db.queryForObject("SELECT COUNT(*) FROM report", Integer.class));
        } finally {
            server.execute("DROP DATABASE " + schema);
        }
    }

    private static String insertReport(JdbcTemplate db, String reporter, String type) {
        String report = UUID.randomUUID().toString();
        db.update("""
            INSERT INTO report (uuid, reporter_uuid, reporter_type, target_uuid, target_type,
                                content, status, created_at)
            VALUES (?, ?, ?, ?, 'POST', 'fixture', 'RECEIVED', CURRENT_TIMESTAMP)
            """, report, reporter, type, UUID.randomUUID().toString());
        return report;
    }

    private static String typeOf(JdbcTemplate db, String report) {
        return db.queryForObject("SELECT reporter_type FROM report WHERE uuid = ?", String.class, report);
    }
}
