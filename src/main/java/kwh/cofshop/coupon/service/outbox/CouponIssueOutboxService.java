package kwh.cofshop.coupon.service.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import kwh.cofshop.coupon.messaging.CouponIssueEventPublisher;
import kwh.cofshop.coupon.messaging.CouponIssueEventMessage;
import kwh.cofshop.coupon.repository.outbox.entity.CouponIssueOutboxEvent;
import kwh.cofshop.coupon.repository.outbox.entity.CouponIssueOutboxStatus;
import kwh.cofshop.coupon.repository.outbox.CouponIssueOutboxRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Service
@RequiredArgsConstructor
@Slf4j
public class CouponIssueOutboxService {

    private final CouponIssueOutboxRepository outboxRepository;
    private final CouponIssueEventPublisher eventPublisher;
    private final ObjectMapper objectMapper;

    private static final int MAX_ERROR_LENGTH = 500;

    @Value("${coupon.outbox.lease-seconds:60}")
    private long leaseSeconds;

    @Value("${coupon.outbox.confirm-timeout-ms:10000}")
    private long confirmTimeoutMs;

    @Transactional
    public void enqueueCouponIssued(Long memberCouponId, Long memberId, Long couponId) {
        String payload = serialize(new CouponIssuePayload(memberCouponId, memberId, couponId));
        CouponIssueOutboxEvent event = CouponIssueOutboxEvent.pending(memberCouponId, memberId, couponId, payload);
        outboxRepository.save(event);
    }

    /**
     * 트랜잭션 없이 실행한다. 선점과 결과 기록은 각각 짧은 DB 트랜잭션이고,
     * 브로커 확인을 기다리는 동안에는 DB 트랜잭션을 열어두지 않는다.
     * 브로커가 ACK했고 라우팅 실패로 되돌아오지 않은 이벤트만 SENT가 된다.
     * 거부·반환·시간 초과는 실패 횟수를 올리고 같은 이벤트 ID로 다음 주기에 다시 발행한다.
     */
    public int publishPendingEvents(int batchSize, int maxRetryCount) {
        int safeBatchSize = Math.max(1, batchSize);
        int safeMaxRetryCount = Math.max(1, maxRetryCount);
        long safeConfirmTimeoutMs = Math.max(1L, confirmTimeoutMs);
        // 선점은 확인 대기보다 충분히 길어야 대기 중인 행을 다른 시도가 가져가지 않는다
        long safeLeaseSeconds = Math.max(leaseSeconds, (safeConfirmTimeoutMs / 1000L + 1L) * 2L);

        LocalDateTime now = LocalDateTime.now();
        List<Long> candidateIds = outboxRepository.findClaimableIds(
                CouponIssueOutboxStatus.PENDING, now, PageRequest.of(0, safeBatchSize));
        if (candidateIds.isEmpty()) {
            return 0;
        }

        String attemptToken = UUID.randomUUID().toString();
        int claimed = outboxRepository.claim(candidateIds, attemptToken, now.plusSeconds(safeLeaseSeconds),
                CouponIssueOutboxStatus.PENDING, now);
        if (claimed == 0) {
            return 0;
        }

        List<CouponIssueOutboxEvent> events = outboxRepository.findByAttemptTokenOrderByIdAsc(attemptToken);
        List<PublishAttempt> attempts = new ArrayList<>(events.size());
        for (CouponIssueOutboxEvent event : events) {
            attempts.add(new PublishAttempt(event.getId(), sendQuietly(event)));
        }

        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(safeConfirmTimeoutMs);
        int successCount = 0;
        for (PublishAttempt attempt : attempts) {
            String error = awaitConfirm(attempt.result(), deadlineNanos);
            if (recordResult(attempt.eventId(), attemptToken, error, safeMaxRetryCount)) {
                successCount++;
            }
        }
        return successCount;
    }

    // 발행 실패(FAILED) 행은 원인 확인을 위해 남긴다
    @Transactional
    public int deleteSentEventsBefore(LocalDateTime cutoff, int batchSize) {
        List<Long> ids = outboxRepository.findIdsPublishedBefore(
                CouponIssueOutboxStatus.SENT,
                cutoff,
                PageRequest.of(0, Math.max(1, batchSize))
        );
        if (ids.isEmpty()) {
            return 0;
        }
        outboxRepository.deleteAllByIdInBatch(ids);
        return ids.size();
    }

    private CompletableFuture<Void> sendQuietly(CouponIssueOutboxEvent event) {
        try {
            CouponIssuePayload payload = deserialize(event.getPayload());
            return eventPublisher.publish(new CouponIssueEventMessage(
                    event.getId(),
                    payload.memberCouponId(),
                    payload.memberId(),
                    payload.couponId()
            ));
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    // 성공이면 null, 실패면 기록할 사유를 돌려준다
    private String awaitConfirm(CompletableFuture<Void> result, long deadlineNanos) {
        try {
            result.get(Math.max(0L, deadlineNanos - System.nanoTime()), TimeUnit.NANOSECONDS);
            return null;
        } catch (TimeoutException e) {
            return "broker confirm timed out";
        } catch (ExecutionException e) {
            return describe(e.getCause() == null ? e : e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "interrupted while waiting for broker confirm";
        }
    }

    // 결과 기록이 실패해도 선점 만료 후 다시 발행되므로 다음 이벤트 처리를 계속한다
    private boolean recordResult(Long eventId, String attemptToken, String error, int maxRetryCount) {
        try {
            if (error == null) {
                int updated = outboxRepository.markSent(eventId, attemptToken, LocalDateTime.now(),
                        CouponIssueOutboxStatus.SENT, CouponIssueOutboxStatus.PENDING);
                if (updated == 0) {
                    log.warn("[CouponOutbox] stale attempt ignored eventId={}", eventId);
                }
                return updated == 1;
            }
            int updated = outboxRepository.markFailed(eventId, attemptToken, truncate(error), maxRetryCount,
                    CouponIssueOutboxStatus.FAILED, CouponIssueOutboxStatus.PENDING);
            log.warn("[CouponOutbox] publish failed eventId={}, recorded={}, error={}", eventId, updated == 1, error);
            return false;
        } catch (RuntimeException e) {
            log.error("[CouponOutbox] failed to record publish result eventId={}", eventId, e);
            return false;
        }
    }

    private static String describe(Throwable error) {
        String message = error.getMessage();
        return message == null ? error.getClass().getSimpleName() : error.getClass().getSimpleName() + ": " + message;
    }

    private static String truncate(String value) {
        if (value == null || value.length() <= MAX_ERROR_LENGTH) {
            return value;
        }
        return value.substring(0, MAX_ERROR_LENGTH);
    }

    private String serialize(CouponIssuePayload payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize coupon outbox payload", e);
        }
    }

    private CouponIssuePayload deserialize(String payload) {
        try {
            return objectMapper.readValue(payload, CouponIssuePayload.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to deserialize coupon outbox payload", e);
        }
    }

    private record CouponIssuePayload(Long memberCouponId, Long memberId, Long couponId) {
    }

    private record PublishAttempt(Long eventId, CompletableFuture<Void> result) {
    }
}
