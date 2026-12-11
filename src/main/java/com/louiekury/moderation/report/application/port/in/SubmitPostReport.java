package com.louiekury.moderation.report.application.port.in;

import java.util.UUID;

public interface SubmitPostReport {
    ReportReceipt submit(UUID reporter, UUID postId, String reasonCode, String content, String key);

    ReportReceipt submitMember(UUID reporter, UUID memberId, UUID postUuid, String reasonCode, String content, String key);
}
