CREATE TABLE report_submission_key (
  reporter_uuid CHAR(36) NOT NULL,
  key_digest    BINARY(32) NOT NULL,
  input_digest  BINARY(32) NOT NULL,
  report_id     BIGINT NULL,
  expires_at    DATETIME(6) NULL,
  PRIMARY KEY (reporter_uuid, key_digest),
  KEY idx_submission_expiry (expires_at),
  CONSTRAINT fk_submission_report FOREIGN KEY (report_id) REFERENCES report (id)
) ENGINE=InnoDB COMMENT='POST /api/reports 접수 요청의 멱등 키';
