package com.louiekury.moderation.report.adapter.out.mysql.repository;

import com.louiekury.moderation.report.adapter.out.mysql.entity.ReportReasonEntity;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

public interface ReportReasonRepository extends JpaRepository<ReportReasonEntity, Long> {
    List<ReportReasonEntity> findByTargetTypeAndActiveTrueOrderByIdAsc(String targetType);

    @Lock(LockModeType.PESSIMISTIC_READ)
    Optional<ReportReasonEntity> findByTargetTypeAndCodeAndActiveTrue(String targetType, String code);
}
