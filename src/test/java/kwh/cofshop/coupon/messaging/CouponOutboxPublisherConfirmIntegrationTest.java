package kwh.cofshop.coupon.messaging;

import kwh.cofshop.coupon.repository.outbox.CouponIssueOutboxRepository;
import kwh.cofshop.coupon.repository.outbox.entity.CouponIssueOutboxEvent;
import kwh.cofshop.coupon.service.outbox.CouponIssueOutboxService;
import kwh.cofshop.payment.client.portone.PortOnePaymentClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Binding;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static kwh.cofshop.coupon.repository.outbox.entity.CouponIssueOutboxStatus.FAILED;
import static kwh.cofshop.coupon.repository.outbox.entity.CouponIssueOutboxStatus.PENDING;
import static kwh.cofshop.coupon.repository.outbox.entity.CouponIssueOutboxStatus.SENT;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 실제 RabbitMQ와 MySQL에서 브로커 확인 기반 발행을 검증한다.
 * 라우팅 실패 검증에서는 큐 바인딩을 제거해 메시지가 어느 큐에도 들어가지 못하게 한다.
 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext
@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.database-platform=org.hibernate.dialect.MySQLDialect",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.MySQLDialect",
        "spring.jpa.open-in-view=false",
        "spring.redis.password=",
        "spring.redis.ssl.enabled=false",
        "file.dir=build/test-uploads",
        "imp.api.secretkey=test-only",
        "coupon.rabbit.enabled=true",
        "coupon.outbox.enabled=false",
        "coupon.outbox.confirm-timeout-ms=5000"
})
class CouponOutboxPublisherConfirmIntegrationTest {

    @Container
    @ServiceConnection
    static MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.0");

    @Container
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @Container
    static RabbitMQContainer rabbit = new RabbitMQContainer("rabbitmq:3.13-alpine");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.redis.host", redis::getHost);
        registry.add("spring.redis.port", () -> redis.getMappedPort(6379));
        registry.add("spring.rabbitmq.host", rabbit::getHost);
        registry.add("spring.rabbitmq.port", rabbit::getAmqpPort);
        registry.add("spring.rabbitmq.username", rabbit::getAdminUsername);
        registry.add("spring.rabbitmq.password", rabbit::getAdminPassword);
        registry.add("jwt.secret-key", () -> Base64.getEncoder().encodeToString(
                "test-only-key-for-coupon-outbox-confirm-integration-test-0123456".getBytes(StandardCharsets.UTF_8)));
    }

    @MockitoBean
    private PortOnePaymentClient portOnePaymentClient;

    @Autowired
    private CouponIssueOutboxService outboxService;

    @Autowired
    private CouponIssueOutboxRepository outboxRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AmqpAdmin amqpAdmin;

    @Test
    @DisplayName("라우팅되지 않은 메시지는 SENT가 되지 않고 실패 횟수와 사유를 남긴 채 PENDING으로 남음")
    void unroutableEvent_staysPending() {
        Binding binding = new Binding("coupon.issue.queue", Binding.DestinationType.QUEUE,
                "coupon.issue.exchange", "coupon.issue.created", null);
        amqpAdmin.removeBinding(binding);
        CouponIssueOutboxEvent event = outboxRepository.save(pendingEvent());

        int published = outboxService.publishPendingEvents(10, 5);

        assertThat(published).isZero();
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT status, retry_count, last_error, attempt_token, lease_expires_at FROM coupon_issue_outbox WHERE coupon_issue_outbox_id = ?",
                event.getId());
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(((Number) row.get("retry_count")).intValue()).isEqualTo(1);
        assertThat((String) row.get("last_error")).contains("NO_ROUTE");
        assertThat(row.get("attempt_token")).isNull();
        assertThat(row.get("lease_expires_at")).isNull();
        amqpAdmin.declareBinding(binding);
    }

    @Test
    @DisplayName("선점이 만료돼 새 시도가 가져가면 이전 시도의 늦은 결과는 반영되지 않음")
    void staleAttempt_cannotOverwriteNewerAttempt() {
        CouponIssueOutboxEvent event = outboxRepository.save(pendingEvent());
        LocalDateTime now = LocalDateTime.now();

        assertThat(outboxRepository.claim(List.of(event.getId()), "attempt-old", now.minusSeconds(1), PENDING, now.minusSeconds(5)))
                .isEqualTo(1);
        // 이전 선점이 만료됐으므로 새 시도가 다시 선점할 수 있다
        assertThat(outboxRepository.claim(List.of(event.getId()), "attempt-new", now.plusSeconds(60), PENDING, now))
                .isEqualTo(1);
        // 새 선점이 유효한 동안에는 또 다른 시도가 가져가지 못한다
        assertThat(outboxRepository.claim(List.of(event.getId()), "attempt-other", now.plusSeconds(60), PENDING, now))
                .isZero();

        assertThat(outboxRepository.markSent(event.getId(), "attempt-old", now, SENT, PENDING)).isZero();
        assertThat(outboxRepository.markFailed(event.getId(), "attempt-old", "late failure", 5, FAILED, PENDING)).isZero();
        assertThat(outboxRepository.markSent(event.getId(), "attempt-new", now, SENT, PENDING)).isEqualTo(1);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM coupon_issue_outbox WHERE coupon_issue_outbox_id = ?", String.class, event.getId()))
                .isEqualTo("SENT");
    }

    @Test
    @DisplayName("MySQL에서도 재시도 한도에 정확히 도달했을 때 FAILED가 됨")
    void markFailed_reachesFailedExactlyAtLimit() {
        CouponIssueOutboxEvent event = outboxRepository.save(pendingEvent());
        LocalDateTime now = LocalDateTime.now();

        outboxRepository.claim(List.of(event.getId()), "attempt-1", now.plusSeconds(60), PENDING, now);
        outboxRepository.markFailed(event.getId(), "attempt-1", "first", 2, FAILED, PENDING);
        assertThat(statusOf(event.getId())).isEqualTo("PENDING");

        outboxRepository.claim(List.of(event.getId()), "attempt-2", now.plusSeconds(60), PENDING, now);
        outboxRepository.markFailed(event.getId(), "attempt-2", "second", 2, FAILED, PENDING);
        assertThat(statusOf(event.getId())).isEqualTo("FAILED");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT retry_count FROM coupon_issue_outbox WHERE coupon_issue_outbox_id = ?", Integer.class, event.getId()))
                .isEqualTo(2);
    }

    private String statusOf(Long id) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM coupon_issue_outbox WHERE coupon_issue_outbox_id = ?", String.class, id);
    }

    private static CouponIssueOutboxEvent pendingEvent() {
        return CouponIssueOutboxEvent.pending(11L, 1L, 5L, "{\"memberCouponId\":11,\"memberId\":1,\"couponId\":5}");
    }
}
