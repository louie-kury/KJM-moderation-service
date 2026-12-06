package com.louiekury.moderation.report.adapter.out.mysql.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "report_reason_pick")
public class ReportReasonPickEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "report_id", nullable = false)
    private ReportEntity report;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "report_reason_id", nullable = false)
    private ReportReasonEntity reason;

    protected ReportReasonPickEntity() {}

    public ReportReasonPickEntity(ReportEntity report, ReportReasonEntity reason) {
        this.report = report;
        this.reason = reason;
    }
}
