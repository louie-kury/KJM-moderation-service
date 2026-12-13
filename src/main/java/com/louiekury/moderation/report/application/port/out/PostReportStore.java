package com.louiekury.moderation.report.application.port.out;

import com.louiekury.moderation.report.application.port.in.ReportReceipt;
import java.util.Optional;
import java.util.UUID;

public interface PostReportStore {
    record Submission(UUID reporter, UUID targetId, UUID postUuid, String reasonCode, String content, String key,
                      String targetType) {}

    Optional<ReportReceipt> replay(Submission submission);

    boolean alreadyReported(Submission submission);

    ReportReceipt insert(Submission submission);
}
