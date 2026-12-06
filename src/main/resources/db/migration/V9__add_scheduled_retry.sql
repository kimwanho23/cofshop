-- 스케줄러 대상별 실패 횟수와 다음 시도 시각. 계속 실패하는 대상이 배치 앞자리를 막지 않게 한다
CREATE TABLE scheduled_retry (
    task_type enum ('APPROVED_REFUND','ORDER_AUTO_CANCEL','TEMP_FILE_CLEANUP') NOT NULL,
    target_id bigint NOT NULL,
    failure_count int NOT NULL,
    next_retry_at datetime(6) NOT NULL,
    last_error varchar(500),
    updated_at datetime(6) NOT NULL,
    PRIMARY KEY (task_type, target_id)
) ENGINE=InnoDB;

CREATE INDEX idx_scheduled_retry_task_failure ON scheduled_retry (task_type, failure_count);
