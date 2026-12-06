package com.louiekury.moderation.report.adapter.out.mysql.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.util.UUID;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "report")
public class ReportEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, length = 36, updatable = false)
    private String uuid;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "reporter_uuid", nullable = false, length = 36, updatable = false)
    private String reporterUuid;

    @Column(name = "reporter_type", length = 20, updatable = false)
    private String reporterType;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "target_uuid", nullable = false, length = 36, updatable = false)
    private String targetUuid;

    @Column(name = "target_type", nullable = false, length = 30, updatable = false)
    private String targetType;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "reported_post_uuid", length = 36, insertable = false, updatable = false)
    private String reportedPostUuid;

    @Column(nullable = false, length = 2000)
    private String content;

    @Column(nullable = false, length = 20)
    private String status;

    @JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
    @Generated(sql = "UTC_TIMESTAMP()")
    @Column(name = "created_at", nullable = false, secondPrecision = 0, updatable = false)
    private LocalDateTime createdAt;

    protected ReportEntity() {}

    public static ReportEntity submittedPost(UUID reporter, UUID post, String content) {
        ReportEntity report = new ReportEntity();
        report.uuid = UUID.randomUUID().toString();
        report.reporterUuid = reporter.toString();
        report.targetUuid = post.toString();
        report.targetType = "POST";
        report.content = content;
        report.status = "RECEIVED";
        return report;
    }

    public String getUuid() {
        return uuid;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
