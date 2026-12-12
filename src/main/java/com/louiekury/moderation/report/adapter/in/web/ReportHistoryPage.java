package com.louiekury.moderation.report.adapter.in.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

final class ReportHistoryPage {
    private final List<Entry> content;
    private final int page;
    private final int size;
    private final long totalElements;
    private final long totalPages;
    private final boolean hasNext;

    ReportHistoryPage(List<Entry> content, int page, int size, long totalElements, long totalPages, boolean hasNext) {
        this.content = content;
        this.page = page;
        this.size = size;
        this.totalElements = totalElements;
        this.totalPages = totalPages;
        this.hasNext = hasNext;
    }

    public List<Entry> getContent() {
        return content;
    }

    public int getPage() {
        return page;
    }

    public int getSize() {
        return size;
    }

    public long getTotalElements() {
        return totalElements;
    }

    public long getTotalPages() {
        return totalPages;
    }

    public boolean getHasNext() {
        return hasNext;
    }

    @Schema(oneOf = {PostEntry.class, MemberEntry.class})
    sealed interface Entry permits PostEntry, MemberEntry {}

    static final class PostEntry implements Entry {
        private final String reportId;
        @Schema(allowableValues = "POST")
        private final String targetType;
        private final String targetId;
        private final boolean targetDeleted;
        private final String contextPostId;
        private final String reasonCode;
        private final String reasonName;
        private final String content;
        private final String status;
        private final Instant receivedAt;

        PostEntry(String reportId, String targetType, String targetId, boolean targetDeleted,
                  String contextPostId, String reasonCode, String reasonName,
                  String content, String status, Instant receivedAt) {
            this.reportId = reportId;
            this.targetType = targetType;
            this.targetId = targetId;
            this.targetDeleted = targetDeleted;
            this.contextPostId = contextPostId;
            this.reasonCode = reasonCode;
            this.reasonName = reasonName;
            this.content = content;
            this.status = status;
            this.receivedAt = receivedAt;
        }

        public String getReportId() {
            return reportId;
        }

        public String getTargetType() {
            return targetType;
        }

        public String getTargetId() {
            return targetId;
        }

        public boolean isTargetDeleted() {
            return targetDeleted;
        }

        public String getContextPostId() {
            return contextPostId;
        }

        public String getReasonCode() {
            return reasonCode;
        }

        public String getReasonName() {
            return reasonName;
        }

        public String getContent() {
            return content;
        }

        public String getStatus() {
            return status;
        }

        public Instant getReceivedAt() {
            return receivedAt;
        }
    }

    static final class MemberEntry implements Entry {
        private final String reportId;
        @Schema(allowableValues = "MEMBER")
        private final String targetType;
        private final String targetId;
        private final boolean targetDeleted;
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(format = "uuid")
        private final String postUuid;
        private final String reasonCode;
        private final String reasonName;
        private final String content;
        private final String status;
        private final Instant receivedAt;

        MemberEntry(String reportId, String targetType, String targetId, boolean targetDeleted,
                  String postUuid, String reasonCode, String reasonName,
                  String content, String status, Instant receivedAt) {
            this.reportId = reportId;
            this.targetType = targetType;
            this.targetId = targetId;
            this.targetDeleted = targetDeleted;
            this.postUuid = postUuid;
            this.reasonCode = reasonCode;
            this.reasonName = reasonName;
            this.content = content;
            this.status = status;
            this.receivedAt = receivedAt;
        }

        public String getReportId() {
            return reportId;
        }

        public String getTargetType() {
            return targetType;
        }

        public String getTargetId() {
            return targetId;
        }

        public boolean isTargetDeleted() {
            return targetDeleted;
        }

        public String getPostUuid() {
            return postUuid;
        }

        public String getReasonCode() {
            return reasonCode;
        }

        public String getReasonName() {
            return reasonName;
        }

        public String getContent() {
            return content;
        }

        public String getStatus() {
            return status;
        }

        public Instant getReceivedAt() {
            return receivedAt;
        }
    }
}
