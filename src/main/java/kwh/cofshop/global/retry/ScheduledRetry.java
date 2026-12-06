package kwh.cofshop.global.retry;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.LocalDateTime;

// 스케줄러 대상별 실패 횟수와 다음 시도 시각. 성공하면 행을 지운다
@Entity
@Table(name = "scheduled_retry")
@IdClass(ScheduledRetry.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ScheduledRetry {

    private static final int MAX_ERROR_LENGTH = 500;

    @Id
    @Enumerated(EnumType.STRING)
    @Column(name = "task_type", nullable = false)
    private ScheduledRetryTask taskType;

    @Id
    @Column(name = "target_id", nullable = false)
    private Long targetId;

    @Column(name = "failure_count", nullable = false)
    private int failureCount;

    @Column(name = "next_retry_at", nullable = false)
    private LocalDateTime nextRetryAt;

    @Column(name = "last_error", length = MAX_ERROR_LENGTH)
    private String lastError;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    static ScheduledRetry first(ScheduledRetryTask taskType, Long targetId) {
        ScheduledRetry retry = new ScheduledRetry();
        retry.taskType = taskType;
        retry.targetId = targetId;
        return retry;
    }

    void recordFailure(String error, LocalDateTime nextRetryAt, LocalDateTime now) {
        this.failureCount++;
        this.nextRetryAt = nextRetryAt;
        this.lastError = truncate(error);
        this.updatedAt = now;
    }

    public boolean isExhausted(int maxAttempts) {
        return failureCount >= maxAttempts;
    }

    private static String truncate(String error) {
        if (error == null || error.length() <= MAX_ERROR_LENGTH) {
            return error;
        }
        return error.substring(0, MAX_ERROR_LENGTH);
    }

    @Getter
    @NoArgsConstructor
    @EqualsAndHashCode
    public static class Key implements Serializable {
        private ScheduledRetryTask taskType;
        private Long targetId;

        public Key(ScheduledRetryTask taskType, Long targetId) {
            this.taskType = taskType;
            this.targetId = targetId;
        }
    }
}
