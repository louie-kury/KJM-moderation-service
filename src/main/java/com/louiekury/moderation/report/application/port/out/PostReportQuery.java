package com.louiekury.moderation.report.application.port.out;

import com.louiekury.moderation.report.application.port.in.ReadPostReports.Entry;
import com.louiekury.moderation.report.application.port.in.ReadPostReports.Reason;
import java.util.List;
import java.util.UUID;

public interface PostReportQuery {
    List<Reason> activeReasons(String targetType);

    List<Entry> history(UUID reporter, String status, String targetType, long offset, int size);

    long count(UUID reporter, String status, String targetType);
}
