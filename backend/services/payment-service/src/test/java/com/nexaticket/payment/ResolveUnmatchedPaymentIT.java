// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexaticket.payment.application.PaymentErrorCode;
import com.nexaticket.payment.application.command.RefundTransferHandlers;
import com.nexaticket.payment.application.command.ResolveUnmatchedPaymentHandler;
import com.nexaticket.payment.domain.port.RefundTransfers;
import com.nexaticket.payment.domain.port.UnmatchedPayments;
import com.nexaticket.payment.domain.port.UnmatchedPayments.Decision;
import com.nexaticket.payment.domain.port.UnmatchedPayments.Status;
import com.nexaticket.payment.support.FakePayos;
import com.nexaticket.payment.support.PaymentTestBase;
import com.nexaticket.platform.web.error.ApiException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Admin giải quyết khoản tiền treo (xác nhận đã thu / hoàn / từ chối) và xác nhận lệnh chuyển khoản hoàn, trên
 * PostgreSQL thật. Ordering là hàng giả điều khiển được: từ chối dứt khoát, hay không liên lạc được.
 *
 * <p>Bất biến cần giữ: chốt quyết định ({@code claim}) khiến hai quyết định không thể cùng thắng; gọi lặp cùng
 * quyết định không tạo lệnh chuyển khoản hay sự kiện thứ hai; Ordering từ chối thì nhả chốt để chọn lại; không
 * liên lạc được thì GIỮ chốt để kết cục chưa biết không bị đổi sang quyết định khác.
 */
class ResolveUnmatchedPaymentIT extends PaymentTestBase {

    private static final String TXN_PREFIX = "RS"
            + Long.toHexString(ThreadLocalRandom.current().nextLong(1L << 40)).toUpperCase(Locale.ROOT);

    private static int seq;

    @Autowired
    ResolveUnmatchedPaymentHandler resolve;

    @Autowired
    RefundTransferHandlers refundTransfers;

    @Autowired
    UnmatchedPayments unmatched;

    @Autowired
    FakePayos.FakeOrdering ordering;

    @Autowired
    PlatformTransactionManager txManager;

    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void reset() {
        ordering.reset();
    }

    private UUID pending(UUID orderId, long amount) {
        UUID id = UUID.randomUUID();
        String txn = TXN_PREFIX + "-" + (seq++);
        var row = new UnmatchedPayments.Unmatched(
                id,
                "PAYOS",
                txn,
                1_000_001L,
                orderId,
                "NT1000001",
                amount,
                3_000_000L,
                UnmatchedPayments.Reason.AMOUNT_MISMATCH,
                false,
                null,
                "Chuyển thiếu",
                Instant.now());
        new TransactionTemplate(txManager).execute(status -> unmatched.recordIfAbsent(row));
        return id;
    }

    private UnmatchedPayments.Stored stored(UUID id) {
        return unmatched.findById(id).orElseThrow();
    }

    private int count(String sql, Object... args) {
        Integer value = jdbc.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
    }

    private int resolvedEvents(UUID id, String decision) {
        return count(
                "SELECT count(*) FROM outbox WHERE event_type = 'payment.unmatched-resolved'"
                        + " AND payload->>'unmatchedPaymentId' = ? AND payload->>'decision' = ?",
                id.toString(),
                decision);
    }

    private int transfersFor(UUID sourceId) {
        return count("SELECT count(*) FROM refund_transfers WHERE source_id = ?", sourceId);
    }

    private static String codeOf(Runnable action) {
        try {
            action.run();
            return null;
        } catch (ApiException e) {
            return e.errorCode().code();
        }
    }

    // --- từ chối ---------------------------------------------------------------------------------------------

    @Test
    @DisplayName("REJECT không có ghi chú: NOTE_REQUIRED và khoản vẫn PENDING, chưa bị chốt")
    void tu_choi_can_ghi_chu() {
        UUID id = pending(UUID.randomUUID(), 500_000);

        assertThat(codeOf(() -> resolve.handle(id, Decision.REJECT, "   ", UUID.randomUUID())))
                .isEqualTo(PaymentErrorCode.NOTE_REQUIRED.code());

        assertThat(stored(id).status()).isEqualTo(Status.PENDING);
        assertThat(stored(id).resolvingDecision()).isNull();
    }

    @Test
    @DisplayName("REJECT có ghi chú: REJECTED, lưu người quyết định + ghi chú, KHÔNG gọi ordering, không tạo lệnh hoàn")
    void tu_choi() {
        UUID id = pending(UUID.randomUUID(), 500_000);
        UUID admin = UUID.randomUUID();

        var result = resolve.handle(id, Decision.REJECT, "Chuyển nhầm tài khoản, đã gọi khách", admin);

        assertThat(result.replay()).isFalse();
        var row = stored(id);
        assertThat(row.status()).isEqualTo(Status.REJECTED);
        assertThat(row.resolvedBy()).isEqualTo(admin);
        assertThat(row.resolutionNote()).isEqualTo("Chuyển nhầm tài khoản, đã gọi khách");
        assertThat(row.resolvedAt()).isNotNull();
        assertThat(ordering.resolved).isEmpty();
        assertThat(transfersFor(id)).isZero();
    }

    // --- xác nhận đã thu -------------------------------------------------------------------------------------

    @Test
    @DisplayName("CONFIRM_PAID: gọi ordering một lần, RESOLVED_PAID; gọi lặp là replay, không gọi ordering lần hai")
    void xac_nhan_da_thu() {
        UUID order = UUID.randomUUID();
        UUID id = pending(order, 3_000_000);
        UUID admin = UUID.randomUUID();

        var first = resolve.handle(id, Decision.CONFIRM_PAID, "Đã đối chiếu sao kê", admin);
        var second = resolve.handle(id, Decision.CONFIRM_PAID, "Đã đối chiếu sao kê", admin);

        assertThat(first.replay()).isFalse();
        assertThat(second.replay()).isTrue();
        assertThat(stored(id).status()).isEqualTo(Status.RESOLVED_PAID);
        assertThat(ordering.resolved).containsExactly("CONFIRM:" + order);
        assertThat(resolvedEvents(id, "CONFIRM_PAID")).isEqualTo(1);
    }

    @Test
    @DisplayName("CONFIRM_PAID khoản không gắn đơn nào: UNMATCHED_CANNOT_CONFIRM, chưa chốt gì")
    void xac_nhan_khong_co_don() {
        UUID id = pending(null, 700_000);

        assertThat(codeOf(() -> resolve.handle(id, Decision.CONFIRM_PAID, null, UUID.randomUUID())))
                .isEqualTo(PaymentErrorCode.UNMATCHED_CANNOT_CONFIRM.code());

        assertThat(stored(id).status()).isEqualTo(Status.PENDING);
        assertThat(stored(id).resolvingDecision()).isNull();
    }

    @Test
    @DisplayName("Ordering từ chối CONFIRM_PAID: ORDERING_REJECTED, chốt được NHẢ — admin chuyển sang REFUND được")
    void ordering_tu_choi_nha_chot() {
        UUID order = UUID.randomUUID();
        UUID id = pending(order, 3_000_000);
        ordering.rejectResolveWith = "SEATS_NO_LONGER_AVAILABLE";

        assertThat(codeOf(() -> resolve.handle(id, Decision.CONFIRM_PAID, null, UUID.randomUUID())))
                .isEqualTo(PaymentErrorCode.ORDERING_REJECTED.code());
        assertThat(stored(id).status()).isEqualTo(Status.PENDING);
        assertThat(stored(id).resolvingDecision()).isNull();

        ordering.rejectResolveWith = null;
        resolve.handle(id, Decision.REFUND, "Ghế đã bán, hoàn tiền", UUID.randomUUID());

        assertThat(stored(id).status()).isEqualTo(Status.RESOLVED_REFUNDED);
    }

    @Test
    @DisplayName(
            "Không liên lạc được ordering: GIỮ chốt — đổi sang quyết định khác bị chặn, gọi lại cùng quyết định thì xong")
    void ordering_chet_giu_chot() {
        UUID order = UUID.randomUUID();
        UUID id = pending(order, 3_000_000);
        UUID admin = UUID.randomUUID();
        ordering.resolveUnavailable = true;

        assertThat(codeOf(() -> resolve.handle(id, Decision.CONFIRM_PAID, null, admin)))
                .isEqualTo(PaymentErrorCode.ORDERING_UNAVAILABLE.code());
        assertThat(stored(id).status()).isEqualTo(Status.PENDING);
        assertThat(stored(id).resolvingDecision()).isEqualTo(Decision.CONFIRM_PAID);

        // Kết cục ở ordering CHƯA BIẾT (có thể đã PAID): không được phép hoàn tiền đè lên.
        assertThat(codeOf(() -> resolve.handle(id, Decision.REFUND, "x", admin)))
                .isEqualTo(PaymentErrorCode.UNMATCHED_DECISION_CONFLICT.code());

        ordering.resolveUnavailable = false;
        resolve.handle(id, Decision.CONFIRM_PAID, null, admin);

        assertThat(stored(id).status()).isEqualTo(Status.RESOLVED_PAID);
    }

    // --- hoàn ------------------------------------------------------------------------------------------------

    @Test
    @DisplayName(
            "REFUND: RESOLVED_REFUNDED, đúng MỘT lệnh chuyển khoản PENDING_TRANSFER và MỘT sự kiện; gọi lặp không nhân đôi")
    void hoan_tien() {
        UUID order = UUID.randomUUID();
        UUID id = pending(order, 3_000_000);
        UUID admin = UUID.randomUUID();

        resolve.handle(id, Decision.REFUND, "Khách yêu cầu hoàn", admin);
        var again = resolve.handle(id, Decision.REFUND, "Khách yêu cầu hoàn", admin);

        assertThat(again.replay()).isTrue();
        assertThat(stored(id).status()).isEqualTo(Status.RESOLVED_REFUNDED);
        assertThat(ordering.resolved).containsExactly("REFUND:" + order);
        assertThat(transfersFor(id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM refund_transfers WHERE source_id = ?", String.class, id))
                .isEqualTo("PENDING_TRANSFER");
        assertThat(jdbc.queryForObject(
                        "SELECT source_type FROM refund_transfers WHERE source_id = ?", String.class, id))
                .isEqualTo("SUSPENSE_REFUND");
        assertThat(resolvedEvents(id, "REFUND")).isEqualTo(1);
    }

    @Test
    @DisplayName("Khoản không gắn đơn vẫn hoàn được (không gọi ordering): tiền phải trả lại cho người gửi")
    void hoan_khong_co_don() {
        UUID id = pending(null, 700_000);

        resolve.handle(id, Decision.REFUND, "Mã lạ, trả lại người gửi", UUID.randomUUID());

        assertThat(stored(id).status()).isEqualTo(Status.RESOLVED_REFUNDED);
        assertThat(ordering.resolved).isEmpty();
        assertThat(transfersFor(id)).isEqualTo(1);
    }

    @Test
    @DisplayName("Đã giải quyết rồi thì không đổi quyết định: UNMATCHED_ALREADY_RESOLVED")
    void khong_doi_quyet_dinh() {
        UUID id = pending(UUID.randomUUID(), 1_000_000);
        UUID admin = UUID.randomUUID();
        resolve.handle(id, Decision.REJECT, "đã xử lý ngoài hệ thống", admin);

        assertThat(codeOf(() -> resolve.handle(id, Decision.REFUND, "x", admin)))
                .isEqualTo(PaymentErrorCode.UNMATCHED_ALREADY_RESOLVED.code());
        assertThat(stored(id).status()).isEqualTo(Status.REJECTED);
        assertThat(transfersFor(id)).isZero();
    }

    @Test
    @DisplayName("Khoản không tồn tại: UNMATCHED_NOT_FOUND")
    void khong_ton_tai() {
        assertThat(codeOf(() -> resolve.handle(UUID.randomUUID(), Decision.REFUND, "x", UUID.randomUUID())))
                .isEqualTo(PaymentErrorCode.UNMATCHED_NOT_FOUND.code());
    }

    @Test
    @DisplayName("Hai admin cùng bấm REFUND một khoản: chỉ MỘT lệnh chuyển khoản, một sự kiện")
    void hai_admin_cung_hoan() throws Exception {
        UUID id = pending(UUID.randomUUID(), 2_000_000);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<String>> results = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                results.add(pool.submit(() -> {
                    go.await();
                    return codeOf(() -> resolve.handle(id, Decision.REFUND, "hoàn", UUID.randomUUID()));
                }));
            }
            go.countDown();
            for (Future<String> f : results) {
                // Bên thua: hoặc thấy đã xong (replay, null) hoặc bị báo đang xử lý / đã giải quyết.
                assertThat(f.get(30, TimeUnit.SECONDS))
                        .isIn(
                                (Object) null,
                                PaymentErrorCode.UNMATCHED_DECISION_CONFLICT.code(),
                                PaymentErrorCode.UNMATCHED_ALREADY_RESOLVED.code());
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(stored(id).status()).isEqualTo(Status.RESOLVED_REFUNDED);
        assertThat(transfersFor(id)).isEqualTo(1);
        assertThat(resolvedEvents(id, "REFUND")).isEqualTo(1);
    }

    @Test
    @DisplayName("Hàng đợi liệt kê khoản PENDING và loại khoản đã giải quyết")
    void hang_doi() {
        UUID open = pending(UUID.randomUUID(), 100_001);
        UUID closed = pending(UUID.randomUUID(), 100_002);
        resolve.handle(closed, Decision.REJECT, "đóng", UUID.randomUUID());

        var ids = resolve.queue(Status.PENDING, 200).stream()
                .map(UnmatchedPayments.Stored::id)
                .toList();

        assertThat(ids).contains(open).doesNotContain(closed);
    }

    // --- lệnh chuyển khoản hoàn ------------------------------------------------------------------------------

    @Test
    @DisplayName("order.refunded giao hai lần: đúng MỘT lệnh ORDER_REFUND (UNIQUE source), lần hai trả false")
    void lenh_hoan_idempotent() {
        UUID requestId = UUID.randomUUID();

        boolean first = refundTransfers.record(requestId, UUID.randomUUID(), 1_200_000);
        boolean second = refundTransfers.record(requestId, UUID.randomUUID(), 1_200_000);

        assertThat(first).isTrue();
        assertThat(second).isFalse();
        assertThat(transfersFor(requestId)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                        "SELECT source_type FROM refund_transfers WHERE source_id = ?", String.class, requestId))
                .isEqualTo("ORDER_REFUND");
    }

    @Test
    @DisplayName("Số tiền hoàn không dương: bị từ chối ngay, không tạo lệnh")
    void lenh_hoan_so_tien_khong_duong() {
        UUID requestId = UUID.randomUUID();

        assertThatThrownBy(() -> refundTransfers.record(requestId, UUID.randomUUID(), 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(transfersFor(requestId)).isZero();
    }

    @Test
    @DisplayName("Xác nhận đã chuyển khoản: cần mã ngân hàng; xong thì REFUNDED + MỘT sự kiện; gọi lặp không phát thêm")
    void xac_nhan_da_chuyen_khoan() {
        UUID requestId = UUID.randomUUID();
        refundTransfers.record(requestId, UUID.randomUUID(), 900_000);
        UUID transferId =
                jdbc.queryForObject("SELECT id FROM refund_transfers WHERE source_id = ?", UUID.class, requestId);
        UUID admin = UUID.randomUUID();

        assertThat(codeOf(() -> refundTransfers.complete(transferId, " ", admin)))
                .isEqualTo(PaymentErrorCode.NOTE_REQUIRED.code());

        RefundTransfers.Transfer done = refundTransfers.complete(transferId, "FT26091012345", admin);
        RefundTransfers.Transfer again = refundTransfers.complete(transferId, "FT26091012345", admin);

        assertThat(done.status()).isEqualTo(RefundTransfers.Status.REFUNDED);
        assertThat(done.bankReference()).isEqualTo("FT26091012345");
        assertThat(done.completedBy()).isEqualTo(admin);
        assertThat(again.status()).isEqualTo(RefundTransfers.Status.REFUNDED);
        assertThat(count(
                        "SELECT count(*) FROM outbox WHERE event_type = 'payment.refund-transferred'"
                                + " AND payload->>'refundTransferId' = ?",
                        transferId.toString()))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("Xác nhận lệnh không tồn tại: REFUND_TRANSFER_NOT_FOUND")
    void xac_nhan_khong_ton_tai() {
        assertThat(codeOf(() -> refundTransfers.complete(UUID.randomUUID(), "FT1", UUID.randomUUID())))
                .isEqualTo(PaymentErrorCode.REFUND_TRANSFER_NOT_FOUND.code());
    }
}
