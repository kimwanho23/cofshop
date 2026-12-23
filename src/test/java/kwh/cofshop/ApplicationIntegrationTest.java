package kwh.cofshop;

import jakarta.persistence.EntityManagerFactory;
import kwh.cofshop.coupon.domain.Coupon;
import kwh.cofshop.coupon.domain.CouponState;
import kwh.cofshop.coupon.domain.CouponType;
import kwh.cofshop.coupon.domain.MemberCoupon;
import kwh.cofshop.coupon.repository.CouponRepository;
import kwh.cofshop.coupon.repository.MemberCouponRepository;
import kwh.cofshop.coupon.service.MemberCouponService;
import kwh.cofshop.global.exception.BusinessException;
import kwh.cofshop.global.exception.errorcodes.BusinessErrorCode;
import kwh.cofshop.item.controller.ItemController;
import kwh.cofshop.item.domain.Item;
import kwh.cofshop.item.dto.request.ItemStateRequestDto;
import kwh.cofshop.item.domain.ItemOption;
import kwh.cofshop.item.repository.ItemOptionRepository;
import kwh.cofshop.item.repository.ItemRepository;
import kwh.cofshop.member.domain.Member;
import kwh.cofshop.member.repository.MemberRepository;
import kwh.cofshop.order.api.OrderPaymentReconcilePort;
import kwh.cofshop.order.domain.Address;
import kwh.cofshop.order.domain.Order;
import kwh.cofshop.order.domain.OrderItem;
import kwh.cofshop.order.domain.OrderRefundRequestStatus;
import kwh.cofshop.item.dto.request.ItemSearchRequestDto;
import kwh.cofshop.item.dto.response.ItemSearchResponseDto;
import kwh.cofshop.item.dto.request.ReviewRequestDto;
import kwh.cofshop.item.service.ItemService;
import kwh.cofshop.item.service.ReviewService;
import kwh.cofshop.order.domain.OrderState;
import kwh.cofshop.statistics.dto.DailySalesResponseDto;
import kwh.cofshop.statistics.dto.TopItemResponseDto;
import kwh.cofshop.statistics.service.StatisticsService;
import org.springframework.data.domain.Page;
import kwh.cofshop.item.dto.request.CategoryRequestDto;
import kwh.cofshop.item.dto.response.CategoryResponseDto;
import kwh.cofshop.item.service.CategoryService;
import kwh.cofshop.payment.dto.request.PaymentVerifyRequestDto;
import kwh.cofshop.order.dto.request.OrderItemRequestDto;
import kwh.cofshop.order.dto.request.OrderRequestDto;
import kwh.cofshop.order.dto.response.OrderResponseDto;
import kwh.cofshop.order.repository.OrderRepository;
import kwh.cofshop.order.service.OrderService;
import kwh.cofshop.payment.client.portone.PortOneCancellation;
import kwh.cofshop.payment.client.portone.PortOneClientException;
import kwh.cofshop.payment.client.portone.PortOnePaymentNotFoundException;
import kwh.cofshop.payment.service.ApprovedRefundExecutor;
import kwh.cofshop.payment.service.PaymentService;
import kwh.cofshop.payment.client.portone.PortOnePayment;
import kwh.cofshop.payment.client.portone.PortOnePaymentClient;
import kwh.cofshop.payment.controller.PaymentAdminController;
import kwh.cofshop.payment.domain.PaymentEntity;
import kwh.cofshop.payment.domain.PaymentOperationLog;
import kwh.cofshop.payment.dto.response.PaymentComparisonResponseDto;
import kwh.cofshop.payment.dto.response.PaymentIssueResponseDto;
import kwh.cofshop.payment.domain.PaymentStatus;
import kwh.cofshop.payment.repository.PaymentEntityRepository;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// 앱 전체를 실제 MySQL, Redis로 띄워 프록시 순서(분산 락, 트랜잭션, 비동기 이벤트)까지 검증. PG만 대체
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.database-platform=org.hibernate.dialect.MySQLDialect",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.MySQLDialect",
        "spring.jpa.open-in-view=false",
        "spring.redis.password=",
        "spring.redis.ssl.enabled=false",
        "file.dir=build/test-uploads",
        "imp.api.secretkey=test-only",
        "coupon.rabbit.enabled=false",
        "coupon.outbox.enabled=false"
})
class ApplicationIntegrationTest {

    @Container
    @ServiceConnection
    static MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.0");

    @Container
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.redis.host", redis::getHost);
        registry.add("spring.redis.port", () -> redis.getMappedPort(6379));
        registry.add("jwt.secret-key", () -> Base64.getEncoder().encodeToString(
                "test-only-key-for-application-integration-test-0123456789".getBytes(StandardCharsets.UTF_8)));
    }

    @MockitoBean
    private PortOnePaymentClient portOnePaymentClient;

    @Autowired
    private OrderService orderService;

    @Autowired
    private ItemController itemController;

    @Autowired
    private PaymentAdminController paymentAdminController;

    @Autowired
    private PaymentService paymentService;

    @Autowired
    private ApprovedRefundExecutor approvedRefundExecutor;

    @Autowired
    private OrderPaymentReconcilePort orderPaymentReconcilePort;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private PaymentEntityRepository paymentEntityRepository;

    @Autowired
    private ItemOptionRepository itemOptionRepository;

    @Autowired
    private ItemRepository itemRepository;

    @Autowired
    private ItemService itemService;

    @Autowired
    private CategoryService categoryService;

    @Autowired
    private StatisticsService statisticsService;

    @Autowired
    private MemberRepository memberRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private CouponRepository couponRepository;

    @Autowired
    private MemberCouponRepository memberCouponRepository;

    @Autowired
    private MemberCouponService memberCouponService;

    @Autowired
    private ReviewService reviewService;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Test
    @DisplayName("스키마: 빈 DB에서 Flyway 마이그레이션만으로 엔티티 검증을 통과함")
    void flywayMigrations_appliedToEmptyDatabase() {
        Integer failed = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = 0", Integer.class);
        Integer applied = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = 1 AND version IS NOT NULL", Integer.class);

        assertThat(failed).isZero();
        assertThat(applied).isGreaterThanOrEqualTo(2);
    }

    @Test
    @DisplayName("주문 생성과 취소: 실제 락과 트랜잭션으로 재고가 차감되고 복구됨")
    void createAndCancelOrder() {
        Member buyer = saveMember();
        ItemOption option = saveOption(10);

        OrderResponseDto created = orderService.createInstantOrder(buyer.getId(), orderRequest(option, 2, null));
        assertThat(stockOf(option)).isEqualTo(8);

        orderService.cancelOrder(buyer.getId(), created.getOrderId(), "단순 변심");

        assertThat(stockOf(option)).isEqualTo(10);
        assertThat(orderRepository.findById(created.getOrderId()).orElseThrow().getOrderState())
                .isEqualTo(OrderState.CANCELLED);
    }

    @Test
    @DisplayName("환불 승인: 커밋 후 비동기로 PG 취소까지 실행되어 주문과 결제가 완료됨")
    void approveRefund_executesRefundAsynchronously() {
        Member buyer = saveMember();
        ItemOption option = saveOption(10);
        Long orderId = savePaidOrderWithRefundRequest(buyer, option);
        PaymentEntity payment = paymentEntityRepository.findByOrderId(orderId).orElseThrow();
        String merchantUid = payment.getMerchantUid();

        when(portOnePaymentClient.cancelPayment(anyString(), any()))
                .thenReturn(new PortOneCancellation("cancel-1", "SUCCEEDED"));
        when(portOnePaymentClient.getPayment(merchantUid)).thenReturn(new PortOnePayment(
                merchantUid, "imp-" + orderId, "pg-" + orderId, "CANCELLED",
                new PortOnePayment.Amount(1000L, 1000L)
        ));

        orderService.processRefundRequestByAdmin(orderId, OrderRefundRequestStatus.APPROVED, "승인");

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            Order order = orderRepository.findById(orderId).orElseThrow();
            assertThat(order.getOrderState()).isEqualTo(OrderState.CANCELLED);
            assertThat(order.getRefundRequestStatus()).isEqualTo(OrderRefundRequestStatus.REFUNDED);
        });
        assertThat(paymentEntityRepository.findById(payment.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.CANCELLED);
        assertThat(stockOf(option)).isEqualTo(10);
        verify(portOnePaymentClient, times(1)).cancelPayment(anyString(), any());
    }

    @Test
    @DisplayName("0원 주문: 포인트 전액 결제면 바로 결제 완료되고, 환불 승인 시 PG 없이 복원됨")
    void freeOrder_paidImmediatelyAndRefundedWithoutPg() {
        Member buyer = saveMember();
        transactionTemplate.executeWithoutResult(status ->
                memberRepository.findById(buyer.getId()).orElseThrow().updatePoint(5000));
        ItemOption option = saveOption(10);

        OrderResponseDto created = orderService.createInstantOrder(buyer.getId(), orderRequest(option, 1, 1000));
        Long orderId = created.getOrderId();
        assertThat(orderRepository.findById(orderId).orElseThrow().getOrderState()).isEqualTo(OrderState.PAID);

        orderService.requestRefundRequest(buyer.getId(), orderId, "단순 변심");
        orderService.processRefundRequestByAdmin(orderId, OrderRefundRequestStatus.APPROVED, "승인");

        Order order = orderRepository.findById(orderId).orElseThrow();
        assertThat(order.getOrderState()).isEqualTo(OrderState.CANCELLED);
        assertThat(order.getRefundRequestStatus()).isEqualTo(OrderRefundRequestStatus.REFUNDED);
        assertThat(stockOf(option)).isEqualTo(10);
        assertThat(memberRepository.findById(buyer.getId()).orElseThrow().getPoint()).isEqualTo(5000);
    }

    @Test
    @DisplayName("대사: 검증 요청 없이 PG 결제가 완료된 주문은 자동 취소하지 않고 결제 확정")
    void reconcile_paidWithoutVerify_confirmsInsteadOfCancelling() {
        Member buyer = saveMember();
        ItemOption option = saveOption(10);
        Long orderId = savePendingOrderWithReadyPayment(buyer, option);
        PaymentEntity payment = paymentEntityRepository.findByOrderId(orderId).orElseThrow();
        when(portOnePaymentClient.getPayment(payment.getMerchantUid())).thenReturn(pgPayment(payment, "PAID"));

        orderPaymentReconcilePort.reconcileBeforeCancel(orderId);
        boolean cancelled = orderService.autoCancelStaleUnpaidOrder(orderId, LocalDateTime.now().plusMinutes(1));

        assertThat(cancelled).isFalse();
        assertThat(orderRepository.findById(orderId).orElseThrow().getOrderState()).isEqualTo(OrderState.PAID);
        assertThat(paymentEntityRepository.findById(payment.getId()).orElseThrow().getStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(stockOf(option)).isEqualTo(9);
    }

    @Test
    @DisplayName("대사: PG에 결제 건이 없으면 예정대로 자동 취소")
    void reconcile_notInPg_cancelsAsUsual() {
        Member buyer = saveMember();
        ItemOption option = saveOption(10);
        Long orderId = savePendingOrderWithReadyPayment(buyer, option);
        PaymentEntity payment = paymentEntityRepository.findByOrderId(orderId).orElseThrow();
        when(portOnePaymentClient.getPayment(payment.getMerchantUid()))
                .thenThrow(new PortOnePaymentNotFoundException("not found", new RuntimeException()));

        orderPaymentReconcilePort.reconcileBeforeCancel(orderId);
        boolean cancelled = orderService.autoCancelStaleUnpaidOrder(orderId, LocalDateTime.now().plusMinutes(1));

        assertThat(cancelled).isTrue();
        assertThat(stockOf(option)).isEqualTo(10);
    }

    @Test
    @DisplayName("대사: 주문 취소 뒤 PG 결제가 확인되면 PG 취소까지 진행")
    void reconcile_paidAfterOrderCancelled_refundsAtPg() {
        Member buyer = saveMember();
        ItemOption option = saveOption(10);
        Long orderId = savePendingOrderWithReadyPayment(buyer, option);
        PaymentEntity payment = paymentEntityRepository.findByOrderId(orderId).orElseThrow();
        when(portOnePaymentClient.getPayment(payment.getMerchantUid())).thenReturn(pgPayment(payment, "PAID"));
        assertThat(orderService.autoCancelStaleUnpaidOrder(orderId, LocalDateTime.now().plusMinutes(1))).isTrue();

        when(portOnePaymentClient.cancelPayment(anyString(), any()))
                .thenReturn(new PortOneCancellation("cancel-1", "SUCCEEDED"));
        when(portOnePaymentClient.getPayment(payment.getMerchantUid()))
                .thenReturn(pgPayment(payment, "PAID"), pgPayment(payment, "CANCELLED"));

        paymentService.reconcilePayment(payment.getId());

        verify(portOnePaymentClient, times(1)).cancelPayment(anyString(), any());
        assertThat(paymentEntityRepository.findById(payment.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.CANCELLED);
        assertThat(orderRepository.findById(orderId).orElseThrow().getOrderState()).isEqualTo(OrderState.CANCELLED);
    }

    @Test
    @DisplayName("환불: PG 취소 타임아웃이면 PAID로 되돌리지 않고, 재시도에서 PG 상태로 확정")
    void refund_timeout_keepsPendingThenCompletes() {
        Member buyer = saveMember();
        ItemOption option = saveOption(10);
        Long orderId = savePaidOrderWithRefundRequest(buyer, option);
        PaymentEntity payment = paymentEntityRepository.findByOrderId(orderId).orElseThrow();
        String merchantUid = payment.getMerchantUid();

        when(portOnePaymentClient.cancelPayment(anyString(), any())).thenThrow(new PortOneClientException("timeout"));
        when(portOnePaymentClient.getPayment(merchantUid)).thenReturn(pgPayment(payment, "PAID"));

        orderService.processRefundRequestByAdmin(orderId, OrderRefundRequestStatus.APPROVED, "승인");

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                verify(portOnePaymentClient, atLeastOnce()).cancelPayment(anyString(), any()));
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(paymentEntityRepository.findById(payment.getId()).orElseThrow().getStatus())
                        .isEqualTo(PaymentStatus.REFUND_PENDING));
        assertThat(orderRepository.findById(orderId).orElseThrow().getOrderState()).isEqualTo(OrderState.REFUND_PENDING);

        when(portOnePaymentClient.getPayment(merchantUid)).thenReturn(pgPayment(payment, "CANCELLED"));

        approvedRefundExecutor.execute(orderId);

        assertThat(paymentEntityRepository.findById(payment.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.CANCELLED);
        assertThat(orderRepository.findById(orderId).orElseThrow().getRefundRequestStatus())
                .isEqualTo(OrderRefundRequestStatus.REFUNDED);
    }

    @Test
    @DisplayName("반품: 배송 완료 주문을 승인하면 PG 환불과 재고 복구까지 완료")
    void returnDeliveredOrder_refundsAndRestoresStock() {
        Member buyer = saveMember();
        ItemOption option = saveOption(10);
        Long orderId = savePaidOrderWithRefundRequest(buyer, option);
        transactionTemplate.executeWithoutResult(status ->
                orderRepository.findById(orderId).orElseThrow().changeOrderState(OrderState.DELIVERED));
        PaymentEntity payment = paymentEntityRepository.findByOrderId(orderId).orElseThrow();
        when(portOnePaymentClient.cancelPayment(anyString(), any()))
                .thenReturn(new PortOneCancellation("cancel-1", "SUCCEEDED"));
        when(portOnePaymentClient.getPayment(payment.getMerchantUid())).thenReturn(pgPayment(payment, "CANCELLED"));

        orderService.processRefundRequestByAdmin(orderId, OrderRefundRequestStatus.APPROVED, "반품 확인");

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            Order order = orderRepository.findById(orderId).orElseThrow();
            assertThat(order.getOrderState()).isEqualTo(OrderState.CANCELLED);
            assertThat(order.getRefundRequestStatus()).isEqualTo(OrderRefundRequestStatus.REFUNDED);
        });
        assertThat(stockOf(option)).isEqualTo(10);
    }

    @Test
    @DisplayName("반품: PG가 취소 실패를 응답하면 주문이 환불 전 상태(배송 완료)로 돌아감")
    void returnDeliveredOrder_pgRejected_restoresPreviousState() {
        Member buyer = saveMember();
        ItemOption option = saveOption(10);
        Long orderId = savePaidOrderWithRefundRequest(buyer, option);
        transactionTemplate.executeWithoutResult(status ->
                orderRepository.findById(orderId).orElseThrow().changeOrderState(OrderState.DELIVERED));
        when(portOnePaymentClient.cancelPayment(anyString(), any()))
                .thenReturn(new PortOneCancellation("cancel-1", "FAILED"));

        orderService.processRefundRequestByAdmin(orderId, OrderRefundRequestStatus.APPROVED, "반품 확인");

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            verify(portOnePaymentClient, atLeastOnce()).cancelPayment(anyString(), any());
            assertThat(orderRepository.findById(orderId).orElseThrow().getOrderState()).isEqualTo(OrderState.DELIVERED);
            assertThat(paymentEntityRepository.findByOrderId(orderId).orElseThrow().getStatus())
                    .isEqualTo(PaymentStatus.PAID);
        });
    }

    @Test
    @DisplayName("자동 구매 확정: 7일 지난 배송 완료 주문만 확정")
    void autoConfirm_onlyExpiredDeliveredOrder() {
        Member buyer = saveMember();
        ItemOption option = saveOption(10);
        Long orderId = savePendingOrderWithReadyPayment(buyer, option);
        transactionTemplate.executeWithoutResult(status ->
                orderRepository.findById(orderId).orElseThrow().changeOrderState(OrderState.DELIVERED));

        List<Long> notExpired = orderRepository.findAutoConfirmTargets(
                OrderState.DELIVERED, LocalDateTime.now().minusDays(7),
                List.of(OrderRefundRequestStatus.REQUESTED, OrderRefundRequestStatus.APPROVED), PageRequest.of(0, 100));
        assertThat(notExpired).doesNotContain(orderId);

        LocalDateTime later = LocalDateTime.now().plusDays(8);
        List<Long> expired = orderRepository.findAutoConfirmTargets(
                OrderState.DELIVERED, later,
                List.of(OrderRefundRequestStatus.REQUESTED, OrderRefundRequestStatus.APPROVED), PageRequest.of(0, 100));
        assertThat(expired).contains(orderId);

        assertThat(orderService.autoConfirmDeliveredOrder(orderId, later)).isTrue();
        assertThat(orderRepository.findById(orderId).orElseThrow().getOrderState()).isEqualTo(OrderState.COMPLETED);
    }

    @Test
    @WithMockUser(roles = "MEMBER")
    @DisplayName("상품 관리: 일반 회원은 판매 상태를 변경할 수 없음")
    void itemManagement_memberDenied() {
        assertThatThrownBy(() -> itemController.changeItemState(1L, new ItemStateRequestDto()))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("상품 관리: 관리자는 권한 검사를 통과함")
    void itemManagement_adminAllowed() {
        assertThatThrownBy(() -> itemController.changeItemState(Long.MAX_VALUE, new ItemStateRequestDto()))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(BusinessErrorCode.ITEM_NOT_FOUND);
    }

    @Test
    @WithMockUser(roles = "MEMBER")
    @DisplayName("결제 관리자: 일반 회원은 접근 불가")
    void paymentAdmin_memberDenied() {
        assertThatThrownBy(() -> paymentAdminController.getIssues()).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> paymentAdminController.reconcile(1L, 1L)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("결제 관리자: 수동 대사로 결제가 확정되고 처리 이력과 비교 결과가 남음")
    void paymentAdmin_reconcile_recordsHistory() {
        Member buyer = saveMember();
        Long orderId = savePendingOrderWithReadyPayment(buyer, saveOption(10));
        PaymentEntity payment = paymentEntityRepository.findByOrderId(orderId).orElseThrow();
        when(portOnePaymentClient.getPayment(payment.getMerchantUid())).thenReturn(pgPayment(payment, "PAID"));

        assertThat(paymentAdminController.compare(payment.getId()).consistent()).isFalse();

        paymentAdminController.reconcile(payment.getId(), 99L);

        PaymentComparisonResponseDto comparison = paymentAdminController.compare(payment.getId());
        assertThat(comparison.dbStatus()).isEqualTo("PAID");
        assertThat(comparison.orderStatus()).isEqualTo("PAID");
        assertThat(comparison.consistent()).isTrue();
        assertThat(comparison.history()).hasSize(1);
        assertThat(comparison.history().get(0).adminId()).isEqualTo(99L);
        assertThat(comparison.history().get(0).action()).isEqualTo(PaymentOperationLog.Action.RECONCILE);
        assertThat(comparison.history().get(0).result()).isEqualTo(PaymentOperationLog.Result.SUCCESS);
    }

    @Test
    @DisplayName("상품 검색: 실제 DB에서 이름 일부로 찾고, 상세로 이동할 ID를 돌려줌")
    void searchItems_byName() {
        String unique = UUID.randomUUID().toString().substring(0, 8);
        Member seller = saveMember();
        Item item = itemRepository.save(Item.builder()
                .itemName("에티오피아 예가체프 " + unique)
                .price(1000)
                .deliveryFee(0)
                .origin("에티오피아")
                .seller(seller)
                .build());

        ItemSearchRequestDto request = new ItemSearchRequestDto();
        request.setItemName("체프 " + unique);
        Page<ItemSearchResponseDto> found = itemService.searchItem(request, request.toPageable());

        assertThat(found.getTotalElements()).isEqualTo(1);
        assertThat(found.getContent().get(0).getId()).isEqualTo(item.getId());

        request.setItemName("없는상품" + unique);
        assertThat(itemService.searchItem(request, request.toPageable()).getTotalElements()).isZero();
    }

    @Test
    @DisplayName("통계: 실제 DB에서 구매 확정 주문만 판매량과 인기 상품에 집계")
    void statistics_countOnlyCompletedOrders() {
        Member buyer = saveMember();
        ItemOption option = saveOption(10);
        Long completedOrderId = savePendingOrderWithReadyPayment(buyer, option);
        Long pendingOrderId = savePendingOrderWithReadyPayment(buyer, option);
        LocalDate today = LocalDate.now();
        long salesBefore = statisticsService.getDailySales(today).stream()
                .mapToLong(DailySalesResponseDto::getTotalSales).sum();
        transactionTemplate.executeWithoutResult(status ->
                orderRepository.findById(completedOrderId).orElseThrow().changeOrderState(OrderState.COMPLETED));

        assertThat(statisticsService.getDailySales(today).stream()
                .mapToLong(DailySalesResponseDto::getTotalSales).sum()).isEqualTo(salesBefore + 1);
        assertThat(statisticsService.getDailySales(today).get(0).getTotalRevenue()).isGreaterThanOrEqualTo(1000L);
        assertThat(statisticsService.getDailySalesBetween(today.minusDays(1), today)).isNotEmpty();
        assertThat(statisticsService.refreshTopItemsLast7DaysCache())
                .extracting(TopItemResponseDto::getItemId)
                .contains(option.getItem().getId());
        assertThat(orderRepository.findById(pendingOrderId).orElseThrow().getOrderState())
                .isNotEqualTo(OrderState.COMPLETED);
    }

    @Test
    @DisplayName("결제 검증: 거래 ID나 금액이 다르면 거부되고 결제·주문 상태가 그대로임")
    void verifyPayment_mismatch_keepsState() {
        Member buyer = saveMember();
        Long orderId = savePendingOrderWithReadyPayment(buyer, saveOption(10));
        PaymentEntity payment = paymentEntityRepository.findByOrderId(orderId).orElseThrow();
        OrderState stateBefore = orderRepository.findById(orderId).orElseThrow().getOrderState();
        when(portOnePaymentClient.getPayment(payment.getMerchantUid())).thenReturn(new PortOnePayment(
                payment.getMerchantUid(), "imp-real", "pg-real", "PAID", new PortOnePayment.Amount(1000L, 1000L)));

        PaymentVerifyRequestDto wrongUid = new PaymentVerifyRequestDto();
        wrongUid.setImpUid("imp-forged");
        wrongUid.setMerchantUid(payment.getMerchantUid());
        wrongUid.setAmount(1000L);
        assertThatThrownBy(() -> paymentService.verifyPayment(buyer.getId(), payment.getId(), wrongUid))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(BusinessErrorCode.PAYMENT_UID_DISCREPANCY);

        PaymentVerifyRequestDto wrongAmount = new PaymentVerifyRequestDto();
        wrongAmount.setImpUid("imp-real");
        wrongAmount.setMerchantUid(payment.getMerchantUid());
        wrongAmount.setAmount(1L);
        assertThatThrownBy(() -> paymentService.verifyPayment(buyer.getId(), payment.getId(), wrongAmount))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(BusinessErrorCode.PAYMENT_AMOUNT_DISCREPANCY);

        assertThat(paymentEntityRepository.findById(payment.getId()).orElseThrow().getStatus()).isEqualTo(PaymentStatus.READY);
        assertThat(orderRepository.findById(orderId).orElseThrow().getOrderState()).isEqualTo(stateBefore);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("결제 관리자: 금액이 다르면 확정하지 않고 실패 이력을 남김")
    void paymentAdmin_reconcile_amountMismatch() {
        Member buyer = saveMember();
        Long orderId = savePendingOrderWithReadyPayment(buyer, saveOption(10));
        PaymentEntity payment = paymentEntityRepository.findByOrderId(orderId).orElseThrow();
        when(portOnePaymentClient.getPayment(payment.getMerchantUid())).thenReturn(new PortOnePayment(
                payment.getMerchantUid(), "imp-x", "pg-x", "PAID", new PortOnePayment.Amount(999L, 999L)));

        assertThatThrownBy(() -> paymentAdminController.reconcile(payment.getId(), 99L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(BusinessErrorCode.PAYMENT_AMOUNT_DISCREPANCY);

        PaymentComparisonResponseDto comparison = paymentAdminController.compare(payment.getId());
        assertThat(comparison.dbStatus()).isEqualTo("READY");
        assertThat(comparison.history().get(0).result()).isEqualTo(PaymentOperationLog.Result.FAILED);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("결제 관리자: 타임아웃으로 남은 환불이 문제 목록에 나오고 수동 재시도로 완료됨")
    void paymentAdmin_retryRefund() {
        Member buyer = saveMember();
        Long orderId = savePaidOrderWithRefundRequest(buyer, saveOption(10));
        PaymentEntity payment = paymentEntityRepository.findByOrderId(orderId).orElseThrow();
        when(portOnePaymentClient.cancelPayment(anyString(), any())).thenThrow(new PortOneClientException("timeout"));
        when(portOnePaymentClient.getPayment(payment.getMerchantUid())).thenReturn(pgPayment(payment, "PAID"));

        orderService.processRefundRequestByAdmin(orderId, OrderRefundRequestStatus.APPROVED, "승인");
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            verify(portOnePaymentClient, atLeastOnce()).cancelPayment(anyString(), any());
            assertThat(paymentEntityRepository.findById(payment.getId()).orElseThrow().getStatus())
                    .isEqualTo(PaymentStatus.REFUND_PENDING);
        });
        assertThat(paymentAdminController.getIssues().refundPendingPayments())
                .extracting(PaymentIssueResponseDto.PaymentSummary::paymentId)
                .contains(payment.getId());

        when(portOnePaymentClient.getPayment(payment.getMerchantUid())).thenReturn(pgPayment(payment, "CANCELLED"));

        paymentAdminController.retryRefund(payment.getId(), 99L);

        assertThat(paymentEntityRepository.findById(payment.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.CANCELLED);
        assertThat(paymentAdminController.getIssues().refundPendingPayments())
                .extracting(PaymentIssueResponseDto.PaymentSummary::paymentId)
                .doesNotContain(payment.getId());
    }

    @Test
    @DisplayName("통계: 일 매출은 해당 날짜 0시부터 자정 직전까지의 주문만 집계")
    void statistics_dailySales_dayBoundary() {
        Member buyer = saveMember();
        ItemOption option = saveOption(10);
        LocalDate date = LocalDate.of(2020, 5, 10);
        for (String orderDate : List.of("2020-05-09 23:59:59.999999", "2020-05-10 00:00:00",
                "2020-05-10 23:59:59.999999", "2020-05-11 00:00:00")) {
            Long orderId = savePendingOrderWithReadyPayment(buyer, option);
            jdbcTemplate.update("UPDATE orders SET order_state = 'COMPLETED', order_date = ? WHERE order_id = ?",
                    orderDate, orderId);
        }

        List<DailySalesResponseDto> sales = statisticsService.getDailySales(date);

        assertThat(sales).hasSize(1);
        assertThat(sales.get(0).getTotalSales()).isEqualTo(2L);
    }

    @Test
    @DisplayName("회원 쿠폰 만료: 유효 기간이 지난 미사용 쿠폰만 엔티티 조회 없이 만료")
    void expireMemberCoupons_onlyExpiredAvailableCoupons() {
        LocalDate today = LocalDate.now();
        Coupon expiredCoupon = saveCoupon(today.minusDays(1));
        Coupon lastDayCoupon = saveCoupon(today);
        MemberCoupon available1 = saveMemberCoupon(expiredCoupon, CouponState.AVAILABLE);
        MemberCoupon available2 = saveMemberCoupon(expiredCoupon, CouponState.AVAILABLE);
        MemberCoupon used = saveMemberCoupon(expiredCoupon, CouponState.USED);
        MemberCoupon lastDay = saveMemberCoupon(lastDayCoupon, CouponState.AVAILABLE);
        Statistics statistics = enabledStatistics();

        int expired = memberCouponService.expireMemberCoupons(today);

        assertThat(statistics.getEntityStatistics(MemberCoupon.class.getName()).getLoadCount()).isZero();
        assertThat(expired).isEqualTo(2);
        assertThat(stateOf(available1)).isEqualTo(CouponState.EXPIRED);
        assertThat(stateOf(available2)).isEqualTo(CouponState.EXPIRED);
        assertThat(stateOf(used)).isEqualTo(CouponState.USED);
        assertThat(stateOf(lastDay)).isEqualTo(CouponState.AVAILABLE);
    }

    @Test
    @DisplayName("리뷰 작성: 상품의 기존 리뷰 목록을 조회하지 않고 평점을 갱신")
    void saveReview_doesNotLoadExistingReviews() {
        ItemOption option = saveOption(10);
        Long itemId = option.getItem().getId();
        reviewService.save(itemId, reviewRequest(5), saveBuyerWithCompletedOrder(option));
        Long memberId = saveBuyerWithCompletedOrder(option);
        Statistics statistics = enabledStatistics();

        reviewService.save(itemId, reviewRequest(3), memberId);

        assertThat(statistics.getCollectionStatistics(Item.class.getName() + ".reviews").getLoadCount()).isZero();
        assertThat(reviewService.getReviewsByItem(itemId, PageRequest.of(0, 20)).getTotalElements()).isEqualTo(2);
        assertThat(itemRepository.findById(itemId).orElseThrow().getReviewCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("주문 목록: 회원은 자신의 주문만, 관리자는 전체 주문을 최신순으로 조회")
    void orderList_memberAndAdmin() {
        ItemOption option = saveOption(10);
        Member buyer = saveMember();
        Member other = saveMember();
        Long first = orderService.createInstantOrder(buyer.getId(), orderRequest(option, 1, null)).getOrderId();
        Long second = orderService.createInstantOrder(buyer.getId(), orderRequest(option, 1, null)).getOrderId();
        Long others = orderService.createInstantOrder(other.getId(), orderRequest(option, 1, null)).getOrderId();

        Page<OrderResponseDto> memberOrders = orderService.memberOrders(buyer.getId(), PageRequest.of(0, 20));
        Page<OrderResponseDto> allOrders = orderService.allOrderList(PageRequest.of(0, 3));

        assertThat(memberOrders.getTotalElements()).isEqualTo(2);
        assertThat(memberOrders.getContent()).extracting(OrderResponseDto::getOrderId).containsExactly(second, first);
        assertThat(allOrders.getTotalElements()).isEqualTo(orderRepository.count());
        assertThat(allOrders.getContent()).extracting(OrderResponseDto::getOrderId)
                .containsExactly(others, second, first);
    }

    @Test
    @DisplayName("카테고리 조회: 단건·하위·전체 조회가 같은 값을 돌려줌")
    void categoryResponses_haveSameFields() {
        Long parentId = categoryService.createCategory(categoryRequest("상위 카테고리", null)).getId();
        Long childId = categoryService.createCategory(categoryRequest("하위 카테고리", parentId)).getId();

        List<CategoryResponseDto> found = List.of(
                categoryService.getCategoryById(childId),
                categoryService.getCategoryChild(parentId).get(0),
                categoryService.getAllCategoryTest().stream()
                        .filter(category -> category.getId().equals(childId)).findFirst().orElseThrow()
        );

        assertThat(found).allSatisfy(category -> {
            assertThat(category.getId()).isEqualTo(childId);
            assertThat(category.getParentCategoryId()).isEqualTo(parentId);
            assertThat(category.getName()).isEqualTo("하위 카테고리");
            assertThat(category.getDepth()).isEqualTo(2);
        });
    }

    private CategoryRequestDto categoryRequest(String name, Long parentCategoryId) {
        CategoryRequestDto request = new CategoryRequestDto();
        request.setName(name);
        request.setParentCategoryId(parentCategoryId);
        return request;
    }

    private Statistics enabledStatistics() {
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        return statistics;
    }

    private Coupon saveCoupon(LocalDate validTo) {
        return couponRepository.save(Coupon.createCoupon(
                "만료 테스트", null, 1000, null, CouponType.FIXED, null, validTo.minusDays(7), validTo));
    }

    private MemberCoupon saveMemberCoupon(Coupon coupon, CouponState state) {
        return memberCouponRepository.save(MemberCoupon.builder()
                .member(saveMember())
                .coupon(coupon)
                .state(state)
                .issuedAt(LocalDate.now())
                .expiredAt(coupon.getValidTo())
                .build());
    }

    private CouponState stateOf(MemberCoupon memberCoupon) {
        return memberCouponRepository.findById(memberCoupon.getId()).orElseThrow().getState();
    }

    private Long saveBuyerWithCompletedOrder(ItemOption option) {
        Member buyer = saveMember();
        Long orderId = savePendingOrderWithReadyPayment(buyer, option);
        transactionTemplate.executeWithoutResult(status ->
                orderRepository.findById(orderId).orElseThrow().changeOrderState(OrderState.COMPLETED));
        return buyer.getId();
    }

    private ReviewRequestDto reviewRequest(long rating) {
        ReviewRequestDto request = new ReviewRequestDto();
        request.setRating(rating);
        request.setContent("후기");
        return request;
    }

    private PortOnePayment pgPayment(PaymentEntity payment, String status) {
        return new PortOnePayment(
                payment.getMerchantUid(), "imp-" + payment.getOrderId(), "pg-" + payment.getOrderId(), status,
                new PortOnePayment.Amount(1000L, 1000L)
        );
    }

    private Long savePendingOrderWithReadyPayment(Member buyer, ItemOption option) {
        return transactionTemplate.execute(status -> {
            ItemOption managedOption = itemOptionRepository.findById(option.getId()).orElseThrow();
            Address address = Address.builder().city("서울").street("테헤란로").zipCode("06236").build();
            Order order = Order.createOrder(buyer, address, null, List.of(OrderItem.createOrderItem(managedOption, 1)));
            order.finalizePrice(1000L, 0, 0);
            order.pay();
            orderRepository.save(order);
            paymentEntityRepository.save(PaymentEntity.createPayment(
                    order.getId(), buyer.getId(), order.getMerchantUid(), 1000L,
                    buyer.getEmail(), buyer.getMemberName(), buyer.getTel(), "kakaopay", "card"
            ));
            return order.getId();
        });
    }

    private OrderRequestDto orderRequest(ItemOption option, int quantity, Integer usePoint) {
        OrderItemRequestDto itemRequest = new OrderItemRequestDto();
        itemRequest.setItemId(option.getItem().getId());
        itemRequest.setOptionId(option.getId());
        itemRequest.setQuantity(quantity);

        kwh.cofshop.order.dto.request.AddressRequestDto address = new kwh.cofshop.order.dto.request.AddressRequestDto();
        address.setCity("서울");
        address.setStreet("테헤란로");
        address.setZipCode("06236");

        OrderRequestDto request = new OrderRequestDto();
        request.setAddress(address);
        request.setOrderItems(List.of(itemRequest));
        request.setUsePoint(usePoint);
        return request;
    }

    private Long savePaidOrderWithRefundRequest(Member buyer, ItemOption option) {
        return transactionTemplate.execute(status -> {
            ItemOption managedOption = itemOptionRepository.findById(option.getId()).orElseThrow();
            Address address = Address.builder().city("서울").street("테헤란로").zipCode("06236").build();
            Order order = Order.createOrder(buyer, address, null, List.of(OrderItem.createOrderItem(managedOption, 1)));
            order.finalizePrice(1000L, 0, 0);
            order.changeOrderState(OrderState.PAID);
            order.requestRefundRequest("단순 변심", LocalDateTime.now());
            orderRepository.save(order);

            PaymentEntity payment = PaymentEntity.createPayment(
                    order.getId(), buyer.getId(), order.getMerchantUid(), 1000L,
                    buyer.getEmail(), buyer.getMemberName(), buyer.getTel(), "kakaopay", "card"
            );
            payment.paymentSuccess("imp-" + order.getId(), "pg-" + order.getId(), 1000L, LocalDateTime.now());
            paymentEntityRepository.save(payment);
            return order.getId();
        });
    }

    private int stockOf(ItemOption option) {
        return itemOptionRepository.findById(option.getId()).orElseThrow().getStock();
    }

    private ItemOption saveOption(int stock) {
        return transactionTemplate.execute(status -> {
            Item item = itemRepository.save(Item.builder()
                    .itemName("커피")
                    .price(1000)
                    .deliveryFee(0)
                    .origin("브라질")
                    .seller(saveMember())
                    .build());
            return itemOptionRepository.save(ItemOption.createOption("기본", 0, stock, item));
        });
    }

    private Member saveMember() {
        String unique = UUID.randomUUID().toString().substring(0, 8);
        return memberRepository.save(Member.builder()
                .email(unique + "@example.com")
                .memberName("회원")
                .memberPwd("pw")
                .tel("010" + unique)
                .build());
    }
}
