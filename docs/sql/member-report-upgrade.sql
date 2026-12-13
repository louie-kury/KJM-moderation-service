-- Team DB review candidate. Select only the moderation database before execution.
-- Apply to the POST-report schema after taking a backup and pausing report writes.
-- Stop on the first SQL error. If ALTER already succeeded, verify its definition
-- and resume at the reason INSERT (which can be rerun).

CREATE TEMPORARY TABLE moderation_member_report_preflight (
  ready TINYINT NOT NULL CHECK (ready = 1)
);

INSERT INTO moderation_member_report_preflight (ready)
SELECT EXISTS (
    SELECT 1 FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'report'
      AND index_name = 'uk_report_post_once' AND non_unique = 0
)
AND NOT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'report'
      AND column_name IN ('context_post_uuid', 'reported_member_uuid', 'member_context_key')
)
AND NOT EXISTS (
    SELECT 1 FROM report
    WHERE target_type IN ('CAREGIVER', 'VETERINARIAN')
    GROUP BY reporter_uuid, target_uuid
    HAVING COUNT(*) > 1
);

DROP TEMPORARY TABLE moderation_member_report_preflight;

ALTER TABLE report
  ADD COLUMN context_post_uuid CHAR(36) NULL,
  ADD COLUMN reported_member_uuid CHAR(36) GENERATED ALWAYS AS (
    CASE WHEN target_type IN ('CAREGIVER', 'VETERINARIAN') THEN target_uuid END
  ) STORED,
  ADD COLUMN member_context_key CHAR(36) GENERATED ALWAYS AS (
    CASE WHEN target_type IN ('CAREGIVER', 'VETERINARIAN') THEN COALESCE(context_post_uuid, '') END
  ) STORED,
  ADD UNIQUE KEY uk_report_member_once (reporter_uuid, reported_member_uuid, member_context_key);

INSERT INTO report_reason (uuid, target_type, code, name, active)
SELECT UUID(), 'MEMBER', reasons.code, reasons.name, 1
FROM (
  SELECT 'ABUSE' AS code, '욕설·비방' AS name
  UNION ALL SELECT 'SEXUAL_CONTENT', '음란물'
  UNION ALL SELECT 'SPAM', '광고·도배'
  UNION ALL SELECT 'PERSONAL_INFORMATION', '개인정보 노출'
  UNION ALL SELECT 'OTHER', '기타'
) reasons
WHERE NOT EXISTS (
  SELECT 1 FROM report_reason existing
  WHERE existing.target_type = 'MEMBER' AND existing.code = reasons.code
);
