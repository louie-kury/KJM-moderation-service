package com.louiekury.moderation.report.adapter.in.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

record ReportHistoryPage(List<Entry> content, int page, int size, long totalElements, long totalPages, boolean hasNext) {
    @Schema(oneOf = {PostEntry.class, MemberEntry.class})
    sealed interface Entry permits PostEntry, MemberEntry {}

    record PostEntry(String reportId, @Schema(allowableValues = "POST") String targetType, String targetId,
                     boolean targetDeleted, String contextPostId, String reasonCode, String reasonName,
                     String content, String status, Instant receivedAt) implements Entry {}

    record MemberEntry(String reportId, @Schema(allowableValues = "MEMBER") String targetType, String targetId,
                       boolean targetDeleted,
                       @JsonInclude(JsonInclude.Include.NON_NULL) @Schema(format = "uuid") String postUuid,
                       String reasonCode, String reasonName, String content, String status, Instant receivedAt)
                       implements Entry {}
}
