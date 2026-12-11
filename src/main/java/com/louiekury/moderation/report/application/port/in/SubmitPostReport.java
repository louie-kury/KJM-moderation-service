package com.louiekury.moderation.report.application.port.in;

import com.louiekury.moderation.report.application.port.in.dto.SubmitReportRequestDto;

public interface SubmitPostReport {
    ReportReceipt submit(SubmitReportRequestDto request);
}
