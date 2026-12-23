package kwh.cofshop.order.domain;

import java.util.List;

public enum OrderRefundRequestStatus {
    REQUESTED,
    APPROVED,
    REJECTED,
    REFUNDED;

    // 관리자 처리나 환불 완료를 기다리는 상태
    public static final List<OrderRefundRequestStatus> IN_PROGRESS = List.of(REQUESTED, APPROVED);
}
