// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexaticket.kernel.refund.RefundPolicy;
import com.nexaticket.ordering.application.command.ConfirmPaymentHandler;
import com.nexaticket.ordering.application.command.ExpireOrdersJob;
import com.nexaticket.ordering.application.command.PlaceOrderHandler;
import com.nexaticket.ordering.application.command.RefundDecisionHandler;
import com.nexaticket.ordering.application.command.RefundRequestView;
import com.nexaticket.ordering.application.command.RefundTransactions.SuspenseOutcome;
import com.nexaticket.ordering.application.command.RequestRefundHandler;
import com.nexaticket.ordering.application.command.ResolveSuspenseHandler;
import com.nexaticket.ordering.domain.model.OrderStatus;
import com.nexaticket.ordering.domain.port.OrderRepository;
import com.nexaticket.ordering.support.FakeRemoteServices;
import com.nexaticket.ordering.support.OrderingTestBase;
import com.nexaticket.platform.web.error.ApiException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Hoàn tiền và giải quyết tiền treo trên PostgreSQL thật.
 *
 * <p>Thứ cần chứng minh không phải "đường vui chạy được" mà là các <b>bất biến</b>: gọi lặp không phát sự kiện
 * hai lần (sổ cái đảo N1 hai lần, ghế nhả hai lần), hai admin cùng duyệt thì đúng một bên thắng, và đơn có vé đã
 * soát không bao giờ bị hoàn tự động.
 */
class RefundFlowIT extends OrderingTestBase {

    @Autowired
    PlaceOrderHandler placeOrder;

    @Autowired
    ConfirmPaymentHandler confirmPayment;

    @Autowired
    ExpireOrdersJob expireOrders;

    @Autowired
    RequestRefundHandler requestRefund;

    @Autowired
    RefundDecisionHandler decide;

    @Autowired
    ResolveSuspenseHandler resolveSuspense;

    @Autowired
    OrderRepository orders;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    FakeRemoteServices.FakeRefundGuards guards;

    @Autowired
    FakeRemoteServices.FakeInventory inventory;

    @BeforeEach
    void resetFakes() {
        guards.reset();
        inventory.reclaimRefused = false;
        inventory.reclaimTimesOut = false;
    }

    // --- đường chính: khách xin, admin duyệt ------------------------------------------------------------------

    @Test
    @DisplayName("Khách xin → admin duyệt: đơn REFUNDED, yêu cầu APPROVED, đúng một order.refunded mang số tiền hoàn")
    void xin_roi_duyet() {
        UUID user = UUID.randomUUID();
        UUID order = paidOrder(user);

        RefundRequestView request = requestRefund.handle(
                order, user, "Không đi được", UUID.randomUUID().toString());
        assertThat(request.status()).isEqualTo("REQUESTED");
        assertThat(orders.findById(order).orElseThrow().status()).isEqualTo(OrderStatus.PAID);

        RefundRequestView approved = decide.approve(request.id(), UUID.randomUUID(), null);

        assertThat(approved.status()).isEqualTo("APPROVED");
        var reloaded = orders.findById(order).orElseThrow();
        assertThat(reloaded.status()).isEqualTo(OrderStatus.REFUNDED);
        // paidAt được giữ: mốc đó đã đi vào sổ cái.
        assertThat(reloaded.paidAt()).isNotNull();
        assertThat(reloaded.refundedAt()).isNotNull();
        assertThat(outboxCount(order, "order.refunded")).isEqualTo(1);
        assertThat(outboxField(order, "order.refunded", "refundAmountVnd"))
                .isEqualTo(String.valueOf(reloaded.total().amountVnd()));
        assertThat(outboxField(order, "order.refunded", "refundRequestId"))
                .isEqualTo(request.id().toString());
    }

    @Test
    @DisplayName("Duyệt hai lần: kết quả như nhau, vẫn đúng MỘT order.refunded (ledger không đảo N1 hai lần)")
    void duyet_hai_lan_khong_phat_kep() {
        UUID user = UUID.randomUUID();
        UUID order = paidOrder(user);
        RefundRequestView request =
                requestRefund.handle(order, user, "lý do", UUID.randomUUID().toString());
        UUID admin = UUID.randomUUID();

        RefundRequestView first = decide.approve(request.id(), admin, null);
        RefundRequestView second = decide.approve(request.id(), admin, null);

        assertThat(second.id()).isEqualTo(first.id());
        assertThat(second.status()).isEqualTo("APPROVED");
        assertThat(outboxCount(order, "order.refunded")).isEqualTo(1);
    }

    @Test
    @DisplayName("Khách gửi lại cùng Idempotency-Key: trả đúng yêu cầu cũ, chỉ một dòng trong bảng")
    void gui_lai_cung_khoa() {
        UUID user = UUID.randomUUID();
        UUID order = paidOrder(user);
        String key = UUID.randomUUID().toString();

        RefundRequestView a = requestRefund.handle(order, user, "lý do", key);
        RefundRequestView b = requestRefund.handle(order, user, "lý do", key);

        assertThat(b.id()).isEqualTo(a.id());
        assertThat(requestCount(order)).isEqualTo(1);
    }

    @Test
    @DisplayName("Đơn đã có yêu cầu mở: khoá mới vẫn trả yêu cầu đang mở, không tạo yêu cầu thứ hai")
    void khong_co_hai_yeu_cau_mo() {
        UUID user = UUID.randomUUID();
        UUID order = paidOrder(user);

        RefundRequestView a =
                requestRefund.handle(order, user, "lần 1", UUID.randomUUID().toString());
        RefundRequestView b =
                requestRefund.handle(order, user, "lần 2", UUID.randomUUID().toString());

        assertThat(b.id()).isEqualTo(a.id());
        assertThat(requestCount(order)).isEqualTo(1);
    }

    @Test
    @DisplayName("Đơn của người khác: 404 ORDER_NOT_FOUND, không lộ rằng đơn tồn tại")
    void don_cua_nguoi_khac() {
        UUID order = paidOrder(UUID.randomUUID());

        assertThat(codeOf(() -> requestRefund.handle(order, UUID.randomUUID(), "x", "k-" + UUID.randomUUID())))
                .isEqualTo("ORDER_NOT_FOUND");
        assertThat(codeOf(() -> requestRefund.history(order, UUID.randomUUID())))
                .isEqualTo("ORDER_NOT_FOUND");
    }

    // --- chốt chặn trước khi hoàn ----------------------------------------------------------------------------

    @Test
    @DisplayName("Có vé đã CHECK-IN: cả khách xin lẫn admin hoàn chủ động đều bị chặn, đơn vẫn PAID, không phát gì")
    void chan_khi_da_check_in() {
        UUID user = UUID.randomUUID();
        UUID order = paidOrder(user);
        guards.checkedIn = 1;

        assertThat(codeOf(() -> requestRefund.handle(order, user, "x", "k-" + UUID.randomUUID())))
                .isEqualTo("REFUND_BLOCKED_CHECKED_IN");
        assertThat(codeOf(() -> decide.refundOrder(order, UUID.randomUUID(), "x", "a-" + UUID.randomUUID())))
                .isEqualTo("REFUND_BLOCKED_CHECKED_IN");

        assertThat(orders.findById(order).orElseThrow().status()).isEqualTo(OrderStatus.PAID);
        assertThat(outboxCount(order, "order.refunded")).isZero();
        assertThat(requestCount(order)).isZero();
    }

    @Test
    @DisplayName("Khách xin lúc chưa ai check-in, sau đó vé bị soát rồi mới duyệt: duyệt bị chặn")
    void check_in_giua_luc_xin_va_duyet() {
        UUID user = UUID.randomUUID();
        UUID order = paidOrder(user);
        RefundRequestView request =
                requestRefund.handle(order, user, "x", UUID.randomUUID().toString());

        guards.checkedIn = 2;

        assertThat(codeOf(() -> decide.approve(request.id(), UUID.randomUUID(), null)))
                .isEqualTo("REFUND_BLOCKED_CHECKED_IN");
        assertThat(orders.findById(order).orElseThrow().status()).isEqualTo(OrderStatus.PAID);
        assertThat(outboxCount(order, "order.refunded")).isZero();
    }

    @Test
    @DisplayName("Chính sách không cho hoàn / suất đã diễn / không hỏi được: từ chối bằng mã đúng, không tạo yêu cầu")
    void chinh_sach_va_gio_dien() {
        UUID user = UUID.randomUUID();
        UUID order = paidOrder(user);

        guards.policy = Optional.of(new RefundPolicy(false, 0));
        assertThat(codeOf(() -> requestRefund.handle(order, user, "x", "k1-" + UUID.randomUUID())))
                .isEqualTo("REFUND_NOT_ELIGIBLE");

        guards.policy = Optional.of(new RefundPolicy(true, 0));
        guards.showStartsAt = Optional.of(Instant.now().minus(Duration.ofHours(1)));
        assertThat(codeOf(() -> requestRefund.handle(order, user, "x", "k2-" + UUID.randomUUID())))
                .isEqualTo("REFUND_NOT_ELIGIBLE");

        guards.showStartsAt = Optional.of(Instant.now().plus(Duration.ofDays(3)));
        guards.unavailable = true;
        // Không hỏi được thì KHÔNG đoán: 503, không phải cho qua.
        assertThat(codeOf(() -> requestRefund.handle(order, user, "x", "k3-" + UUID.randomUUID())))
                .isEqualTo("REFUND_CHECK_UNAVAILABLE");

        assertThat(requestCount(order)).isZero();
    }

    @Test
    @DisplayName("Sự kiện chưa khai chính sách: vẫn mở yêu cầu để admin xem, không từ chối oan")
    void chinh_sach_chua_khai() {
        UUID user = UUID.randomUUID();
        UUID order = paidOrder(user);
        guards.policy = Optional.empty();

        assertThat(requestRefund
                        .handle(order, user, "x", UUID.randomUUID().toString())
                        .status())
                .isEqualTo("REQUESTED");
    }

    @Test
    @DisplayName("Đơn chưa thanh toán: không xin hoàn được")
    void don_chua_thanh_toan() {
        UUID user = UUID.randomUUID();
        UUID order = placeOrder
                .handle(new PlaceOrderHandler.Command(UUID.randomUUID(), user, null))
                .orderId();

        assertThat(codeOf(() -> requestRefund.handle(order, user, "x", "k-" + UUID.randomUUID())))
                .isEqualTo("REFUND_NOT_ELIGIBLE");
    }

    // --- admin chủ động / từ chối ------------------------------------------------------------------------------

    @Test
    @DisplayName("Admin hoàn chủ động với cùng khoá hai lần: đúng một yêu cầu, đúng một order.refunded")
    void admin_hoan_chu_dong_idempotent() {
        UUID order = paidOrder(UUID.randomUUID());
        UUID admin = UUID.randomUUID();
        String key = UUID.randomUUID().toString();

        RefundRequestView a = decide.refundOrder(order, admin, "Sự cố tổ chức", key);
        RefundRequestView b = decide.refundOrder(order, admin, "Sự cố tổ chức", key);

        assertThat(b.id()).isEqualTo(a.id());
        assertThat(a.source()).isEqualTo("ADMIN");
        assertThat(orders.findById(order).orElseThrow().status()).isEqualTo(OrderStatus.REFUNDED);
        assertThat(outboxCount(order, "order.refunded")).isEqualTo(1);
        assertThat(requestCount(order)).isEqualTo(1);
    }

    @Test
    @DisplayName("Khách đã có yêu cầu mở, admin hoàn chủ động: duyệt CHÍNH yêu cầu đó, không tạo thêm")
    void admin_hoan_khi_khach_da_xin() {
        UUID user = UUID.randomUUID();
        UUID order = paidOrder(user);
        RefundRequestView asked =
                requestRefund.handle(order, user, "x", UUID.randomUUID().toString());

        RefundRequestView done = decide.refundOrder(
                order, UUID.randomUUID(), "đồng ý", UUID.randomUUID().toString());

        assertThat(done.id()).isEqualTo(asked.id());
        assertThat(done.status()).isEqualTo("APPROVED");
        assertThat(requestCount(order)).isEqualTo(1);
        assertThat(outboxCount(order, "order.refunded")).isEqualTo(1);
    }

    @Test
    @DisplayName("Từ chối bắt buộc có lý do; từ chối xong đơn vẫn PAID, khách đọc được lý do, và được xin lại")
    void tu_choi() {
        UUID user = UUID.randomUUID();
        UUID order = paidOrder(user);
        RefundRequestView request =
                requestRefund.handle(order, user, "x", UUID.randomUUID().toString());

        assertThatThrownBy(() -> decide.reject(request.id(), UUID.randomUUID(), "  "))
                .isInstanceOf(IllegalArgumentException.class);

        RefundRequestView rejected = decide.reject(request.id(), UUID.randomUUID(), "Vé đã được dùng");

        assertThat(rejected.status()).isEqualTo("REJECTED");
        assertThat(rejected.adminNote()).isEqualTo("Vé đã được dùng");
        assertThat(orders.findById(order).orElseThrow().status()).isEqualTo(OrderStatus.PAID);
        assertThat(outboxCount(order, "order.refund-rejected")).isEqualTo(1);
        assertThat(outboxCount(order, "order.refunded")).isZero();
        assertThat(requestRefund.history(order, user))
                .extracting(RefundRequestView::adminNote)
                .contains("Vé đã được dùng");

        // Từ chối xong thì không còn yêu cầu mở: khách được xin lại.
        RefundRequestView again =
                requestRefund.handle(order, user, "xin lại", UUID.randomUUID().toString());
        assertThat(again.id()).isNotEqualTo(request.id());
    }

    @Test
    @DisplayName("Yêu cầu đã bị từ chối thì không thể duyệt: REFUND_ALREADY_DECIDED")
    void khong_duyet_yeu_cau_da_tu_choi() {
        UUID user = UUID.randomUUID();
        UUID order = paidOrder(user);
        RefundRequestView request =
                requestRefund.handle(order, user, "x", UUID.randomUUID().toString());
        decide.reject(request.id(), UUID.randomUUID(), "không đủ điều kiện");

        assertThat(codeOf(() -> decide.approve(request.id(), UUID.randomUUID(), null)))
                .isEqualTo("REFUND_ALREADY_DECIDED");
        assertThat(outboxCount(order, "order.refunded")).isZero();
    }

    @Test
    @DisplayName("Hai admin cùng duyệt một yêu cầu: dù ai thắng, đơn REFUNDED và order.refunded đúng MỘT lần")
    void hai_admin_cung_duyet() throws Exception {
        UUID user = UUID.randomUUID();
        UUID order = paidOrder(user);
        RefundRequestView request =
                requestRefund.handle(order, user, "x", UUID.randomUUID().toString());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<String>> results = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                results.add(pool.submit(() -> {
                    go.await();
                    return codeOf(() -> decide.approve(request.id(), UUID.randomUUID(), null));
                }));
            }
            go.countDown();
            for (Future<String> f : results) {
                String code = f.get(30, TimeUnit.SECONDS);
                // Bên thua hoặc thấy APPROVED (trả lại như cũ, code null) hoặc bị báo đã quyết định xong.
                assertThat(code).isIn((Object) null, "REFUND_ALREADY_DECIDED");
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(orders.findById(order).orElseThrow().status()).isEqualTo(OrderStatus.REFUNDED);
        assertThat(outboxCount(order, "order.refunded")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM refund_requests WHERE id = ?", String.class, request.id()))
                .isEqualTo("APPROVED");
    }

    // --- tiền treo --------------------------------------------------------------------------------------------

    @Test
    @DisplayName(
            "CONFIRM_PAID: tiền khớp → đơn MANUAL_REVIEW thành PAID, giành lại ghế, order.paid kèm unmatchedPaymentId")
    void xac_nhan_da_thu() {
        UUID order = reviewOrder();
        UUID unmatched = UUID.randomUUID();
        long total = orders.findById(order).orElseThrow().total().amountVnd();

        assertThat(resolveSuspense.confirmPaid(order, unmatched, total)).isEqualTo(SuspenseOutcome.APPLIED);

        var reloaded = orders.findById(order).orElseThrow();
        assertThat(reloaded.status()).isEqualTo(OrderStatus.PAID);
        assertThat(reloaded.paidAt()).isNotNull();
        assertThat(reloaded.resolvedUnmatchedId()).isEqualTo(unmatched);
        assertThat(inventory.reclaimedOrders).contains(order);
        assertThat(outboxCount(order, "order.paid")).isEqualTo(1);
        // Ledger dựa vào trường này để ghi Nợ 2030 thay vì Nợ 1010 lần hai.
        assertThat(outboxField(order, "order.paid", "unmatchedPaymentId")).isEqualTo(unmatched.toString());
    }

    @Test
    @DisplayName("CONFIRM_PAID gọi lặp: ALREADY_APPLIED, không thêm order.paid (không phát vé đôi)")
    void xac_nhan_lap() {
        UUID order = reviewOrder();
        UUID unmatched = UUID.randomUUID();
        long total = orders.findById(order).orElseThrow().total().amountVnd();

        resolveSuspense.confirmPaid(order, unmatched, total);
        SuspenseOutcome second = resolveSuspense.confirmPaid(order, unmatched, total);

        assertThat(second).isEqualTo(SuspenseOutcome.ALREADY_APPLIED);
        assertThat(outboxCount(order, "order.paid")).isEqualTo(1);
    }

    @Test
    @DisplayName("CONFIRM_PAID với số tiền khác tổng đơn: SUSPENSE_MISMATCH, đơn không đổi, không đụng tới ghế")
    void xac_nhan_sai_so_tien() {
        UUID order = reviewOrder();
        long total = orders.findById(order).orElseThrow().total().amountVnd();

        assertThat(codeOf(() -> resolveSuspense.confirmPaid(order, UUID.randomUUID(), total - 1)))
                .isEqualTo("SUSPENSE_MISMATCH");

        assertThat(orders.findById(order).orElseThrow().status()).isEqualTo(OrderStatus.MANUAL_REVIEW);
        assertThat(inventory.reclaimedOrders).doesNotContain(order);
        assertThat(outboxCount(order, "order.paid")).isZero();
    }

    @Test
    @DisplayName("CONFIRM_PAID khi ghế đã bán cho người khác: SEATS_NO_LONGER_AVAILABLE, đơn giữ MANUAL_REVIEW")
    void xac_nhan_het_ghe() {
        UUID order = reviewOrder();
        long total = orders.findById(order).orElseThrow().total().amountVnd();
        inventory.reclaimRefused = true;

        assertThat(codeOf(() -> resolveSuspense.confirmPaid(order, UUID.randomUUID(), total)))
                .isEqualTo("SEATS_NO_LONGER_AVAILABLE");

        assertThat(orders.findById(order).orElseThrow().status()).isEqualTo(OrderStatus.MANUAL_REVIEW);
        assertThat(outboxCount(order, "order.paid")).isZero();
    }

    @Test
    @DisplayName("CONFIRM_PAID khi không liên lạc được inventory: CHECKOUT_UNAVAILABLE, đơn không đổi (thử lại được)")
    void xac_nhan_inventory_chet() {
        UUID order = reviewOrder();
        long total = orders.findById(order).orElseThrow().total().amountVnd();
        inventory.reclaimTimesOut = true;

        assertThat(codeOf(() -> resolveSuspense.confirmPaid(order, UUID.randomUUID(), total)))
                .isEqualTo("CHECKOUT_UNAVAILABLE");
        assertThat(orders.findById(order).orElseThrow().status()).isEqualTo(OrderStatus.MANUAL_REVIEW);
    }

    @Test
    @DisplayName("Hoàn tiền treo: MANUAL_REVIEW → REFUNDED bằng order.review-refunded (không phải order.refunded)")
    void hoan_tien_treo() {
        UUID order = reviewOrder();
        UUID unmatched = UUID.randomUUID();

        assertThat(resolveSuspense.refundSuspense(order, unmatched, "khách chuyển nhầm"))
                .isEqualTo(SuspenseOutcome.APPLIED);

        assertThat(orders.findById(order).orElseThrow().status()).isEqualTo(OrderStatus.REFUNDED);
        // Đơn chưa từng PAID: không đảo N1, không trừ doanh thu analytics, không thu hồi vé.
        assertThat(outboxCount(order, "order.review-refunded")).isEqualTo(1);
        assertThat(outboxCount(order, "order.refunded")).isZero();

        assertThat(resolveSuspense.refundSuspense(order, unmatched, "khách chuyển nhầm"))
                .isEqualTo(SuspenseOutcome.ALREADY_APPLIED);
        assertThat(outboxCount(order, "order.review-refunded")).isEqualTo(1);
    }

    // --- ràng buộc cơ sở dữ liệu (V0104) ------------------------------------------------------------------------

    @Test
    @DisplayName("V0104: đơn PAID không có paid_at bị database từ chối; đơn chưa trả mà có paid_at cũng vậy")
    void rang_buoc_paid_at() {
        UUID paid = paidOrder(UUID.randomUUID());
        UUID awaiting = placeOrder
                .handle(new PlaceOrderHandler.Command(UUID.randomUUID(), UUID.randomUUID(), null))
                .orderId();

        assertThatThrownBy(() -> jdbc.update("UPDATE orders SET paid_at = NULL WHERE id = ?", paid))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE orders SET paid_at = now() WHERE id = ?", awaiting))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("V0104: một yêu cầu REJECTED phải có ghi chú; mỗi đơn chỉ một yêu cầu REQUESTED/APPROVED")
    void rang_buoc_yeu_cau() {
        UUID user = UUID.randomUUID();
        UUID order = paidOrder(user);
        RefundRequestView request =
                requestRefund.handle(order, user, "x", UUID.randomUUID().toString());

        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE refund_requests SET status = 'REJECTED', decided_by = ?, decided_at = now() WHERE id = ?",
                        UUID.randomUUID(),
                        request.id()))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbc.update(
                        """
                        INSERT INTO refund_requests (id, order_id, user_id, source, reason, status, refund_amount_vnd,
                                                     idempotency_key, requested_at)
                        VALUES (?, ?, ?, 'USER', 'trùng', 'REQUESTED', 1000, ?, now())
                        """,
                        UUID.randomUUID(),
                        order,
                        user,
                        "dup-" + UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // --- helpers ----------------------------------------------------------------------------------------------

    private UUID paidOrder(UUID user) {
        UUID order = placeOrder
                .handle(new PlaceOrderHandler.Command(UUID.randomUUID(), user, null))
                .orderId();
        confirmPayment.handle(order);
        assertThat(orders.findById(order).orElseThrow().status()).isEqualTo(OrderStatus.PAID);
        return order;
    }

    /** Đơn MANUAL_REVIEW: hết hạn rồi tiền mới vào — đúng đường dẫn tới một khoản tiền treo. */
    private UUID reviewOrder() {
        UUID order = placeOrder
                .handle(new PlaceOrderHandler.Command(UUID.randomUUID(), UUID.randomUUID(), null))
                .orderId();
        jdbc.update("UPDATE orders SET payment_expires_at = now() - interval '1 minute' WHERE id = ?", order);
        expireOrders.runOnce();
        assertThat(confirmPayment.handle(order)).isEqualTo(ConfirmPaymentHandler.Outcome.MANUAL_REVIEW);
        return order;
    }

    private int outboxCount(UUID orderId, String eventType) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM outbox WHERE aggregate_id = ? AND event_type = ?",
                Integer.class,
                orderId,
                eventType);
        return n == null ? 0 : n;
    }

    private String outboxField(UUID orderId, String eventType, String field) {
        return jdbc.queryForObject(
                "SELECT payload->>? FROM outbox WHERE aggregate_id = ? AND event_type = ? LIMIT 1",
                String.class,
                field,
                orderId,
                eventType);
    }

    private int requestCount(UUID orderId) {
        Integer n =
                jdbc.queryForObject("SELECT COUNT(*) FROM refund_requests WHERE order_id = ?", Integer.class, orderId);
        return n == null ? 0 : n;
    }

    private static String codeOf(Runnable action) {
        try {
            action.run();
            return null;
        } catch (ApiException e) {
            return e.errorCode().code();
        }
    }
}
