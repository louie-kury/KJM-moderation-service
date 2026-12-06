package com.louiekury.moderation.report.application.port.out;

import com.louiekury.moderation.report.application.port.in.ReportReceipt;
import java.util.Optional;
import java.util.UUID;

public interface PostReportStore {
    record Submission(UUID reporter, UUID postId, String reasonCode, String content, String key) {}

    Optional<ReportReceipt> replay(Submission submission);

    boolean alreadyReported(UUID reporter, UUID postId);

    ReportReceipt insert(Submission submission);
}
