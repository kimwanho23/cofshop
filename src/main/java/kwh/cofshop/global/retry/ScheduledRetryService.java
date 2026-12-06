package kwh.cofshop.global.retry;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 스케줄러가 대상 하나를 처리한 결과를 기록한다.
 * 실패 기록과 성공 정리는 대상 처리 트랜잭션과 분리해 처리 실패가 롤백돼도 남는다.
 * 같은 작업의 스케줄러는 분산 락으로 한 번에 하나만 실행된다고 가정한다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ScheduledRetryService {

    private final ScheduledRetryRepository scheduledRetryRepository;
    private final ScheduledRetryPolicy scheduledRetryPolicy;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ScheduledRetryOutcome recordFailure(ScheduledRetryTask taskType, Long targetId, Throwable error) {
        LocalDateTime now = LocalDateTime.now();
        ScheduledRetry retry = scheduledRetryRepository.findById(new ScheduledRetry.Key(taskType, targetId))
                .orElseGet(() -> ScheduledRetry.first(taskType, targetId));
        int nextFailureCount = retry.getFailureCount() + 1;
        retry.recordFailure(describe(error), scheduledRetryPolicy.nextRetryAt(nextFailureCount, now), now);
        scheduledRetryRepository.save(retry);

        boolean exhausted = retry.isExhausted(scheduledRetryPolicy.maxAttempts());
        if (exhausted) {
            log.error("[ScheduledRetry] 재시도 한도 도달 - 운영 확인 필요 task={}, targetId={}, failures={}",
                    taskType, targetId, retry.getFailureCount());
        }
        return new ScheduledRetryOutcome(retry.getFailureCount(), retry.getNextRetryAt(), exhausted);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void clear(ScheduledRetryTask taskType, Long targetId) {
        scheduledRetryRepository.deleteByKey(taskType, targetId);
    }

    @Transactional(readOnly = true)
    public long countExhausted(ScheduledRetryTask taskType) {
        return scheduledRetryRepository.countByTaskTypeAndFailureCountGreaterThanEqual(
                taskType, scheduledRetryPolicy.maxAttempts());
    }

    private static String describe(Throwable error) {
        if (error == null) {
            return null;
        }
        String message = error.getMessage();
        return message == null ? error.getClass().getName() : error.getClass().getSimpleName() + ": " + message;
    }

    public record ScheduledRetryOutcome(int failureCount, LocalDateTime nextRetryAt, boolean exhausted) {
    }
}
