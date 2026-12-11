package com.louiekury.moderation.report.adapter.out.mysql.repository;

import static com.louiekury.moderation.report.adapter.out.mysql.entity.QReportEntity.reportEntity;
import static com.louiekury.moderation.report.adapter.out.mysql.entity.QReportReasonEntity.reportReasonEntity;
import static com.louiekury.moderation.report.adapter.out.mysql.entity.QReportReasonPickEntity.reportReasonPickEntity;

import com.louiekury.moderation.report.application.port.in.ReadPostReports.Entry;
import com.louiekury.moderation.report.application.port.in.ReadPostReports.Reason;
import com.louiekury.moderation.report.application.port.out.PostReportQuery;
import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.jpa.impl.JPAQueryFactory;
import jakarta.persistence.EntityManager;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
public class JpaPostReportQuery implements PostReportQuery {
    private static final List<String> MEMBER_TYPES = List.of("CAREGIVER", "VETERINARIAN");

    private final ReportReasonRepository reasons;
    private final JPAQueryFactory query;

    public JpaPostReportQuery(ReportReasonRepository reasons, EntityManager entityManager) {
        this.reasons = reasons;
        this.query = new JPAQueryFactory(entityManager);
    }

    @Override
    public List<Reason> activeReasons(String targetType) {
        return reasons.findByTargetTypeAndActiveTrueOrderByIdAsc(targetType).stream()
                .map(reason -> new Reason(reason.getCode(), reason.getName()))
                .toList();
    }

    @Override
    public long count(UUID reporter, String status, String targetType) {
        return query.select(reportEntity.id.count()).from(reportEntity)
                .where(ownedReports(reporter, status, targetType)).fetchOne();
    }

    @Override
    public List<Entry> history(UUID reporter, String status, String targetType, long offset, int size) {
        return query.select(reportEntity.uuid, reportEntity.targetUuid, reportEntity.targetType,
                        reportReasonEntity.code, reportReasonEntity.name, reportEntity.content, reportEntity.status,
                        reportEntity.createdAt, reportEntity.contextPostUuid)
                .from(reportEntity)
                .leftJoin(reportReasonPickEntity).on(reportReasonPickEntity.report.eq(reportEntity))
                .leftJoin(reportReasonPickEntity.reason, reportReasonEntity)
                .where(ownedReports(reporter, status, targetType))
                .orderBy(reportEntity.createdAt.desc(), reportEntity.uuid.desc())
                .offset(offset).limit(size)
                .fetch().stream()
                .map(row -> {
                    boolean member = MEMBER_TYPES.contains(row.get(reportEntity.targetType));
                    return new Entry(row.get(reportEntity.uuid), member ? "MEMBER" : "POST",
                        row.get(reportEntity.targetUuid), false, null, row.get(reportReasonEntity.code),
                        row.get(reportReasonEntity.name), row.get(reportEntity.content), row.get(reportEntity.status),
                        row.get(reportEntity.createdAt).toInstant(ZoneOffset.UTC),
                        member ? row.get(reportEntity.contextPostUuid) : null);
                })
                .toList();
    }

    private static BooleanExpression ownedReports(UUID reporter, String status, String targetType) {
        var posts = reportEntity.targetType.eq("POST");
        var members = reportEntity.targetType.in(MEMBER_TYPES);
        var visibleTypes = "MEMBER".equals(targetType) ? members : posts;
        var owned = reportEntity.reporterUuid.eq(reporter.toString()).and(visibleTypes);
        return status == null ? owned : owned.and(reportEntity.status.eq(status));
    }
}
