package com.louiekury.moderation.report.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface ReadPostReports {
    List<Reason> activeReasons();

    List<Reason> activeReasons(String targetType);

    Page history(UUID reporter, int page, int size, String status, String targetType);

    record Reason(String reasonCode, String name) {}

    record Entry(String reportId, String targetType, String targetId, boolean targetDeleted, String contextPostId,
                 String reasonCode, String reasonName, String content, String status, Instant receivedAt,
                 String postUuid) {}

    record Page(List<Entry> content, int page, int size, long totalElements, long totalPages, boolean hasNext) {}
}
