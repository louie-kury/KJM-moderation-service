INSERT INTO report_reason (uuid, target_type, code, name, active)
SELECT UUID(), 'POST', reasons.code, reasons.name, 1
FROM (
  SELECT 'ABUSE' AS code, '욕설·비방' AS name
  UNION ALL SELECT 'SEXUAL_CONTENT', '음란물'
  UNION ALL SELECT 'SPAM', '광고·도배'
  UNION ALL SELECT 'PERSONAL_INFORMATION', '개인정보 노출'
  UNION ALL SELECT 'OTHER', '기타'
) reasons
WHERE NOT EXISTS (
  SELECT 1 FROM report_reason existing
  WHERE existing.target_type = 'POST' AND existing.code = reasons.code
);
