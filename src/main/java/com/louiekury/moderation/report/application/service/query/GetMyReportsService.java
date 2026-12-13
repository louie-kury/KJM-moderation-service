package com.louiekury.moderation.report.application.service.query;

import com.louiekury.moderation.report.application.port.in.ReadPostReports;
import com.louiekury.moderation.report.application.port.out.PostReportQuery;
import com.louiekury.moderation.report.domain.ReportException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GetMyReportsService implements ReadPostReports {
    private static final Set<String> STATUSES = Set.of("RECEIVED", "IN_PROGRESS", "COMPLETED");
    private static final Set<String> TARGET_TYPES = Set.of("POST", "COMMENT", "MEMBER");
    private final PostReportQuery reports;

    public GetMyReportsService(PostReportQuery reports) {
        this.reports = reports;
    }

    @Override
    public List<Reason> activeReasons(String targetType) {
        return reports.activeReasons(targetType);
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page history(UUID reporter, int page, int size, String status, String targetType) {
        if (reporter == null || page < 0 || size < 1 || size > 50 || (status != null && !STATUSES.contains(status))
                || (targetType != null && !TARGET_TYPES.contains(targetType))) {
            throw new ReportException(ReportException.Failure.VALIDATION_ERROR);
        }
        long total = reports.count(reporter, status, targetType);
        long offset = (long) page * size;
        List<Entry> entries = reports.history(reporter, status, targetType, offset, size);
        long pages = total == 0 ? 0 : 1 + (total - 1) / size;
        return new Page(entries, page, size, total, pages, (long) page + 1 < pages);
    }
}
