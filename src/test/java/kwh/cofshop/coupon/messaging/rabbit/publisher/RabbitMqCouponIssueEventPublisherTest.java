package kwh.cofshop.coupon.messaging.rabbit.publisher;

import com.fasterxml.jackson.databind.ObjectMapper;
import kwh.cofshop.coupon.messaging.CouponIssueEventMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class RabbitMqCouponIssueEventPublisherTest {

    @Mock
    private RabbitTemplate rabbitTemplate;

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks
    private RabbitMqCouponIssueEventPublisher publisher;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(publisher, "exchange", "coupon.issue.exchange");
        ReflectionTestUtils.setField(publisher, "routingKey", "coupon.issue.created");
    }

    @Test
    @DisplayName("발행: 이벤트 ID 기반 messageId와 CorrelationData로 보내고 ACK면 성공")
    void publish_completesOnAck() {
        CompletableFuture<Void> result = publisher.publish(new CouponIssueEventMessage(10L, 11L, 1L, 5L));

        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MessagePostProcessor> postProcessorCaptor = ArgumentCaptor.forClass(MessagePostProcessor.class);
        ArgumentCaptor<CorrelationData> correlationCaptor = ArgumentCaptor.forClass(CorrelationData.class);
        verify(rabbitTemplate).convertAndSend(eq("coupon.issue.exchange"), eq("coupon.issue.created"),
                payloadCaptor.capture(), postProcessorCaptor.capture(), correlationCaptor.capture());
        assertThat(payloadCaptor.getValue()).contains("\"outboxEventId\":10").contains("\"memberCouponId\":11");

        Message processed = postProcessorCaptor.getValue().postProcessMessage(new Message(new byte[0], new MessageProperties()));
        assertThat(processed.getMessageProperties().getMessageId()).isEqualTo("coupon-issue-10");
        assertThat(processed.getMessageProperties().getDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);

        assertThat(result).isNotDone();
        correlationCaptor.getValue().getFuture().complete(new CorrelationData.Confirm(true, null));
        assertThat(result).isCompleted();
    }

    @Test
    @DisplayName("발행: 브로커가 NACK하면 실패")
    void publish_failsOnNack() {
        CompletableFuture<Void> result = publisher.publish(new CouponIssueEventMessage(10L, 11L, 1L, 5L));
        CorrelationData correlationData = captureCorrelation();

        correlationData.getFuture().complete(new CorrelationData.Confirm(false, "channel closed"));

        assertThat(result).isCompletedExceptionally();
        assertThatThrownBy(result::join).hasMessageContaining("nacked");
    }

    @Test
    @DisplayName("발행: 라우팅 실패로 반환되면 ACK가 와도 실패")
    void publish_failsWhenReturnedEvenIfAcked() {
        CompletableFuture<Void> result = publisher.publish(new CouponIssueEventMessage(10L, 11L, 1L, 5L));
        CorrelationData correlationData = captureCorrelation();

        correlationData.setReturned(new ReturnedMessage(new Message(new byte[0], new MessageProperties()),
                312, "NO_ROUTE", "coupon.issue.exchange", "coupon.issue.created"));
        correlationData.getFuture().complete(new CorrelationData.Confirm(true, null));

        assertThat(result).isCompletedExceptionally();
        assertThatThrownBy(result::join).hasMessageContaining("NO_ROUTE");
    }

    private CorrelationData captureCorrelation() {
        ArgumentCaptor<CorrelationData> correlationCaptor = ArgumentCaptor.forClass(CorrelationData.class);
        verify(rabbitTemplate).convertAndSend(anyString(), anyString(), any(Object.class),
                any(MessagePostProcessor.class), correlationCaptor.capture());
        return correlationCaptor.getValue();
    }
}
