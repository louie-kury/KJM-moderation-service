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
    public boolean alreadyReported(Submission submission) {
        String reporter = submission.reporter().toString();
        String target = submission.targetId().toString();
        if ("MEMBER".equals(submission.targetType())) {
            String context = submission.postUuid() == null ? "" : submission.postUuid().toString();
            return reports.existsByReporterUuidAndReportedMemberUuidAndMemberContextKey(reporter, target, context);
        }
        if ("COMMENT".equals(submission.targetType())) {
            return reports.existsByReporterUuidAndReportedCommentUuid(reporter, target);
        }
        return reports.existsByReporterUuidAndReportedPostUuid(reporter, target);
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

        boolean member = "MEMBER".equals(submission.targetType());
        var reason = reasons.findByTargetTypeAndCodeAndActiveTrue(submission.targetType(), submission.reasonCode())
            .filter(candidate -> candidate.getCode().equals(submission.reasonCode()))
            .orElseThrow(() -> member
                ? new ReportException(Failure.INVALID_REPORT_REASON, "사용자 신고에 사용할 수 없는 사유입니다.")
                : "COMMENT".equals(submission.targetType())
                    ? new ReportException(Failure.INVALID_REPORT_REASON, "댓글 신고에 사용할 수 없는 사유입니다.")
                    : new ReportException(Failure.INVALID_REPORT_REASON));
        ReportEntity report = insertReport(submission);
        picks.save(new ReportReasonPickEntity(report, reason));
        reservation.complete(input, report);
        keys.flush();
        return receipt(report);
    }

    private ReportEntity insertReport(Submission submission) {
        ReportEntity report = switch (submission.targetType()) {
            case "MEMBER" -> ReportEntity.submittedMember(submission.reporter(), submission.targetId(),
                submission.postUuid(), submission.content());
            case "COMMENT" -> ReportEntity.submittedComment(submission.reporter(), submission.targetId(),
                submission.postUuid(), submission.content());
            default -> ReportEntity.submittedPost(submission.reporter(), submission.targetId(), submission.content());
        };
        try {
            return reports.saveAndFlush(report);
        } catch (DataIntegrityViolationException collision) {
            Throwable cause = collision.getMostSpecificCause();
            String businessKey = switch (submission.targetType()) {
                case "MEMBER" -> "uk_report_member_once";
                case "COMMENT" -> "uk_report_comment_once";
                default -> "uk_report_post_once";
            };
            if (cause instanceof SQLException sql && sql.getErrorCode() == 1062 && sql.getMessage() != null
                && (sql.getMessage().endsWith("." + businessKey + "'")
                    || sql.getMessage().endsWith("'" + businessKey + "'"))) {
                throw switch (submission.targetType()) {
                    case "MEMBER" -> new ReportException(Failure.REPORT_ALREADY_EXISTS, "이미 신고한 사용자입니다.");
                    case "COMMENT" -> new ReportException(Failure.REPORT_ALREADY_EXISTS, "이미 신고한 댓글입니다.");
                    default -> new ReportException(Failure.REPORT_ALREADY_EXISTS);
                };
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
        // Keep the original POST fingerprint so stored idempotency receipts remain valid.
        if ("MEMBER".equals(submission.targetType())) {
            digestValue(digest, submission.targetType());
            digestValue(digest, submission.postUuid() == null ? "" : submission.postUuid().toString());
        } else if ("COMMENT".equals(submission.targetType())) {
            // The resolved post UUID is server data and does not belong to the request fingerprint.
            digestValue(digest, submission.targetType());
        }
        digestValue(digest, submission.targetId().toString());
        digestValue(digest, submission.reasonCode());
        digestValue(digest, submission.content());
        return digest.digest();
    }

    private static void digestValue(MessageDigest digest, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
        digest.update(bytes);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
