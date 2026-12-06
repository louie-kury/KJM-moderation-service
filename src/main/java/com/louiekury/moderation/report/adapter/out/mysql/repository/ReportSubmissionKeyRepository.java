package com.louiekury.moderation.report.adapter.out.mysql.repository;

import com.louiekury.moderation.report.adapter.out.mysql.entity.ReportSubmissionKeyEntity;
import com.louiekury.moderation.report.adapter.out.mysql.entity.SubmissionKeyId;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReportSubmissionKeyRepository extends JpaRepository<ReportSubmissionKeyEntity, SubmissionKeyId> {

    // MySQL's atomic upsert locks the same row for both the first writer and concurrent retries.
    @Modifying
    @Query(value = """
        INSERT INTO report_submission_key (reporter_uuid, key_digest, input_digest)
        VALUES (:reporter, :keyDigest, :inputDigest)
        ON DUPLICATE KEY UPDATE key_digest = report_submission_key.key_digest
        """, nativeQuery = true)
    void acquire(@Param("reporter") String reporter, @Param("keyDigest") byte[] keyDigest,
                 @Param("inputDigest") byte[] inputDigest);

    @Query("select k from ReportSubmissionKeyEntity k join fetch k.report where k.id = :id and k.live = true")
    Optional<ReportSubmissionKeyEntity> findLive(@Param("id") SubmissionKeyId id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select k from ReportSubmissionKeyEntity k where k.id = :id")
    ReportSubmissionKeyEntity currentReservation(@Param("id") SubmissionKeyId id);
}
