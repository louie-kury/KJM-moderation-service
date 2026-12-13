package com.louiekury.moderation.report.adapter.in.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;

@Getter
final class ReportHistoryPage {
    private final List<Entry> content;
    private final int page;
    private final int size;
    private final long totalElements;
    private final long totalPages;
    @Getter(AccessLevel.NONE)
    private final boolean hasNext;

    ReportHistoryPage(List<Entry> content, int page, int size, long totalElements, long totalPages, boolean hasNext) {
        this.content = content;
        this.page = page;
        this.size = size;
        this.totalElements = totalElements;
        this.totalPages = totalPages;
        this.hasNext = hasNext;
    }

    public boolean getHasNext() {
        return hasNext;
    }

    @Schema(oneOf = {PostEntry.class, CommentEntry.class, MemberEntry.class})
    sealed interface Entry permits PostEntry, ContextEntry {}

    @Getter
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
    }

    static final class MemberEntry extends ContextEntry {
        MemberEntry(String reportId, String targetType, String targetId, boolean targetDeleted,
                    String postUuid, String reasonCode, String reasonName,
                    String content, String status, Instant receivedAt) {
            super(reportId, targetType, targetId, targetDeleted, postUuid, reasonCode, reasonName, content, status,
                receivedAt);
        }

        @Override
        @Schema(allowableValues = "MEMBER")
        public String getTargetType() {
            return super.getTargetType();
        }
    }

    static final class CommentEntry extends ContextEntry {
        CommentEntry(String reportId, String targetId, boolean targetDeleted, String postUuid,
                     String reasonCode, String reasonName, String content, String status, Instant receivedAt) {
            super(reportId, "COMMENT", targetId, targetDeleted, postUuid, reasonCode, reasonName, content, status,
                receivedAt);
        }

        @Override
        @Schema(allowableValues = "COMMENT")
        public String getTargetType() {
            return super.getTargetType();
        }
    }

    @Getter
    static abstract sealed class ContextEntry implements Entry permits CommentEntry, MemberEntry {
        private final String reportId;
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

        ContextEntry(String reportId, String targetType, String targetId, boolean targetDeleted,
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
    }
}
