package com.louiekury.moderation.report.adapter.in.web;

import com.louiekury.moderation.report.application.port.in.ReadPostReports;
import com.louiekury.moderation.report.domain.ReportException;
import java.util.UUID;

final class ReportVoMapper {
    private ReportVoMapper() {}

    static UUID postId(ReportController.ReportWrite body) {
        if (!"POST".equals(body.targetType()) || body.contextPostId() != null || body.postUuid() != null) {
            throw new ReportException(ReportException.Failure.VALIDATION_ERROR);
        }
        return uuid(body.targetId());
    }

    static MemberTarget memberTarget(ReportController.ReportWrite body) {
        if (body.contextPostId() != null) {
            throw new ReportException(ReportException.Failure.VALIDATION_ERROR);
        }
        return new MemberTarget(uuid(body.targetId()), body.postUuid() == null ? null : uuid(body.postUuid()));
    }

    static ReportHistoryPage history(ReadPostReports.Page source) {
        return new ReportHistoryPage(source.content().stream().map(ReportVoMapper::historyEntry).toList(),
            source.page(), source.size(), source.totalElements(), source.totalPages(), source.hasNext());
    }

    private static ReportHistoryPage.Entry historyEntry(ReadPostReports.Entry entry) {
        if ("MEMBER".equals(entry.targetType())) {
            return new ReportHistoryPage.MemberEntry(entry.reportId(), entry.targetType(), entry.targetId(),
                entry.targetDeleted(), entry.postUuid(), entry.reasonCode(), entry.reasonName(), entry.content(),
                entry.status(), entry.receivedAt());
        }
        return new ReportHistoryPage.PostEntry(entry.reportId(), entry.targetType(), entry.targetId(),
            entry.targetDeleted(), entry.contextPostId(), entry.reasonCode(), entry.reasonName(), entry.content(),
            entry.status(), entry.receivedAt());
    }

    private static UUID uuid(String value) {
        if (value != null) {
            try {
                UUID id = UUID.fromString(value);
                if (id.toString().equalsIgnoreCase(value)) {
                    return id;
                }
            } catch (IllegalArgumentException invalidUuid) {
                throw new ReportException(ReportException.Failure.VALIDATION_ERROR);
            }
        }
        throw new ReportException(ReportException.Failure.VALIDATION_ERROR);
    }

    record MemberTarget(UUID memberId, UUID postUuid) {}
}
