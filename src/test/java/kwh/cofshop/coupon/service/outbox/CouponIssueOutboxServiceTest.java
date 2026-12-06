package kwh.cofshop.coupon.service.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import kwh.cofshop.coupon.messaging.CouponIssueEventPublisher;
import kwh.cofshop.coupon.messaging.CouponIssueEventMessage;
import kwh.cofshop.coupon.repository.outbox.entity.CouponIssueOutboxEvent;
import kwh.cofshop.coupon.repository.outbox.entity.CouponIssueOutboxStatus;
import kwh.cofshop.coupon.repository.outbox.CouponIssueOutboxRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static kwh.cofshop.coupon.repository.outbox.entity.CouponIssueOutboxStatus.FAILED;
import static kwh.cofshop.coupon.repository.outbox.entity.CouponIssueOutboxStatus.PENDING;
import static kwh.cofshop.coupon.repository.outbox.entity.CouponIssueOutboxStatus.SENT;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CouponIssueOutboxServiceTest {

    @Mock
    private CouponIssueOutboxRepository outboxRepository;

    @Mock
    private CouponIssueEventPublisher eventPublisher;

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks
    private CouponIssueOutboxService outboxService;

    @Test
    @DisplayName("enqueueCouponIssued")
    void enqueueCouponIssued() {
        outboxService.enqueueCouponIssued(11L, 1L, 5L);

        ArgumentCaptor<CouponIssueOutboxEvent> captor = ArgumentCaptor.forClass(CouponIssueOutboxEvent.class);
        verify(outboxRepository).save(captor.capture());
        CouponIssueOutboxEvent event = captor.getValue();
        assertThat(event.getStatus()).isEqualTo(CouponIssueOutboxStatus.PENDING);
        assertThat(event.getMemberCouponId()).isEqualTo(11L);
        assertThat(event.getMemberId()).isEqualTo(1L);
        assertThat(event.getCouponId()).isEqualTo(5L);
        assertThat(event.getPayload()).contains("\"memberCouponId\":11");
    }

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(outboxService, "confirmTimeoutMs", 1000L);
        ReflectionTestUtils.setField(outboxService, "leaseSeconds", 60L);
    }

    @Test
    @DisplayName("발행: 브로커 확인을 받은 이벤트만 같은 시도 토큰으로 SENT 기록")
    void publishPendingEvents_marksSentOnlyAfterConfirm() {
        CouponIssueOutboxEvent event = claimed(99L);
        when(eventPublisher.publish(any(CouponIssueEventMessage.class)))
                .thenReturn(CompletableFuture.completedFuture(null));
        when(outboxRepository.markSent(eq(99L), anyString(), any(LocalDateTime.class), eq(SENT), eq(PENDING)))
                .thenReturn(1);

        int result = outboxService.publishPendingEvents(10, 5);

        assertThat(result).isEqualTo(1);
        verify(eventPublisher).publish(new CouponIssueEventMessage(99L, 11L, 1L, 5L));
        ArgumentCaptor<String> claimToken = ArgumentCaptor.forClass(String.class);
        verify(outboxRepository).claim(eq(List.of(99L)), claimToken.capture(), any(), eq(PENDING), any());
        verify(outboxRepository).markSent(eq(99L), eq(claimToken.getValue()), any(), eq(SENT), eq(PENDING));
        verify(outboxRepository, never()).markFailed(any(), any(), any(), anyInt(), any(), any());
        assertThat(event.getId()).isEqualTo(99L);
    }

    @Test
    @DisplayName("발행: 브로커 거부·반환으로 실패하면 실패 횟수만 올리고 SENT로 바꾸지 않음")
    void publishPendingEvents_recordsFailureWhenBrokerRejects() {
        claimed(100L);
        when(eventPublisher.publish(any(CouponIssueEventMessage.class)))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("returned: NO_ROUTE")));

        int result = outboxService.publishPendingEvents(10, 3);

        assertThat(result).isZero();
        verify(outboxRepository).markFailed(eq(100L), anyString(), contains("NO_ROUTE"), eq(3), eq(FAILED), eq(PENDING));
        verify(outboxRepository, never()).markSent(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("발행: 전송 자체가 예외면 실패로 기록")
    void publishPendingEvents_recordsFailureWhenSendThrows() {
        claimed(101L);
        when(eventPublisher.publish(any(CouponIssueEventMessage.class))).thenThrow(new RuntimeException("connection refused"));

        assertThat(outboxService.publishPendingEvents(10, 5)).isZero();

        verify(outboxRepository).markFailed(eq(101L), anyString(), contains("connection refused"), eq(5), eq(FAILED), eq(PENDING));
    }

    @Test
    @DisplayName("발행: 확인이 시간 안에 오지 않으면 불확실한 결과로 보고 재시도 대상으로 남김")
    void publishPendingEvents_recordsFailureOnConfirmTimeout() {
        ReflectionTestUtils.setField(outboxService, "confirmTimeoutMs", 50L);
        claimed(102L);
        when(eventPublisher.publish(any(CouponIssueEventMessage.class))).thenReturn(new CompletableFuture<>());

        assertThat(outboxService.publishPendingEvents(10, 5)).isZero();

        verify(outboxRepository).markFailed(eq(102L), anyString(), contains("timed out"), eq(5), eq(FAILED), eq(PENDING));
        verify(outboxRepository, never()).markSent(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("발행: 선점이 만료돼 다른 시도가 가져간 행은 늦은 성공이 덮어쓰지 않음")
    void publishPendingEvents_ignoresStaleAttempt() {
        claimed(103L);
        when(eventPublisher.publish(any(CouponIssueEventMessage.class)))
                .thenReturn(CompletableFuture.completedFuture(null));
        when(outboxRepository.markSent(eq(103L), anyString(), any(), eq(SENT), eq(PENDING))).thenReturn(0);

        assertThat(outboxService.publishPendingEvents(10, 5)).isZero();
    }

    @Test
    @DisplayName("발행: 선점에 실패하면 아무것도 보내지 않음")
    void publishPendingEvents_skipsWhenClaimLost() {
        when(outboxRepository.findClaimableIds(eq(PENDING), any(LocalDateTime.class), any(Pageable.class)))
                .thenReturn(List.of(104L));
        when(outboxRepository.claim(any(), anyString(), any(), eq(PENDING), any())).thenReturn(0);

        assertThat(outboxService.publishPendingEvents(10, 5)).isZero();

        verify(eventPublisher, never()).publish(any());
    }

    private CouponIssueOutboxEvent claimed(Long id) {
        CouponIssueOutboxEvent event = CouponIssueOutboxEvent.pending(11L, 1L, 5L,
                "{\"memberCouponId\":11,\"memberId\":1,\"couponId\":5}");
        ReflectionTestUtils.setField(event, "id", id);
        when(outboxRepository.findClaimableIds(eq(PENDING), any(LocalDateTime.class), any(Pageable.class)))
                .thenReturn(List.of(id));
        when(outboxRepository.claim(eq(List.of(id)), anyString(), any(LocalDateTime.class), eq(PENDING), any(LocalDateTime.class)))
                .thenReturn(1);
        when(outboxRepository.findByAttemptTokenOrderByIdAsc(anyString())).thenReturn(List.of(event));
        return event;
    }

    @Test
    @DisplayName("발행 완료 행 정리: 기준 시각 이전의 SENT 행만 삭제")
    void deleteSentEventsBefore() {
        LocalDateTime cutoff = LocalDateTime.now().minusDays(7);
        when(outboxRepository.findIdsPublishedBefore(CouponIssueOutboxStatus.SENT, cutoff, PageRequest.of(0, 2)))
                .thenReturn(List.of(1L, 2L));

        assertThat(outboxService.deleteSentEventsBefore(cutoff, 2)).isEqualTo(2);

        verify(outboxRepository).deleteAllByIdInBatch(List.of(1L, 2L));
    }

    @Test
    @DisplayName("발행 완료 행 정리: 대상이 없으면 삭제하지 않음")
    void deleteSentEventsBefore_empty() {
        when(outboxRepository.findIdsPublishedBefore(any(), any(), any())).thenReturn(List.of());

        assertThat(outboxService.deleteSentEventsBefore(LocalDateTime.now(), 10)).isZero();

        verify(outboxRepository, never()).deleteAllByIdInBatch(any());
    }
}
