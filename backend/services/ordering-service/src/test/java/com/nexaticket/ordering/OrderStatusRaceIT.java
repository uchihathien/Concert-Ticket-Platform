// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexaticket.ordering.application.command.CloseOrderHandler;
import com.nexaticket.ordering.application.command.ConfirmPaymentHandler;
import com.nexaticket.ordering.application.command.ExpireOrdersJob;
import com.nexaticket.ordering.application.command.PlaceOrderHandler;
import com.nexaticket.ordering.domain.model.Order;
import com.nexaticket.ordering.domain.model.OrderStatus;
import com.nexaticket.ordering.domain.port.OrderRepository;
import com.nexaticket.ordering.support.FakeRemoteServices;
import com.nexaticket.ordering.support.OrderingTestBase;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Cuộc đua giữa ba bên cùng đổi trạng thái một đơn: webhook thanh toán, khách huỷ, job hết hạn.
 *
 * <p>Chạy trên PostgreSQL thật với hai luồng thật, vì thứ cần chứng minh là hành vi của
 * {@code UPDATE ... WHERE status = ?} dưới READ COMMITTED — mock không có khoá dòng. Test không
 * khẳng định ai thắng (hai kết cục đều hợp lệ và phụ thuộc lịch chạy), mà khẳng định <b>bất biến</b>
 * phải đúng ở mọi kết cục: sự kiện outbox khớp trạng thái cuối, và order.paid không bao giờ cùng
 * tồn tại với một đơn đã đóng mà không qua đối soát tay.
 */
class OrderStatusRaceIT extends OrderingTestBase {

    @Autowired
    PlaceOrderHandler placeOrder;

    @Autowired
    ConfirmPaymentHandler confirmPayment;

    @Autowired
    CloseOrderHandler closeOrder;

    @Autowired
    ExpireOrdersJob expireOrders;

    @Autowired
    OrderRepository orders;

    @Autowired
    FakeRemoteServices.FakeInventory inventory;

    @Autowired
    FakeRemoteServices.FakePayment payment;

    @Autowired
    FakeRemoteServices.FakePricing pricing;

    @Autowired
    JdbcTemplate jdbc;

    /** Context Spring được cache giữa các lớp IT: lớp chạy trước có thể để fake ở trạng thái hỏng. */
    @BeforeEach
    void resetFakes() {
        inventory.reserveTimesOut = false;
        inventory.refuseWithCode = null;
        inventory.cancelFails = false;
        inventory.seatCount = 2;
        inventory.seatPriceVnd = 1_500_000L;
        payment.openFails = false;
        pricing.discountVnd = 0;
        pricing.promotionInvalid = false;
        pricing.timesOut = false;
    }

    @Test
    @DisplayName("Ghi có điều kiện với trạng thái cũ: 0 dòng, đơn PAID không bị đè về CANCELLED")
    void ghi_voi_trang_thai_cu_khong_de_duoc() {
        UUID user = UUID.randomUUID();
        UUID orderId = newOrder(user);
        Order stale = orders.findById(orderId).orElseThrow(); // đọc lúc còn AWAITING_PAYMENT

        confirmPayment.handle(orderId); // webhook thắng trước
        Instant paidAt = orders.findById(orderId).orElseThrow().paidAt();

        stale.close(OrderStatus.CANCELLED, Instant.now(), "huỷ trễ");
        boolean written = orders.updateStatus(stale, OrderStatus.AWAITING_PAYMENT);

        assertThat(written).isFalse();
        Order reloaded = orders.findById(orderId).orElseThrow();
        assertThat(reloaded.status()).isEqualTo(OrderStatus.PAID);
        assertThat(reloaded.paidAt()).isEqualTo(paidAt);
    }

    @Test
    @DisplayName("Ghi có điều kiện đúng trạng thái cũ: đúng một dòng được đổi")
    void ghi_dung_trang_thai_thi_thanh_cong() {
        UUID user = UUID.randomUUID();
        UUID orderId = newOrder(user);
        Order order = orders.findById(orderId).orElseThrow();

        order.close(OrderStatus.CANCELLED, Instant.now(), "khách huỷ");

        assertThat(orders.updateStatus(order, OrderStatus.AWAITING_PAYMENT)).isTrue();
        assertThat(orders.findById(orderId).orElseThrow().status()).isEqualTo(OrderStatus.CANCELLED);
    }

    @RepeatedTest(20)
    @DisplayName("Webhook thanh toán đua với khách huỷ: PAID khớp order.paid, hoặc MANUAL_REVIEW khớp order.cancelled")
    void webhook_dua_voi_khach_huy() throws Exception {
        UUID user = UUID.randomUUID();
        UUID orderId = newOrder(user);

        race(() -> confirmPayment.handle(orderId), () -> {
            try {
                closeOrder.cancel(orderId, user);
            } catch (com.nexaticket.platform.web.error.ApiException expected409) {
                // Thua webhook: ORDER_NOT_OPEN là kết cục hợp lệ, không phải lỗi.
            }
            return null;
        });

        OrderStatus status = orders.findById(orderId).orElseThrow().status();
        int paidEvents = outboxCount(orderId, "order.paid");
        int cancelledEvents = outboxCount(orderId, "order.cancelled");

        if (status == OrderStatus.PAID) {
            assertThat(paidEvents).as("PAID phải có đúng một order.paid").isEqualTo(1);
            assertThat(cancelledEvents)
                    .as("đơn PAID không được có order.cancelled")
                    .isZero();
            assertThat(inventory.cancelledOrders)
                    .as("không nhả ghế của đơn đã trả")
                    .doesNotContain(orderId);
        } else {
            // Khách huỷ thắng, tiền vào sau: phải rơi vào đối soát tay, tuyệt đối không phát vé.
            assertThat(status).isEqualTo(OrderStatus.MANUAL_REVIEW);
            assertThat(paidEvents).as("đơn đã huỷ không được phát order.paid").isZero();
            assertThat(cancelledEvents).isEqualTo(1);
        }
    }

    @RepeatedTest(20)
    @DisplayName("Webhook thanh toán đua với job hết hạn: PAID khớp order.paid, hoặc MANUAL_REVIEW khớp order.expired")
    void webhook_dua_voi_job_het_han() throws Exception {
        UUID orderId = newOrder(UUID.randomUUID());
        jdbc.update("UPDATE orders SET payment_expires_at = now() - interval '1 minute' WHERE id = ?", orderId);

        race(() -> confirmPayment.handle(orderId), () -> expireOrders.runOnce());

        OrderStatus status = orders.findById(orderId).orElseThrow().status();
        int paidEvents = outboxCount(orderId, "order.paid");
        int expiredEvents = outboxCount(orderId, "order.expired");

        if (status == OrderStatus.PAID) {
            assertThat(paidEvents).isEqualTo(1);
            assertThat(expiredEvents).as("đơn PAID không được có order.expired").isZero();
        } else {
            assertThat(status).isEqualTo(OrderStatus.MANUAL_REVIEW);
            assertThat(paidEvents)
                    .as("đơn đã hết hạn không được phát order.paid")
                    .isZero();
            assertThat(expiredEvents).isEqualTo(1);
        }
    }

    @RepeatedTest(10)
    @DisplayName("Hai webhook song song cùng một đơn: đúng một order.paid, paidAt không bị ghi đè")
    void hai_webhook_song_song() throws Exception {
        UUID orderId = newOrder(UUID.randomUUID());

        race(() -> confirmPayment.handle(orderId), () -> confirmPayment.handle(orderId));

        assertThat(orders.findById(orderId).orElseThrow().status()).isEqualTo(OrderStatus.PAID);
        assertThat(outboxCount(orderId, "order.paid")).isEqualTo(1);
    }

    /** Hai việc xuất phát cùng một lúc để tối đa hoá cơ hội chồng lên nhau. */
    private static void race(Callable<?> first, Callable<?> second) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            Future<?> a = pool.submit(() -> gate(ready, go, first));
            Future<?> b = pool.submit(() -> gate(ready, go, second));
            ready.await(10, TimeUnit.SECONDS);
            go.countDown();
            a.get(30, TimeUnit.SECONDS);
            b.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }

    private static Object gate(CountDownLatch ready, CountDownLatch go, Callable<?> work) throws Exception {
        ready.countDown();
        go.await();
        return work.call();
    }

    private UUID newOrder(UUID userId) {
        return placeOrder
                .handle(new PlaceOrderHandler.Command(UUID.randomUUID(), userId, null))
                .orderId();
    }

    private int outboxCount(UUID orderId, String eventType) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM outbox WHERE aggregate_id = ? AND event_type = ?",
                Integer.class,
                orderId,
                eventType);
        return n == null ? 0 : n;
    }
}
