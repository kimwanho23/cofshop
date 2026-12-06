package kwh.cofshop.payment.scheduler;

import kwh.cofshop.global.annotation.DistributedLock;
import kwh.cofshop.global.retry.ScheduledRetryService;
import kwh.cofshop.global.retry.ScheduledRetryTask;
import kwh.cofshop.order.api.OrderRefundPort;
import kwh.cofshop.payment.service.ApprovedRefundExecutor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Component
@RequiredArgsConstructor
@Slf4j
public class ApprovedRefundRetryScheduler {

    private final OrderRefundPort orderRefundPort;
    private final ApprovedRefundExecutor approvedRefundExecutor;
    private final ScheduledRetryService scheduledRetryService;

    @Value("${payment.refund.approved-retry.grace-minutes:5}")
    private long graceMinutes;

    @Value("${payment.refund.approved-retry.batch-size:20}")
    private int batchSize;

    @Scheduled(fixedDelayString = "${payment.refund.approved-retry.fixed-delay-ms:300000}")
    @DistributedLock(keyName = "'refund:approved:retry'", waitTime = 0, skipIfLocked = true, timeUnit = TimeUnit.MINUTES)
    public void retryApprovedRefunds() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime approvedBefore = now.minusMinutes(Math.max(graceMinutes, 0L));
        // 실패한 건은 다음 시도 시각까지 빠지므로 지속 실패 건이 배치를 채워도 뒤 환불이 처리된다
        List<Long> orderIds = orderRefundPort.findRetryDueApprovedRefundOrderIds(
                approvedBefore, now, Math.max(batchSize, 1));

        for (Long orderId : orderIds) {
            try {
                approvedRefundExecutor.execute(orderId);
                log.info("[ApprovedRefund] 재시도 성공 orderId={}", orderId);
            } catch (Exception e) {
                log.error("[ApprovedRefund] 재시도 실패 orderId={}", orderId, e);
                recordFailure(orderId, e);
                continue;
            }
            clearFailure(orderId);
        }
    }

    private void recordFailure(Long orderId, Exception cause) {
        try {
            scheduledRetryService.recordFailure(ScheduledRetryTask.APPROVED_REFUND, orderId, cause);
        } catch (RuntimeException e) {
            log.error("[ApprovedRefund] 실패 기록 저장 실패 orderId={}", orderId, e);
        }
    }

    private void clearFailure(Long orderId) {
        try {
            scheduledRetryService.clear(ScheduledRetryTask.APPROVED_REFUND, orderId);
        } catch (RuntimeException e) {
            log.warn("[ApprovedRefund] 실패 기록 정리 실패 orderId={}", orderId, e);
        }
    }
}
