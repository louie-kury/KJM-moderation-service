package com.louiekury.moderation.report.adapter.out.mysql;

import com.louiekury.moderation.report.adapter.out.mysql.entity.ReportEntity;
import com.louiekury.moderation.report.adapter.out.mysql.entity.ReportReasonPickEntity;
import com.louiekury.moderation.report.adapter.out.mysql.entity.ReportSubmissionKeyEntity;
import com.louiekury.moderation.report.adapter.out.mysql.entity.SubmissionKeyId;
import com.louiekury.moderation.report.adapter.out.mysql.repository.ReportReasonPickRepository;
import com.louiekury.moderation.report.adapter.out.mysql.repository.ReportReasonRepository;
import com.louiekury.moderation.report.adapter.out.mysql.repository.ReportRepository;
import com.louiekury.moderation.report.adapter.out.mysql.repository.ReportSubmissionKeyRepository;
import com.louiekury.moderation.report.application.port.in.ReportReceipt;
import com.louiekury.moderation.report.application.port.out.PostReportStore;
import com.louiekury.moderation.report.domain.ReportException;
import com.louiekury.moderation.report.domain.ReportException.Failure;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;

@Repository
public class JpaPostReportStore implements PostReportStore {
    private final ReportRepository reports;
    private final ReportReasonRepository reasons;
    private final ReportReasonPickRepository picks;
    private final ReportSubmissionKeyRepository keys;

    public JpaPostReportStore(ReportRepository reports, ReportReasonRepository reasons,
                              ReportReasonPickRepository picks, ReportSubmissionKeyRepository keys) {
        this.reports = reports;
        this.reasons = reasons;
        this.picks = picks;
        this.keys = keys;
    }

    @Override
    public Optional<ReportReceipt> replay(Submission submission) {
        var id = new SubmissionKeyId(submission.reporter().toString(), keyDigest(submission));
        return keys.findLive(id).map(key -> replayReceipt(key, inputDigest(submission)));
    }

    @Override
    public boolean alreadyReported(UUID reporter, UUID postId) {
        return reports.existsByReporterUuidAndReportedPostUuid(reporter.toString(), postId.toString());
    }

    @Override
    public ReportReceipt insert(Submission submission) {
        String reporter = submission.reporter().toString();
        byte[] key = keyDigest(submission);
        byte[] input = inputDigest(submission);
        keys.acquire(reporter, key, input);
        var reservation = keys.currentReservation(new SubmissionKeyId(reporter, key));
        if (reservation.isLive()) {
            return replayReceipt(reservation, input);
        }

        var reason = reasons.findByTargetTypeAndCodeAndActiveTrue("POST", submission.reasonCode())
            .filter(candidate -> candidate.getCode().equals(submission.reasonCode()))
            .orElseThrow(() -> new ReportException(Failure.INVALID_REPORT_REASON));
        ReportEntity report = insertReport(submission);
        picks.save(new ReportReasonPickEntity(report, reason));
        reservation.complete(input, report);
        keys.flush();
        return receipt(report);
    }

    private ReportEntity insertReport(Submission submission) {
        try {
            return reports.saveAndFlush(ReportEntity.submittedPost(submission.reporter(),
                submission.postId(), submission.content()));
        } catch (DataIntegrityViolationException collision) {
            Throwable cause = collision.getMostSpecificCause();
            if (cause instanceof SQLException sql && sql.getErrorCode() == 1062
                && (sql.getMessage().endsWith(".uk_report_post_once'") || sql.getMessage().endsWith("'uk_report_post_once'"))) {
                throw new ReportException(Failure.REPORT_ALREADY_EXISTS);
            }
            throw collision;
        }
    }

    private static ReportReceipt replayReceipt(ReportSubmissionKeyEntity key, byte[] input) {
        if (!key.matches(input)) {
            throw new ReportException(Failure.IDEMPOTENCY_CONFLICT);
        }
        return receipt(key.getReport());
    }

    private static ReportReceipt receipt(ReportEntity report) {
        return new ReportReceipt(UUID.fromString(report.getUuid()), report.getCreatedAt().toInstant(ZoneOffset.UTC));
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
