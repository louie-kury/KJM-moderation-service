-- Test setup mirrors the moderation schema and default reasons in the team SQL.

CREATE TABLE report_reason (
  id          BIGINT       NOT NULL AUTO_INCREMENT,
  uuid        CHAR(36)     NOT NULL,
  target_type VARCHAR(30)  NOT NULL,
  code        VARCHAR(50)  NOT NULL,
  name        VARCHAR(100) NOT NULL,
  active      TINYINT(1)   NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_reason_uuid (uuid),
  UNIQUE KEY uk_reason_code (target_type, code),
  KEY idx_reason_active (target_type, active)
) ENGINE=InnoDB COMMENT='신고 사유 코드';

CREATE TABLE report (
  id                   BIGINT       NOT NULL AUTO_INCREMENT,
  uuid                 CHAR(36)     NOT NULL,
  reporter_uuid        CHAR(36)     NOT NULL,
  reporter_type        VARCHAR(20)  NULL,
  target_uuid          CHAR(36)     NOT NULL,
  target_type          VARCHAR(30)  NOT NULL,
  content              VARCHAR(2000) NOT NULL,
  status               VARCHAR(20)  NOT NULL,
  reviewer_admin_uuid  CHAR(36)     NULL,
  resolution_note      VARCHAR(2000) NULL,
  created_at           DATETIME     NOT NULL,
  reviewed_at          DATETIME     NULL,
  context_post_uuid    CHAR(36)     NULL,
  reported_member_uuid CHAR(36)
    GENERATED ALWAYS AS (CASE WHEN target_type IN ('CAREGIVER', 'VETERINARIAN') THEN target_uuid END) STORED,
  member_context_key   CHAR(36)
    GENERATED ALWAYS AS (CASE WHEN target_type IN ('CAREGIVER', 'VETERINARIAN') THEN COALESCE(context_post_uuid, '') END) STORED,
  reported_comment_uuid CHAR(36)
    GENERATED ALWAYS AS (CASE WHEN target_type = 'COMMENT' THEN target_uuid END) STORED,
  reported_post_uuid   CHAR(36)
    GENERATED ALWAYS AS (CASE WHEN target_type = 'POST' THEN target_uuid END) STORED,
  PRIMARY KEY (id),
  UNIQUE KEY uk_report_uuid (uuid),
  UNIQUE KEY uk_report_post_once (reporter_uuid, reported_post_uuid),
  UNIQUE KEY uk_report_comment_once (reporter_uuid, reported_comment_uuid),
  UNIQUE KEY uk_report_member_once (reporter_uuid, reported_member_uuid, member_context_key),
  KEY idx_report_status_created (status, created_at),
  KEY idx_report_target (target_type, target_uuid),
  KEY idx_report_reporter (reporter_uuid, created_at),
  CONSTRAINT chk_report_reporter CHECK (reporter_type IN ('CAREGIVER', 'VETERINARIAN')),
  CONSTRAINT chk_report_target CHECK (target_type IN ('CAREGIVER', 'VETERINARIAN', 'POST', 'COMMENT')),
  CONSTRAINT chk_report_comment_context CHECK (target_type <> 'COMMENT' OR context_post_uuid IS NOT NULL),
  CONSTRAINT chk_report_status CHECK (status IN ('RECEIVED', 'IN_PROGRESS', 'COMPLETED'))
) ENGINE=InnoDB COMMENT='신고. 대상은 type + uuid 이며 FK 없음';

CREATE TABLE report_reason_pick (
  id               BIGINT NOT NULL AUTO_INCREMENT,
  report_id        BIGINT NOT NULL,
  report_reason_id BIGINT NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_report_reason_pick (report_id, report_reason_id),
  UNIQUE KEY uk_pick_report (report_id),
  KEY idx_report_reason_pick_reason (report_reason_id),
  CONSTRAINT fk_pick_report FOREIGN KEY (report_id) REFERENCES report (id),
  CONSTRAINT fk_pick_reason FOREIGN KEY (report_reason_id) REFERENCES report_reason (id)
) ENGINE=InnoDB COMMENT='신고-사유 N:M';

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

CREATE TABLE outbox (
  id             BIGINT       NOT NULL AUTO_INCREMENT,
  event_id       CHAR(36)     NOT NULL,
  event_type     VARCHAR(100) NOT NULL,
  aggregate_uuid CHAR(36)     NOT NULL,
  payload        JSON         NOT NULL,
  occurred_at    DATETIME(6)  NOT NULL,
  published_at   DATETIME(6)  NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_outbox_event (event_id),
  KEY idx_outbox_unpublished (published_at, id)
) ENGINE=InnoDB COMMENT='moderation 트랜잭셔널 아웃박스';

INSERT INTO report_reason (uuid, target_type, code, name, active) VALUES
('rr000000-0000-4000-8000-000000000001', 'POST', 'SPAM', '스팸', 1),
('rr000000-0000-4000-8000-000000000002', 'POST', 'ABUSE', '욕설', 1),
(UUID(), 'POST', 'SEXUAL_CONTENT', '음란물', 1),
(UUID(), 'POST', 'PERSONAL_INFORMATION', '개인정보 노출', 1),
(UUID(), 'POST', 'OTHER', '기타', 1);

INSERT INTO report_reason (uuid, target_type, code, name, active) VALUES
(UUID(), 'MEMBER', 'SPAM', '스팸', 1),
(UUID(), 'MEMBER', 'ABUSE', '욕설', 1),
(UUID(), 'MEMBER', 'SEXUAL_CONTENT', '음란물', 1),
(UUID(), 'MEMBER', 'PERSONAL_INFORMATION', '개인정보 노출', 1),
(UUID(), 'MEMBER', 'OTHER', '기타', 1);
