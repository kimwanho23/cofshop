package kwh.cofshop.global.retry;

// 실패 시 다음 시도 시각을 따로 관리하는 스케줄러 작업 종류
public enum ScheduledRetryTask {
    ORDER_AUTO_CANCEL,
    APPROVED_REFUND,
    TEMP_FILE_CLEANUP
}
