-- 쿠폰 outbox 발행 선점. 시도 토큰이 같은 시도만 결과를 기록하고, 만료된 선점은 다른 시도가 다시 가져간다
ALTER TABLE coupon_issue_outbox
    ADD COLUMN attempt_token varchar(36) NULL,
    ADD COLUMN lease_expires_at datetime(6) NULL;

CREATE INDEX idx_coupon_outbox_attempt_token ON coupon_issue_outbox (attempt_token);
