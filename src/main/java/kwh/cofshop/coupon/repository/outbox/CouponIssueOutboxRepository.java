package kwh.cofshop.coupon.repository.outbox;

import kwh.cofshop.coupon.repository.outbox.entity.CouponIssueOutboxEvent;
import kwh.cofshop.coupon.repository.outbox.entity.CouponIssueOutboxStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

public interface CouponIssueOutboxRepository extends JpaRepository<CouponIssueOutboxEvent, Long> {
    Page<CouponIssueOutboxEvent> findByStatusOrderByIdAsc(CouponIssueOutboxStatus status, Pageable pageable);

    long countByStatus(CouponIssueOutboxStatus status);

    @Query("""
            select e.id
            from CouponIssueOutboxEvent e
            where e.status = :status and e.publishedAt < :cutoff
            order by e.id asc
            """)
    List<Long> findIdsPublishedBefore(@Param("status") CouponIssueOutboxStatus status,
                                      @Param("cutoff") LocalDateTime cutoff,
                                      Pageable pageable);

    // 아직 발행되지 않았고 다른 시도가 선점하지 않았거나 선점이 만료된 행
    @Query("""
            select e.id
            from CouponIssueOutboxEvent e
            where e.status = :pending
              and (e.leaseExpiresAt is null or e.leaseExpiresAt < :now)
            order by e.id asc
            """)
    List<Long> findClaimableIds(@Param("pending") CouponIssueOutboxStatus pending,
                                @Param("now") LocalDateTime now,
                                Pageable pageable);

    // 조건부 UPDATE로 선점한다. 동시에 다른 인스턴스가 같은 행을 고르더라도 한쪽만 반영된다
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update CouponIssueOutboxEvent e
            set e.attemptToken = :token, e.leaseExpiresAt = :leaseExpiresAt
            where e.id in :ids
              and e.status = :pending
              and (e.leaseExpiresAt is null or e.leaseExpiresAt < :now)
            """)
    int claim(@Param("ids") Collection<Long> ids,
              @Param("token") String token,
              @Param("leaseExpiresAt") LocalDateTime leaseExpiresAt,
              @Param("pending") CouponIssueOutboxStatus pending,
              @Param("now") LocalDateTime now);

    List<CouponIssueOutboxEvent> findByAttemptTokenOrderByIdAsc(String attemptToken);

    // 같은 시도 토큰일 때만 완료로 바꾼다. 선점이 만료된 뒤 도착한 늦은 결과는 새 시도의 상태를 덮지 못한다
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update CouponIssueOutboxEvent e
            set e.status = :sent, e.publishedAt = :publishedAt, e.lastError = null,
                e.attemptToken = null, e.leaseExpiresAt = null
            where e.id = :id and e.attemptToken = :token and e.status = :pending
            """)
    int markSent(@Param("id") Long id,
                 @Param("token") String token,
                 @Param("publishedAt") LocalDateTime publishedAt,
                 @Param("sent") CouponIssueOutboxStatus sent,
                 @Param("pending") CouponIssueOutboxStatus pending);

    // status를 먼저 계산한다. MySQL은 SET 절을 왼쪽부터 적용하므로 retryCount를 먼저 바꾸면 한 번 일찍 FAILED가 된다
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update CouponIssueOutboxEvent e
            set e.status = case when e.retryCount + 1 >= :maxRetryCount then :failed else e.status end,
                e.retryCount = e.retryCount + 1,
                e.lastError = :error,
                e.attemptToken = null, e.leaseExpiresAt = null
            where e.id = :id and e.attemptToken = :token and e.status = :pending
            """)
    int markFailed(@Param("id") Long id,
                   @Param("token") String token,
                   @Param("error") String error,
                   @Param("maxRetryCount") int maxRetryCount,
                   @Param("failed") CouponIssueOutboxStatus failed,
                   @Param("pending") CouponIssueOutboxStatus pending);
}
