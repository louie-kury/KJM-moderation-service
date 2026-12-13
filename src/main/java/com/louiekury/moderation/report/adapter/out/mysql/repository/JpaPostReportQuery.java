package com.louiekury.moderation.report.adapter.out.mysql.repository;

import static com.louiekury.moderation.report.adapter.out.mysql.entity.QReportEntity.reportEntity;
import static com.louiekury.moderation.report.adapter.out.mysql.entity.QReportReasonEntity.reportReasonEntity;
import static com.louiekury.moderation.report.adapter.out.mysql.entity.QReportReasonPickEntity.reportReasonPickEntity;

import com.louiekury.moderation.report.application.port.in.ReadPostReports.Entry;
import com.louiekury.moderation.report.application.port.in.ReadPostReports.Reason;
import com.louiekury.moderation.report.application.port.out.PostReportQuery;
import com.querydsl.core.Tuple;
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
                .map(JpaPostReportQuery::toEntry)
                .toList();
    }

    private static Entry toEntry(Tuple row) {
        String storedType = row.get(reportEntity.targetType);
        String targetType = MEMBER_TYPES.contains(storedType) ? "MEMBER" : storedType;
        return new Entry(row.get(reportEntity.uuid), targetType, row.get(reportEntity.targetUuid), false, null,
            row.get(reportReasonEntity.code), row.get(reportReasonEntity.name), row.get(reportEntity.content),
            row.get(reportEntity.status), row.get(reportEntity.createdAt).toInstant(ZoneOffset.UTC),
            "POST".equals(targetType) ? null : row.get(reportEntity.contextPostUuid));
    }

    private static BooleanExpression ownedReports(UUID reporter, String status, String targetType) {
        BooleanExpression visibleTypes = targetType == null
            ? reportEntity.targetType.in("POST", "COMMENT", "CAREGIVER", "VETERINARIAN")
            : "MEMBER".equals(targetType) ? reportEntity.targetType.in(MEMBER_TYPES) : reportEntity.targetType.eq(targetType);
        BooleanExpression owned = reportEntity.reporterUuid.eq(reporter.toString()).and(visibleTypes);
        return status == null ? owned : owned.and(reportEntity.status.eq(status));
    }
}
