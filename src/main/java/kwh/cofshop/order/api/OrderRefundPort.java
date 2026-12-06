package kwh.cofshop.order.api;

import java.time.LocalDateTime;
import java.util.List;

public interface OrderRefundPort {

    void validateRefundApproved(Long orderId);

    void completeRefund(Long orderId, String processedReason);

    List<Long> findPendingApprovedRefundOrderIds(LocalDateTime approvedBefore, int limit);

    // 재시도 스케줄러용. 실패 후 다음 시도 시각이 안 됐거나 재시도 한도에 도달한 건은 제외한다
    List<Long> findRetryDueApprovedRefundOrderIds(LocalDateTime approvedBefore, LocalDateTime now, int limit);

    long countPendingApprovedRefunds(LocalDateTime approvedBefore);
}
