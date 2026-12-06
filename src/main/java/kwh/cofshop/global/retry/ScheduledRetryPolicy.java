package kwh.cofshop.global.retry;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * 실패한 대상의 다음 시도 시각을 지수 백오프로 정한다.
 * 한도에 도달한 대상은 자동 재시도에서 빠지고 운영 확인 대상으로 남는다.
 */
@Component
public class ScheduledRetryPolicy {

    private final Duration baseDelay;
    private final Duration maxDelay;
    private final int maxAttempts;

    public ScheduledRetryPolicy(
            @Value("${scheduler.retry.base-delay-seconds:60}") long baseDelaySeconds,
            @Value("${scheduler.retry.max-delay-seconds:3600}") long maxDelaySeconds,
            @Value("${scheduler.retry.max-attempts:10}") int maxAttempts) {
        this.baseDelay = Duration.ofSeconds(Math.max(baseDelaySeconds, 1L));
        this.maxDelay = Duration.ofSeconds(Math.max(maxDelaySeconds, this.baseDelay.getSeconds()));
        this.maxAttempts = Math.max(maxAttempts, 1);
    }

    public int maxAttempts() {
        return maxAttempts;
    }

    LocalDateTime nextRetryAt(int failureCount, LocalDateTime now) {
        int exponent = Math.min(Math.max(failureCount - 1, 0), 30);
        long delaySeconds = baseDelay.getSeconds() << exponent;
        if (delaySeconds <= 0 || delaySeconds > maxDelay.getSeconds()) {
            delaySeconds = maxDelay.getSeconds();
        }
        return now.plusSeconds(delaySeconds);
    }
}
