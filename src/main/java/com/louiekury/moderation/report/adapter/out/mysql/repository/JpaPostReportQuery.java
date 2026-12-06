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
    private final ReportReasonRepository reasons;
    private final JPAQueryFactory query;

    public JpaPostReportQuery(ReportReasonRepository reasons, EntityManager entityManager) {
        this.reasons = reasons;
        this.query = new JPAQueryFactory(entityManager);
    }

    @Override
    public List<Reason> activeReasons() {
        return reasons.findByTargetTypeAndActiveTrueOrderByIdAsc("POST").stream()
                .map(reason -> new Reason(reason.getCode(), reason.getName()))
                .toList();
    }

    @Override
    public long count(UUID reporter, String status) {
        return query.select(reportEntity.id.count()).from(reportEntity)
                .where(ownedPosts(reporter, status)).fetchOne();
    }

    @Override
    public List<Entry> history(UUID reporter, String status, long offset, int size) {
        return query.select(reportEntity.uuid, reportEntity.targetUuid, reportReasonEntity.code, reportReasonEntity.name,
                        reportEntity.content, reportEntity.status, reportEntity.createdAt)
                .from(reportEntity)
                .leftJoin(reportReasonPickEntity).on(reportReasonPickEntity.report.eq(reportEntity))
                .leftJoin(reportReasonPickEntity.reason, reportReasonEntity)
                .where(ownedPosts(reporter, status))
                .orderBy(reportEntity.createdAt.desc(), reportEntity.uuid.desc())
                .offset(offset).limit(size)
                .fetch().stream()
                .map(row -> new Entry(row.get(reportEntity.uuid), "POST", row.get(reportEntity.targetUuid), false, null,
                        row.get(reportReasonEntity.code), row.get(reportReasonEntity.name), row.get(reportEntity.content),
                        row.get(reportEntity.status), row.get(reportEntity.createdAt).toInstant(ZoneOffset.UTC)))
                .toList();
    }

    private static BooleanExpression ownedPosts(UUID reporter, String status) {
        var ownedPosts = reportEntity.reporterUuid.eq(reporter.toString()).and(reportEntity.targetType.eq("POST"));
        return status == null ? ownedPosts : ownedPosts.and(reportEntity.status.eq(status));
    }
}
