package com.louiekury.moderation.report.adapter.in.web;

import com.louiekury.moderation.report.application.port.in.ReadPostReports;
import com.louiekury.moderation.report.domain.ReportException;
import com.louiekury.moderation.report.application.port.in.dto.SubmitReportRequestDto;
import com.louiekury.moderation.report.application.port.in.dto.SubmitReportRequestDto.TargetType;
import com.louiekury.moderation.report.application.port.in.ReportReceipt;
import java.util.List;
import java.util.UUID;

final class ReportVoMapper {
    private ReportVoMapper() {}

    static SubmitReportRequestDto toSubmitRequest(UUID reporter, ReportController.ReportWrite body, String key) {
        TargetType targetType = switch (body.getTargetType() == null ? "" : body.getTargetType()) {
            case "POST" -> TargetType.POST;
            case "COMMENT" -> TargetType.COMMENT;
            case "MEMBER" -> TargetType.MEMBER;
            default -> throw new ReportException(ReportException.Failure.VALIDATION_ERROR);
        };
        if (body.getContextPostId() != null || (targetType != TargetType.MEMBER && body.getPostUuid() != null)) {
            throw new ReportException(ReportException.Failure.VALIDATION_ERROR);
        }
        return new SubmitReportRequestDto(reporter, uuid(body.getTargetId()),
            body.getPostUuid() == null ? null : uuid(body.getPostUuid()), body.getReasonCode(), body.getContent(), key,
            targetType);
    }

    static ReportController.ReceiptResponseVo receipt(ReportReceipt source) {
        return new ReportController.ReceiptResponseVo(source.reportId(), source.receivedAt());
    }

    static List<ReportController.ReasonResponseVo> reasons(List<ReadPostReports.Reason> source) {
        return source.stream()
            .map(reason -> new ReportController.ReasonResponseVo(reason.reasonCode(), reason.name()))
            .toList();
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
        if ("COMMENT".equals(entry.targetType())) {
            return new ReportHistoryPage.CommentEntry(entry.reportId(), entry.targetId(), entry.targetDeleted(),
                entry.postUuid(), entry.reasonCode(), entry.reasonName(), entry.content(), entry.status(),
                entry.receivedAt());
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

}
