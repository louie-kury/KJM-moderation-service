package com.louiekury.moderation.report.adapter.out.mysql.repository;

import com.louiekury.moderation.report.adapter.out.mysql.entity.ReportEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReportRepository extends JpaRepository<ReportEntity, Long> {
    boolean existsByReporterUuidAndReportedPostUuid(String reporterUuid, String reportedPostUuid);

    boolean existsByReporterUuidAndReportedCommentUuid(String reporterUuid, String reportedCommentUuid);

    boolean existsByReporterUuidAndReportedMemberUuidAndMemberContextKey(String reporterUuid,
            String reportedMemberUuid, String memberContextKey);
}
