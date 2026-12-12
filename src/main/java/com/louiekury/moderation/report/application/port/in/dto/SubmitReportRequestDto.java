package com.louiekury.moderation.report.application.port.in.dto;

import java.util.UUID;

public final class SubmitReportRequestDto {
    private final UUID reporter;
    private final UUID targetId;
    private final UUID postUuid;
    private final String reasonCode;
    private final String content;
    private final String key;
    private final TargetType targetType;

    public SubmitReportRequestDto(UUID reporter, UUID targetId, UUID postUuid, String reasonCode,
                                  String content, String key, TargetType targetType) {
        this.reporter = reporter;
        this.targetId = targetId;
        this.postUuid = postUuid;
        this.reasonCode = reasonCode;
        this.content = content;
        this.key = key;
        this.targetType = targetType;
    }

    public UUID reporter() {
        return reporter;
    }

    public UUID targetId() {
        return targetId;
    }

    public UUID postUuid() {
        return postUuid;
    }

    public String reasonCode() {
        return reasonCode;
    }

    public String content() {
        return content;
    }

    public String key() {
        return key;
    }

    public TargetType targetType() {
        return targetType;
    }

    public enum TargetType { POST, MEMBER }
}
