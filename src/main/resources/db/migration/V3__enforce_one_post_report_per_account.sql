-- Stop before changing the schema if legacy reports cannot be mapped to a single reason.
CREATE TEMPORARY TABLE report_migration_reason_count (
  reason_count BIGINT NOT NULL CHECK (reason_count = 1)
);

INSERT INTO report_migration_reason_count (reason_count)
SELECT COUNT(pick.id)
FROM report r
LEFT JOIN report_reason_pick pick ON pick.report_id = r.id
GROUP BY r.id
HAVING COUNT(pick.id) <> 1
LIMIT 1;

DROP TEMPORARY TABLE report_migration_reason_count;

ALTER TABLE report
  ADD COLUMN reported_post_uuid CHAR(36)
    GENERATED ALWAYS AS (CASE WHEN target_type = 'POST' THEN target_uuid END) STORED,
  ADD UNIQUE KEY uk_report_post_once (reporter_uuid, reported_post_uuid);
