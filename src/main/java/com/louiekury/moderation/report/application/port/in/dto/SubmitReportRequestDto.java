package com.louiekury.moderation.report.application.port.in.dto;

import java.util.UUID;

public record SubmitReportRequestDto(UUID reporter, UUID targetId, UUID postUuid, String reasonCode,
                                     String content, String key, TargetType targetType) {
    public enum TargetType { POST, MEMBER }
}
