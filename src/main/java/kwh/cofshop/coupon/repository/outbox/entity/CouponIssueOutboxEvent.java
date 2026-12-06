package kwh.cofshop.coupon.repository.outbox.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import kwh.cofshop.global.domain.BaseTimeEntity;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(
        name = "coupon_issue_outbox",
        indexes = {
                @Index(name = "idx_coupon_outbox_status_id", columnList = "status,coupon_issue_outbox_id"),
                @Index(name = "idx_coupon_outbox_attempt_token", columnList = "attempt_token")
        }
)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CouponIssueOutboxEvent extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "coupon_issue_outbox_id")
    private Long id;

    @Column(nullable = false)
    private Long memberCouponId;

    @Column(nullable = false)
    private Long memberId;

    @Column(nullable = false)
    private Long couponId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private CouponIssueOutboxStatus status;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String payload;

    @Column(nullable = false)
    private int retryCount;

    @Column(length = 500)
    private String lastError;

    private LocalDateTime publishedAt;

    // 발행을 선점한 시도의 식별자. 이 값이 같은 시도만 결과를 기록할 수 있다
    @Column(name = "attempt_token", length = 36)
    private String attemptToken;

    // 선점 만료 시각. 발행 중 프로세스가 종료돼도 이 시각이 지나면 다른 시도가 다시 선점한다
    @Column(name = "lease_expires_at")
    private LocalDateTime leaseExpiresAt;

    @Builder
    private CouponIssueOutboxEvent(Long id,
                                   Long memberCouponId,
                                   Long memberId,
                                   Long couponId,
                                   CouponIssueOutboxStatus status,
                                   String payload,
                                   int retryCount,
                                   String lastError,
                                   LocalDateTime publishedAt,
                                   String attemptToken,
                                   LocalDateTime leaseExpiresAt) {
        this.id = id;
        this.memberCouponId = memberCouponId;
        this.memberId = memberId;
        this.couponId = couponId;
        this.status = status;
        this.payload = payload;
        this.retryCount = retryCount;
        this.lastError = lastError;
        this.publishedAt = publishedAt;
        this.attemptToken = attemptToken;
        this.leaseExpiresAt = leaseExpiresAt;
    }

    public static CouponIssueOutboxEvent pending(Long memberCouponId, Long memberId, Long couponId, String payload) {
        return CouponIssueOutboxEvent.builder()
                .memberCouponId(memberCouponId)
                .memberId(memberId)
                .couponId(couponId)
                .status(CouponIssueOutboxStatus.PENDING)
                .payload(payload)
                .retryCount(0)
                .lastError(null)
                .publishedAt(null)
                .build();
    }
}
