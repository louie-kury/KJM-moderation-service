package com.louiekury.moderation.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.louiekury.moderation.ModerationApplication;
import com.louiekury.moderation.ModerationTestSchema;
import com.louiekury.moderation.report.application.port.in.ReportReceipt;
import com.louiekury.moderation.report.application.port.in.dto.SubmitReportRequestDto;
import com.louiekury.moderation.report.application.port.in.dto.SubmitReportRequestDto.TargetType;
import com.louiekury.moderation.report.application.port.out.PostAuthorLookup;
import com.louiekury.moderation.report.application.service.command.SubmitReportService;
import com.louiekury.moderation.report.domain.ReportException;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.ConfigurableTransactionManager;
import org.springframework.transaction.TransactionExecution;
import org.springframework.transaction.TransactionExecutionListener;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
@EnabledIfEnvironmentVariable(named = "MODERATION_TEST_MYSQL_PORT", matches = "[0-9]+")
class SubmitReportMySqlIntegrationTest {
    private final String schema = "moderation_test_" + UUID.randomUUID().toString().replace("-", "");
    private JdbcTemplate server;
    private ConfigurableApplicationContext context;
    private SubmitReportService reports;
    private PostAuthorLookup board;
    private JdbcTemplate db;
    private JdbcTemplate independentDb;

    @BeforeAll
    void openSchema() throws SQLException {
        String url = "jdbc:mysql://127.0.0.1:" + Integer.parseInt(System.getenv("MODERATION_TEST_MYSQL_PORT")) + "/";
        String password = System.getenv("MODERATION_TEST_MYSQL_PASSWORD");
        var fixtureServer = new JdbcTemplate(new DriverManagerDataSource(url, "root", password));
        fixtureServer.execute("CREATE DATABASE " + schema + " CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        server = fixtureServer;
        var fixtureDataSource = new DriverManagerDataSource(url + schema, "root", password);
        ModerationTestSchema.initialize(fixtureDataSource);
        independentDb = new JdbcTemplate(fixtureDataSource);
        context = new SpringApplicationBuilder(ModerationApplication.class, Fixtures.class)
            .web(WebApplicationType.NONE)
            .run("--spring.datasource.url=" + url + schema, "--spring.datasource.username=root",
                "--spring.datasource.password=" + password, "--eureka.client.enabled=false",
                "--moderation.board.base-url=http://127.0.0.1:1",
                "--spring.datasource.hikari.connection-init-sql=SET timestamp=1800000000.123456");
        reports = context.getBean(SubmitReportService.class);
        board = context.getBean(PostAuthorLookup.class);
        db = context.getBean(JdbcTemplate.class);
    }

    @AfterAll
    void closeSchema() {
        if (context != null) {
            context.close();
        }
        if (server != null) {
            server.execute("DROP DATABASE " + schema);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Fixtures {
        @Bean
        @Primary
        PostAuthorLookup fixtureBoard() {
            return mock(PostAuthorLookup.class);
        }
    }

    @Test
    void replaysTheOriginalReceiptAfterThePostDisappearsOrBoardFails() {
        var reporter = UUID.randomUUID();
        var post = publicPost();
        var receipt = submit(reporter, post, "same");
        when(board.findAuthor(post)).thenReturn(Optional.empty());
        clearInvocations(board);
        assertEquals(receipt, submit(reporter, post, "same"));
        verifyNoInteractions(board);
        when(board.findAuthor(post)).thenThrow(new IllegalStateException("fixture outage"));
        clearInvocations(board);
        assertEquals(receipt, submit(reporter, post, "same"));
        verifyNoInteractions(board);
        assertStored(reporter, 1, 1);
    }

    @Test
    void bindsTheKeyToItsReporterAndPayloadAndScopesBusinessUniquenessToThePost() {
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        var post = publicPost();
        var first = submit(a, post, "key");
        assertCode("IDEMPOTENCY_CONFLICT", () -> reports.submit(new SubmitReportRequestDto(a, post, null, "ABUSE", "상세", "key", TargetType.POST)));
        assertCode("IDEMPOTENCY_CONFLICT", () -> reports.submit(new SubmitReportRequestDto(a, post, null, "SPAM", "변경", "key", TargetType.POST)));
        assertCode("IDEMPOTENCY_CONFLICT", () -> submit(a, publicPost(), "key"));
        assertCode("REPORT_ALREADY_EXISTS", () -> submit(a, post, "new-key"));
        var second = submit(b, post, "key");
        assertEquals(List.of(first.reportId().toString()), reportIds(a));
        assertEquals(List.of(second.reportId().toString()), reportIds(b));
        assertStored(a, 1, 1);
        assertStored(b, 1, 1);
    }

    @ParameterizedTest
    @CsvSource({"1,true", "0,false", "-1,false"})
    void expiresOnlyTheReplayAtTheTwentyFourHourBoundary(int microsRemaining, boolean live) throws Exception {
        var reporter = UUID.randomUUID();
        var post = publicPost();
        var original = submit(reporter, post, "key");
        var expiry = db.queryForObject("SELECT expires_at FROM report_submission_key WHERE reporter_uuid = ?",
            LocalDateTime.class, reporter.toString());
        assertEquals(original.receivedAt().plusSeconds(86_400), expiry.toInstant(ZoneOffset.UTC));
        db.update("""
            UPDATE report_submission_key SET expires_at = TIMESTAMPADD(MICROSECOND, ?, UTC_TIMESTAMP(6))
            WHERE reporter_uuid = ?
            """, microsRemaining, reporter.toString());

        if (live) {
            assertEquals(original, submit(reporter, post, "key"));
            assertEquals(1L, db.queryForObject("""
                SELECT TIMESTAMPDIFF(MICROSECOND, UTC_TIMESTAMP(6), expires_at)
                FROM report_submission_key WHERE reporter_uuid = ?
                """, Long.class, reporter.toString()));
            assertStored(reporter, 1, 1);
        } else {
            when(board.findAuthor(post)).thenReturn(Optional.empty());
            var callers = Executors.newFixedThreadPool(2);
            var gate = new CyclicBarrier(2);
            try {
                var oldKey = callers.submit(() -> {
                    gate.await(10, TimeUnit.SECONDS);
                    return attempt(reporter, post, "상세", "key");
                });
                var newKey = callers.submit(() -> {
                    gate.await(10, TimeUnit.SECONDS);
                    return attempt(reporter, post, "상세", "new-key");
                });
                assertEquals("REPORT_ALREADY_EXISTS", oldKey.get(20, TimeUnit.SECONDS).code());
                assertEquals("REPORT_ALREADY_EXISTS", newKey.get(20, TimeUnit.SECONDS).code());
            } finally {
                callers.shutdownNow();
            }
            when(board.findAuthor(post)).thenThrow(new IllegalStateException("fixture outage"));
            assertCode("REPORT_ALREADY_EXISTS", () -> submit(reporter, post, "key"));
            assertCode("REPORT_ALREADY_EXISTS", () -> submit(reporter, post, "another-key"));
            assertEquals(List.of(original.reportId().toString()), reportIds(reporter));
            var next = submit(reporter, publicPost(), "key");
            assertEquals(List.of(original.reportId().toString(), next.reportId().toString()), reportIds(reporter));
            assertStored(reporter, 2, 1);
        }
    }

    @ParameterizedTest
    @CsvSource({"key,상세,REPLAY", "key,변경,IDEMPOTENCY_CONFLICT", "other,상세,REPORT_ALREADY_EXISTS"})
    void resolvesConcurrentSubmissions(String secondKey, String secondContent, String expected, CapturedOutput output)
        throws Exception {
        var reporter = UUID.randomUUID();
        var post = UUID.randomUUID();
        var author = UUID.randomUUID();
        var bothRequests = new CyclicBarrier(2);
        when(board.findAuthor(post)).thenAnswer(invocation -> {
            bothRequests.await(10, TimeUnit.SECONDS);
            return Optional.of(author);
        });
        var callers = Executors.newFixedThreadPool(2);
        try {
            var left = callers.submit(() -> attempt(reporter, post, "상세", "key"));
            var right = callers.submit(() -> attempt(reporter, post, secondContent, secondKey));
            var a = left.get(20, TimeUnit.SECONDS);
            var b = right.get(20, TimeUnit.SECONDS);
            if ("REPLAY".equals(expected)) {
                assertEquals(List.of("OK", "OK"), List.of(a.code(), b.code()));
                assertEquals(a.receipt(), b.receipt());
            } else {
                assertTrue(List.of(a.code(), b.code()).containsAll(List.of("OK", expected)),
                    () -> "actual codes: " + a.code() + ", " + b.code());
            }
            assertStored(reporter, 1, 1);
            assertFalse(output.getAll().contains(reporter.toString()), "Reporter UUID appeared in the application log");
            // MySQL may truncate the second UUID when it formats the composite duplicate key.
            assertFalse(output.getAll().contains(post.toString().substring(0, 13)), "Post UUID appeared in the application log");
        } finally {
            callers.shutdownNow();
        }
    }

    @Test
    void rollsBackTheReportAndKeyWhenReasonPersistenceFailsAndTheSameKeyCanRetry(CapturedOutput output) {
        var reporter = UUID.randomUUID();
        var post = publicPost();
        db.execute("""
            CREATE TRIGGER fixture_reject_pick BEFORE INSERT ON report_reason_pick
            FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'fixture failure'
            """);
        try {
            assertThrows(RuntimeException.class, () -> submit(reporter, post, "retry"));
            assertStored(reporter, 0, 0);
        } finally {
            db.execute("DROP TRIGGER fixture_reject_pick");
        }
        submit(reporter, post, "retry");
        assertStored(reporter, 1, 1);
        assertFalse(output.getAll().contains("fixture failure"), "Raw database failure appeared in the application log");
    }

    @Test
    void rollsBackAllCompletedWritesBeforeCommitAndAcceptsTheSameSubmissionOnRetry() {
        var reporter = UUID.randomUUID();
        var post = publicPost();
        String key = "commit-retry";
        var failure = new IllegalStateException("fixture failure before commit");
        var manager = context.getBean(ConfigurableTransactionManager.class);
        var listener = new TransactionExecutionListener() {
            @Override
            public void beforeCommit(TransactionExecution transaction) {
                assertEquals(1, linkedReportIds(db, reporter, post, key).size());
                assertStored(independentDb, reporter, 0, 0);
                throw failure;
            }
        };

        manager.addListener(listener);
        try {
            assertSame(failure, assertThrows(IllegalStateException.class, () -> submit(reporter, post, key)));
        } finally {
            manager.getTransactionExecutionListeners().remove(listener);
        }
        assertStored(independentDb, reporter, 0, 0);

        var retry = submit(reporter, post, key);
        assertStored(independentDb, reporter, 1, 1);
        assertEquals(List.of(retry.reportId().toString()), linkedReportIds(independentDb, reporter, post, key));
    }

    private List<String> linkedReportIds(JdbcTemplate connection, UUID reporter, UUID post, String key) {
        return connection.queryForList("""
            SELECT r.uuid FROM report r
            JOIN report_reason_pick p ON p.report_id = r.id
            JOIN report_reason reason ON reason.id = p.report_reason_id
            JOIN report_submission_key k ON k.report_id = r.id AND k.reporter_uuid = r.reporter_uuid
            WHERE r.reporter_uuid = ? AND r.target_uuid = ? AND reason.code = 'SPAM'
              AND k.key_digest = UNHEX(SHA2(?, 256)) AND k.expires_at = r.created_at + INTERVAL 24 HOUR
            """, String.class, reporter.toString(), post.toString(), key);
    }

    @Test
    void rejectsSelfMissingPostUnavailableBoardAndInvalidInputWithoutWriting() {
        var reporter = UUID.randomUUID();
        var post = UUID.randomUUID();
        when(board.findAuthor(post)).thenReturn(Optional.of(reporter));
        assertCode("SELF_REPORT_NOT_ALLOWED", () -> submit(reporter, post, "reuse"));
        when(board.findAuthor(post)).thenReturn(Optional.empty());
        assertCode("NOT_FOUND", () -> submit(reporter, post, "reuse"));
        when(board.findAuthor(post)).thenThrow(new IllegalStateException("fixture outage"));
        assertCode("SERVICE_UNAVAILABLE", () -> submit(reporter, post, "reuse"));
        var available = publicPost();
        assertCode("INVALID_REPORT_REASON", () -> reports.submit(new SubmitReportRequestDto(reporter, available, null, "UNDEFINED", "상세", "reuse", TargetType.POST)));
        assertCode("VALIDATION_ERROR", () -> reports.submit(new SubmitReportRequestDto(reporter, available, null, "SPAM", "  ", "reuse", TargetType.POST)));
        assertCode("VALIDATION_ERROR", () -> submit(reporter, available, null));
        assertStored(reporter, 0, 0);
        submit(reporter, available, "reuse");
        assertStored(reporter, 1, 1);
    }

    private record Attempt(ReportReceipt receipt, String code) {}

    private Attempt attempt(UUID reporter, UUID post, String content, String key) {
        try {
            return new Attempt(reports.submit(new SubmitReportRequestDto(reporter, post, null, "SPAM", content, key, TargetType.POST)), "OK");
        } catch (ReportException failure) {
            return new Attempt(null, failure.code());
        }
    }

    private UUID publicPost() {
        var post = UUID.randomUUID();
        when(board.findAuthor(post)).thenReturn(Optional.of(UUID.randomUUID()));
        return post;
    }

    private ReportReceipt submit(UUID reporter, UUID post, String key) {
        return reports.submit(new SubmitReportRequestDto(reporter, post, null, "SPAM", "상세", key, TargetType.POST));
    }

    private static void assertCode(String expected, Executable action) {
        assertEquals(expected, assertThrows(ReportException.class, action).code());
    }

    private List<String> reportIds(UUID reporter) {
        return db.queryForList("SELECT uuid FROM report WHERE reporter_uuid = ? ORDER BY id",
            String.class, reporter.toString());
    }

    private void assertStored(UUID reporter, int expectedReports, int expectedKeys) {
        assertStored(db, reporter, expectedReports, expectedKeys);
    }

    private void assertStored(JdbcTemplate connection, UUID reporter, int expectedReports, int expectedKeys) {
        assertEquals(expectedReports, connection.queryForObject(
            "SELECT COUNT(*) FROM report WHERE reporter_uuid = ?", Integer.class, reporter.toString()));
        assertEquals(expectedReports, connection.queryForObject("""
            SELECT COUNT(*) FROM report_reason_pick p JOIN report r ON r.id = p.report_id
            WHERE r.reporter_uuid = ?
            """, Integer.class, reporter.toString()));
        assertEquals(expectedKeys, connection.queryForObject(
            "SELECT COUNT(*) FROM report_submission_key WHERE reporter_uuid = ?", Integer.class, reporter.toString()));
    }
}
