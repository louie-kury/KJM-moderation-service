package com.louiekury.moderation.report.application.port.in;

import java.util.UUID;

public interface SubmitPostReport {
    ReportReceipt submit(UUID reporter, UUID postId, String reasonCode, String content, String key);
}
