package com.louiekury.moderation.report.adapter.in.web;

import com.louiekury.moderation.report.domain.ReportException;
import java.util.UUID;

final class ReportVoMapper {
    private ReportVoMapper() {}

    static UUID postId(ReportController.ReportWrite body) {
        if (!"POST".equals(body.targetType()) || body.contextPostId() != null || body.targetId() == null) {
            throw new ReportException(ReportException.Failure.VALIDATION_ERROR);
        }
        try {
            UUID postId = UUID.fromString(body.targetId());
            if (postId.toString().equalsIgnoreCase(body.targetId())) {
                return postId;
            }
        } catch (IllegalArgumentException invalidUuid) {
            throw new ReportException(ReportException.Failure.VALIDATION_ERROR);
        }
        throw new ReportException(ReportException.Failure.VALIDATION_ERROR);
    }
}
