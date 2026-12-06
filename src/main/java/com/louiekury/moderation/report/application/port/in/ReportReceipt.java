package com.louiekury.moderation.report.application.port.in;

import java.time.Instant;
import java.util.UUID;

public record ReportReceipt(UUID reportId, Instant receivedAt) {}
