package com.louiekury.moderation.report.adapter.out.mysql;

import com.louiekury.moderation.report.application.port.in.ReportReceipt;
import com.louiekury.moderation.report.application.port.out.PostReportStore;
import com.louiekury.moderation.report.domain.ReportException;
import com.louiekury.moderation.report.domain.ReportException.Failure;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcPostReportStore implements PostReportStore {
    private static final String REPLAY = """
        SELECT k.input_digest, r.uuid, r.created_at
        FROM report_submission_key k JOIN report r ON r.id = k.report_id
        WHERE k.reporter_uuid = ? AND k.key_digest = ? AND k.expires_at > UTC_TIMESTAMP(6)
        """;
    private final JdbcTemplate jdbc;

    public JdbcPostReportStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<ReportReceipt> replay(Submission submission) {
        return findReceipt(submission, keyDigest(submission), inputDigest(submission), REPLAY);
    }

    @Override
    public boolean alreadyReported(UUID reporter, UUID postId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM report WHERE reporter_uuid = ? AND reported_post_uuid = ?)
            """, Boolean.class, reporter.toString(), postId.toString()));
    }

    @Override
    public ReportReceipt insert(Submission submission) {
        String reporter = submission.reporter().toString();
        byte[] key = keyDigest(submission);
        byte[] input = inputDigest(submission);

        // Acquire the same row lock for a new key, a concurrent retry and an expired key.
        jdbc.update("""
            INSERT INTO report_submission_key (reporter_uuid, key_digest, input_digest) VALUES (?, ?, ?)
            ON DUPLICATE KEY UPDATE key_digest = report_submission_key.key_digest
            """, reporter, key, input);
        var existing = findReceipt(submission, key, input, REPLAY + " FOR UPDATE");
        if (existing.isPresent()) {
            return existing.get();
        }
        var reasonId = jdbc.query("""
            SELECT id FROM report_reason
            WHERE target_type = 'POST' AND code = ? AND BINARY code = BINARY ? AND active = 1 FOR SHARE
            """, (row, index) -> row.getLong("id"), submission.reasonCode(), submission.reasonCode())
            .stream().findFirst().orElseThrow(() -> new ReportException(Failure.INVALID_REPORT_REASON));

        UUID reportUuid = UUID.randomUUID();
        insertReport(submission, reportUuid);
        Long id = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        jdbc.update("INSERT INTO report_reason_pick (report_id, report_reason_id) VALUES (?, ?)", id, reasonId);
        jdbc.update("""
            UPDATE report_submission_key k JOIN report r ON r.id = ?
            SET k.input_digest = ?, k.report_id = r.id, k.expires_at = r.created_at + INTERVAL 24 HOUR
            WHERE k.reporter_uuid = ? AND k.key_digest = ?
            """, id, input, reporter, key);
        return jdbc.queryForObject("SELECT created_at FROM report WHERE id = ?", (row, index) ->
            new ReportReceipt(reportUuid, row.getObject("created_at", LocalDateTime.class)
                .toInstant(ZoneOffset.UTC)), id);
    }

    private void insertReport(Submission submission, UUID reportUuid) {
        try {
            jdbc.update("""
                INSERT INTO report (uuid, reporter_uuid, reporter_type, target_uuid, target_type,
                                    content, status, created_at)
                VALUES (?, ?, NULL, ?, 'POST', ?, 'RECEIVED', UTC_TIMESTAMP())
                """, reportUuid.toString(), submission.reporter().toString(),
                submission.postId().toString(), submission.content());
        } catch (DuplicateKeyException collision) {
            Throwable cause = collision.getMostSpecificCause();
            if (cause instanceof SQLException sql && sql.getErrorCode() == 1062
                && (sql.getMessage().endsWith(".uk_report_post_once'") || sql.getMessage().endsWith("'uk_report_post_once'"))) {
                throw new ReportException(Failure.REPORT_ALREADY_EXISTS);
            }
            throw collision;
        }
    }

    private Optional<ReportReceipt> findReceipt(Submission submission, byte[] key, byte[] input, String sql) {
        return jdbc.query(sql, (row, index) -> {
            if (!MessageDigest.isEqual(input, row.getBytes("input_digest"))) {
                throw new ReportException(Failure.IDEMPOTENCY_CONFLICT);
            }
            return new ReportReceipt(UUID.fromString(row.getString("uuid")),
                row.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC));
        }, submission.reporter().toString(), key).stream().findFirst();
    }

    private static byte[] keyDigest(Submission submission) {
        return sha256().digest(submission.key().getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] inputDigest(Submission submission) {
        MessageDigest digest = sha256();
        // Lengths preserve field boundaries for arbitrary submitted text.
        for (String value : new String[]{submission.postId().toString(), submission.reasonCode(), submission.content()}) {
            byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
            digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
            digest.update(bytes);
        }
        return digest.digest();
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
