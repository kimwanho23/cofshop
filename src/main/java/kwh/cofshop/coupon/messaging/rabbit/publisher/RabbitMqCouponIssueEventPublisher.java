package kwh.cofshop.coupon.messaging.rabbit.publisher;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import kwh.cofshop.coupon.messaging.CouponIssueEventMessage;
import kwh.cofshop.coupon.messaging.CouponIssueEventPublisher;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * publisher confirm과 mandatory return으로 브로커 수신을 확인한다.
 * ACK를 받았고 라우팅 실패로 되돌아오지 않은 메시지만 성공으로 완료한다.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "coupon.rabbit.enabled", havingValue = "true")
public class RabbitMqCouponIssueEventPublisher implements CouponIssueEventPublisher {

    static final String MESSAGE_ID_PREFIX = "coupon-issue-";

    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;

    @Value("${coupon.rabbit.exchange:coupon.issue.exchange}")
    private String exchange;

    @Value("${coupon.rabbit.routing-key:coupon.issue.created}")
    private String routingKey;

    @Override
    public CompletableFuture<Void> publish(CouponIssueEventMessage message) {
        CorrelationData correlationData = new CorrelationData(UUID.randomUUID().toString());
        // 재발행해도 같은 messageId를 쓰므로 소비자는 이 값으로 중복을 걸러낼 수 있다
        String messageId = MESSAGE_ID_PREFIX + message.outboxEventId();
        rabbitTemplate.convertAndSend(exchange, routingKey, serialize(message), amqpMessage -> {
            amqpMessage.getMessageProperties().setMessageId(messageId);
            amqpMessage.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
            return amqpMessage;
        }, correlationData);

        // 라우팅 실패 반환은 ACK보다 먼저 CorrelationData에 기록된다
        return correlationData.getFuture().thenApply(confirm -> {
            ReturnedMessage returned = correlationData.getReturned();
            if (returned != null) {
                throw new IllegalStateException("Coupon issue event returned: replyCode=" + returned.getReplyCode()
                        + ", replyText=" + returned.getReplyText()
                        + ", exchange=" + returned.getExchange()
                        + ", routingKey=" + returned.getRoutingKey());
            }
            if (!confirm.isAck()) {
                throw new IllegalStateException("Coupon issue event nacked: " + confirm.getReason());
            }
            return null;
        });
    }

    private String serialize(CouponIssueEventMessage message) {
        try {
            return objectMapper.writeValueAsString(message);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize coupon issue event", e);
        }
    }
}
