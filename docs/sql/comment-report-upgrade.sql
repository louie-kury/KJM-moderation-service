-- Team DB review candidate. Apply after the member-report schema update.
-- Select only the moderation database, pause report writes and stop on the first SQL error.
-- If ALTER already succeeded, verify its definition before resuming at the reason INSERT.

CREATE TEMPORARY TABLE moderation_comment_report_preflight (
  ready TINYINT NOT NULL CHECK (ready = 1)
);

INSERT INTO moderation_comment_report_preflight (ready)
SELECT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'report'
      AND column_name = 'context_post_uuid'
)
AND NOT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'report'
      AND column_name = 'reported_comment_uuid'
)
AND NOT EXISTS (
    SELECT 1 FROM report
    WHERE target_type = 'COMMENT' AND context_post_uuid IS NULL
)
AND NOT EXISTS (
    SELECT 1 FROM report WHERE target_type = 'COMMENT'
    GROUP BY reporter_uuid, target_uuid
    HAVING COUNT(*) > 1
);

DROP TEMPORARY TABLE moderation_comment_report_preflight;

ALTER TABLE report
  ADD COLUMN reported_comment_uuid CHAR(36) GENERATED ALWAYS AS (
    CASE WHEN target_type = 'COMMENT' THEN target_uuid END
  ) STORED,
  ADD UNIQUE KEY uk_report_comment_once (reporter_uuid, reported_comment_uuid),
  ADD CONSTRAINT chk_report_comment_context CHECK (
    target_type <> 'COMMENT' OR context_post_uuid IS NOT NULL
  );

INSERT INTO report_reason (uuid, target_type, code, name, active)
SELECT UUID(), 'COMMENT', reasons.code, reasons.name, 1
FROM (
  SELECT 'ABUSE' AS code, '욕설·비방' AS name
  UNION ALL SELECT 'SEXUAL_CONTENT', '음란물'
  UNION ALL SELECT 'SPAM', '광고·도배'
  UNION ALL SELECT 'PERSONAL_INFORMATION', '개인정보 노출'
  UNION ALL SELECT 'OTHER', '기타'
) reasons
WHERE NOT EXISTS (
  SELECT 1 FROM report_reason existing
  WHERE existing.target_type = 'COMMENT' AND existing.code = reasons.code
);
