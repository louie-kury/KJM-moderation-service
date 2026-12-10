package com.louiekury.moderation.report.adapter.out.mysql.entity;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import org.hibernate.annotations.Formula;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "report_submission_key")
public class ReportSubmissionKeyEntity {
    @EmbeddedId
    private SubmissionKeyId id;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "input_digest", length = 32, nullable = false)
    private byte[] inputDigest;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "report_id")
    private ReportEntity report;

    @JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
    @Column(name = "expires_at", secondPrecision = 6)
    private LocalDateTime expiresAt;

    // Evaluate the strict 24-hour boundary with the same MySQL UTC clock that creates receipts.
    @Formula("expires_at > UTC_TIMESTAMP(6)")
    private Boolean live;

    protected ReportSubmissionKeyEntity() {}

    public boolean isLive() {
        return Boolean.TRUE.equals(live);
    }

    public boolean matches(byte[] input) {
        return MessageDigest.isEqual(inputDigest, input);
    }

    public ReportEntity getReport() {
        return report;
    }

    public void complete(byte[] input, ReportEntity report) {
        this.inputDigest = input;
        this.report = report;
        this.expiresAt = report.getCreatedAt().plusHours(24);
    }
}
