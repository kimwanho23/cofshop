package kwh.cofshop.coupon.messaging;

import java.util.concurrent.CompletableFuture;

public interface CouponIssueEventPublisher {

    /**
     * 메시지를 보내고, 브로커가 받았다고 확인하면 정상 완료되는 future를 돌려준다.
     * 거부·라우팅 실패·연결 종료는 예외로 완료된다. 응답이 오지 않으면 호출자가 시간 초과로 처리한다.
     */
    CompletableFuture<Void> publish(CouponIssueEventMessage message);
}
