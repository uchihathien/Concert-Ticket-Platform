// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.nexaticket.payment.application.PaymentErrorCode;
import com.nexaticket.payment.application.command.CancelIntentHandler;
import com.nexaticket.payment.application.command.ExpireIntentsJob;
import com.nexaticket.payment.application.command.HandlePayosWebhookHandler;
import com.nexaticket.payment.application.command.OpenIntentHandler;
import com.nexaticket.payment.application.command.ReconcilePaymentsJob;
import com.nexaticket.payment.domain.model.PaymentStatus;
import com.nexaticket.payment.domain.port.PaymentIntentRepository;
import com.nexaticket.payment.domain.port.PayosGateway;
import com.nexaticket.payment.infrastructure.payos.PayosSignature;
import com.nexaticket.payment.support.FakePayos;
import com.nexaticket.payment.support.PaymentTestBase;
import com.nexaticket.platform.web.error.ApiException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * T2 từ đầu đến cuối trên PostgreSQL thật: tiền vào muộn / thiếu / lạ không còn chỉ là một dòng log — nó
 * nằm trong {@code unmatched_payments}, có sự kiện cho sổ cái, và đơn liên quan được đánh dấu.
 *
 * <p>Ba đường vào cùng một đích: webhook payOS, job đối soát, và đường kiểm-trước-khi-huỷ. Mã giao dịch
 * duy nhất cho mỗi lần chạy (container {@code withReuse(true)} giữ lại dòng của lần trước).
 */
class LatePaymentQuarantineIT extends PaymentTestBase {

    private static final long AMOUNT = 1_500_000L;
    private static final Instant ANCIENT = Instant.parse("2000-01-01T00:00:00Z");

    private static final String TXN_PREFIX = "LQ"
            + Long.toHexString(ThreadLocalRandom.current().nextLong(1L << 40)).toUpperCase(Locale.ROOT);

    @Autowired
    OpenIntentHandler openIntent;

    @Autowired
    HandlePayosWebhookHandler webhook;

    @Autowired
    ExpireIntentsJob expireIntents;

    @Autowired
    ReconcilePaymentsJob reconcileJob;

    @Autowired
    CancelIntentHandler cancelIntent;

    @Autowired
    PaymentIntentRepository intents;

    @Autowired
    FakePayos.FakePayosGateway payos;

    @Autowired
    FakePayos.FakeOrdering ordering;

    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void reset() {
        payos.reset();
        ordering.reset();
    }

    private UUID open(Instant expiresAt) {
        UUID orderId = UUID.randomUUID();
        openIntent.handle(new OpenIntentHandler.Command(orderId, UUID.randomUUID(), AMOUNT, expiresAt));
        return orderId;
    }

    private long codeOf(UUID orderId) {
        return intents.findByOrder(orderId).orElseThrow().payosOrderCode();
    }

    private UUID openExpiredAndClosed() {
        UUID orderId = open(Instant.now().minus(Duration.ofMinutes(1)));
        expireIntents.runOnce();
        assertThat(intents.findByOrder(orderId).orElseThrow().status()).isEqualTo(PaymentStatus.EXPIRED);
        return orderId;
    }

    private Map<String, Object> unmatchedRow(String txn) {
        return jdbc.queryForMap(
                "SELECT id, reason, amount_vnd, expected_amount_vnd, order_id, order_flagged, status"
                        + " FROM unmatched_payments WHERE provider_txn_id = ?",
                txn);
    }

    private int unmatchedCount(String txn) {
        Integer value = jdbc.queryForObject(
                "SELECT count(*) FROM unmatched_payments WHERE provider_txn_id = ?", Integer.class, txn);
        return value == null ? 0 : value;
    }

    private int outboxCount(Object unmatchedId) {
        Integer value =
                jdbc.queryForObject("SELECT count(*) FROM outbox WHERE aggregate_id = ?", Integer.class, unmatchedId);
        return value == null ? 0 : value;
    }

    // ---- Webhook payOS ---------------------------------------------------------------------

    @Test
    @DisplayName(
            "Tiền tới SAU khi intent hết hạn: vào unmatched_payments (LATE_PAYMENT), có sự kiện sổ cái, đơn sang MANUAL_REVIEW")
    void tien_den_muon() {
        UUID orderId = openExpiredAndClosed();
        String txn = TXN_PREFIX + "-LATE";

        HandlePayosWebhookHandler.Outcome outcome =
                webhook.handle(signedWebhook(codeOf(orderId), AMOUNT, txn, "00", true));

        assertThat(outcome.outcome()).isEqualTo("NOT_PENDING");
        Map<String, Object> row = unmatchedRow(txn);
        assertThat(row.get("reason")).isEqualTo("LATE_PAYMENT");
        assertThat(row.get("amount_vnd")).isEqualTo(AMOUNT);
        assertThat(row.get("order_id")).isEqualTo(orderId);
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(row.get("order_flagged")).isEqualTo(true);
        // Sự kiện cho sổ cái nằm cùng transaction với dòng ghi nhận.
        assertThat(outboxCount(row.get("id"))).isEqualTo(1);
        assertThat(ordering.flagged).containsExactly(orderId);
        assertThat(ordering.confirmed).doesNotContain(orderId);
    }

    @Test
    @DisplayName("Webhook giao lại cùng giao dịch: vẫn MỘT dòng, MỘT sự kiện, đơn chỉ bị đánh dấu MỘT lần")
    void webhook_giao_lai_khong_treo_hai_lan() {
        UUID orderId = openExpiredAndClosed();
        String txn = TXN_PREFIX + "-REDELIVER";
        String body = signedWebhook(codeOf(orderId), AMOUNT, txn, "00", true);

        webhook.handle(body);
        webhook.handle(body);

        assertThat(unmatchedCount(txn)).isEqualTo(1);
        assertThat(outboxCount(unmatchedRow(txn).get("id"))).isEqualTo(1);
        assertThat(ordering.flagged).containsExactly(orderId);
    }

    @Test
    @DisplayName(
            "Ordering sập lúc đánh dấu đơn: khoản tiền VẪN được ghi (không rollback); job đối soát đánh dấu lại sau")
    void ordering_sap_thi_job_danh_dau_lai() {
        UUID orderId = openExpiredAndClosed();
        String txn = TXN_PREFIX + "-ORDDOWN";
        ordering.unavailable = true;

        HandlePayosWebhookHandler.Outcome outcome =
                webhook.handle(signedWebhook(codeOf(orderId), AMOUNT, txn, "00", true));

        // Webhook vẫn trả "đã nhận": lý do từ chối không đổi ở lần giao lại thứ hai mươi.
        assertThat(outcome.authentic()).isTrue();
        assertThat(outcome.outcome()).isEqualTo("NOT_PENDING");
        assertThat(unmatchedRow(txn).get("order_flagged")).isEqualTo(false);
        assertThat(ordering.flagged).isEmpty();

        ordering.unavailable = false;
        ReconcilePaymentsJob.Summary summary = reconcileJob.runOnce();

        assertThat(summary.ran()).isTrue();
        assertThat(summary.ordersFlagged()).isGreaterThanOrEqualTo(1);
        assertThat(unmatchedRow(txn).get("order_flagged")).isEqualTo(true);
        assertThat(ordering.flagged).contains(orderId);
    }

    @Test
    @DisplayName(
            "Trả THIẾU: intent vẫn PENDING, phần đã nhận vào tài khoản treo kèm số tiền đơn cần, đơn sang MANUAL_REVIEW")
    void tra_thieu() {
        UUID orderId = open(Instant.now().plus(Duration.ofMinutes(15)));
        String txn = TXN_PREFIX + "-SHORT";

        HandlePayosWebhookHandler.Outcome outcome =
                webhook.handle(signedWebhook(codeOf(orderId), AMOUNT - 1_000, txn, "00", true));

        assertThat(outcome.outcome()).isEqualTo("AMOUNT_MISMATCH");
        assertThat(intents.findByOrder(orderId).orElseThrow().status()).isEqualTo(PaymentStatus.PENDING);
        Map<String, Object> row = unmatchedRow(txn);
        assertThat(row.get("reason")).isEqualTo("AMOUNT_MISMATCH");
        assertThat(row.get("amount_vnd")).isEqualTo(AMOUNT - 1_000);
        assertThat(row.get("expected_amount_vnd")).isEqualTo(AMOUNT);
        assertThat(ordering.flagged).containsExactly(orderId);
        assertThat(ordering.confirmed).isEmpty();
    }

    @Test
    @DisplayName("orderCode trong dải ta cấp mà không có intent: tiền vẫn vào tài khoản treo, không có đơn để đánh dấu")
    void order_code_la() {
        String txn = TXN_PREFIX + "-UNKNOWN";

        HandlePayosWebhookHandler.Outcome outcome = webhook.handle(signedWebhook(9_999_001L, AMOUNT, txn, "00", true));

        assertThat(outcome.outcome()).isEqualTo("UNKNOWN_REFERENCE");
        Map<String, Object> row = unmatchedRow(txn);
        assertThat(row.get("reason")).isEqualTo("UNKNOWN_ORDER_CODE");
        assertThat(row.get("order_id")).isNull();
        assertThat(row.get("order_flagged")).isEqualTo(true);
        assertThat(ordering.flagged).isEmpty();
    }

    @Test
    @DisplayName("Webhook THỬ của payOS (orderCode 123): được nhận, KHÔNG treo thành tiền thật trong sổ cái")
    void webhook_thu() {
        String txn = TXN_PREFIX + "-PROBE";

        HandlePayosWebhookHandler.Outcome outcome = webhook.handle(signedWebhook(123L, 3_000L, txn, "00", true));

        assertThat(outcome.authentic()).isTrue();
        assertThat(unmatchedCount(txn)).isZero();
    }

    @Test
    @DisplayName("Trả đủ trong hạn: đường thường, KHÔNG có dòng treo nào")
    void tra_du_khong_treo() {
        UUID orderId = open(Instant.now().plus(Duration.ofMinutes(15)));
        String txn = TXN_PREFIX + "-OK";

        HandlePayosWebhookHandler.Outcome outcome =
                webhook.handle(signedWebhook(codeOf(orderId), AMOUNT, txn, "00", true));

        assertThat(outcome.outcome()).isEqualTo("CONFIRMED");
        assertThat(unmatchedCount(txn)).isZero();
        assertThat(ordering.confirmed).containsExactly(orderId);
    }

    // ---- Job đối soát ----------------------------------------------------------------------

    @Test
    @DisplayName(
            "Webhook MẤT: intent PENDING mà payOS báo đã thu được job xác nhận; chạy lần hai không xác nhận lần nữa")
    void job_khoi_phuc_webhook_mat() {
        UUID orderId = open(Instant.now().plus(Duration.ofMinutes(15)));
        jdbc.update("UPDATE payment_intents SET created_at = ? WHERE order_id = ?", Timestamp.from(ANCIENT), orderId);
        payos.settlements.put(codeOf(orderId), new PayosGateway.Settlement("PAID", AMOUNT, TXN_PREFIX + "-LOST"));

        ReconcilePaymentsJob.Summary first = reconcileJob.runOnce();

        assertThat(first.recovered()).isGreaterThanOrEqualTo(1);
        assertThat(intents.findByOrder(orderId).orElseThrow().status()).isEqualTo(PaymentStatus.CONFIRMED);
        assertThat(ordering.confirmed).containsExactly(orderId);

        reconcileJob.runOnce();

        // Idempotent: intent đã CONFIRMED rời tập ứng viên, Ordering không bị báo lần hai.
        assertThat(ordering.confirmed).containsExactly(orderId);
    }

    @Test
    @DisplayName("Tiền vào link ĐÃ ĐÓNG (webhook mất): job tìm ra và treo khoản tiền, đánh dấu đơn")
    void job_tim_tien_vao_link_da_dong() {
        UUID orderId = openExpiredAndClosed();
        jdbc.update("UPDATE payment_intents SET created_at = ? WHERE order_id = ?", Timestamp.from(ANCIENT), orderId);
        String txn = TXN_PREFIX + "-CLOSEDLINK";
        payos.settlements.put(codeOf(orderId), new PayosGateway.Settlement("PAID", AMOUNT, txn));

        reconcileJob.runOnce();

        Map<String, Object> row = unmatchedRow(txn);
        assertThat(row.get("reason")).isEqualTo("LATE_PAYMENT");
        assertThat(row.get("order_id")).isEqualTo(orderId);
        assertThat(ordering.flagged).contains(orderId);

        // Chạy lại: intent đã được hỏi nên không bị hỏi lại, và dù có hỏi cũng không treo lần hai.
        reconcileJob.runOnce();
        assertThat(unmatchedCount(txn)).isEqualTo(1);
    }

    @Test
    @DisplayName("payOS không phản hồi: job dừng lượt, không đánh mốc đã-hỏi cho intent nào, không ném")
    void payos_sap_thi_job_dung() {
        UUID orderId = open(Instant.now().plus(Duration.ofMinutes(15)));
        jdbc.update("UPDATE payment_intents SET created_at = ? WHERE order_id = ?", Timestamp.from(ANCIENT), orderId);
        payos.unavailable = true;

        ReconcilePaymentsJob.Summary summary = reconcileJob.runOnce();

        assertThat(summary.providerDown()).isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT last_reconciled_at FROM payment_intents WHERE order_id = ?", Timestamp.class, orderId))
                .isNull();
    }

    // ---- Huỷ intent: hỏi payOS trước ---------------------------------------------------------

    @Test
    @DisplayName("Huỷ khi payOS đã thu tiền: KHÔNG huỷ mù, không đóng link; khoản tiền đi vào đường xác nhận")
    void huy_khi_payos_da_thu_tien() {
        UUID orderId = open(Instant.now().plus(Duration.ofMinutes(15)));
        long code = codeOf(orderId);
        payos.settlements.put(code, new PayosGateway.Settlement("PAID", AMOUNT, TXN_PREFIX + "-CANCELPAID"));

        boolean cancelled = cancelIntent.handle(orderId);

        assertThat(cancelled).isFalse();
        assertThat(payos.cancelled).doesNotContain(code);
        assertThat(intents.findByOrder(orderId).orElseThrow().status()).isEqualTo(PaymentStatus.CONFIRMED);
        assertThat(ordering.confirmed).containsExactly(orderId);
    }

    @Test
    @DisplayName("Huỷ khi payOS đã thu tiền VÀ đơn đã đóng: tiền vào tài khoản treo (ORDER_CLOSED), không phát vé")
    void huy_khi_da_thu_tien_va_don_da_dong() {
        UUID orderId = open(Instant.now().plus(Duration.ofMinutes(15)));
        String txn = TXN_PREFIX + "-CANCELCLOSED";
        payos.settlements.put(codeOf(orderId), new PayosGateway.Settlement("PAID", AMOUNT, txn));
        ordering.orderAlreadyClosed = true;

        assertThat(cancelIntent.handle(orderId)).isFalse();

        Map<String, Object> row = unmatchedRow(txn);
        assertThat(row.get("reason")).isEqualTo("ORDER_CLOSED");
        assertThat(row.get("order_flagged")).isEqualTo(true);
        // Ordering đã tự chuyển đơn sang MANUAL_REVIEW khi trả lời — không cần gọi flag-review.
        assertThat(ordering.flagged).isEmpty();
    }

    @Test
    @DisplayName("Huỷ khi không hỏi được payOS: ném PAYOS_UNAVAILABLE và intent VẪN PENDING (không huỷ mù)")
    void huy_khi_payos_sap() {
        UUID orderId = open(Instant.now().plus(Duration.ofMinutes(15)));
        payos.unavailable = true;

        assertThatThrownBy(() -> cancelIntent.handle(orderId)).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.errorCode()).isEqualTo(PaymentErrorCode.PAYOS_UNAVAILABLE);
        });

        assertThat(intents.findByOrder(orderId).orElseThrow().status()).isEqualTo(PaymentStatus.PENDING);
        assertThat(payos.cancelled).isEmpty();
    }

    @Test
    @DisplayName("Huỷ khi payOS xác nhận chưa có tiền: đóng link rồi mới ghi CANCELLED")
    void huy_binh_thuong() {
        UUID orderId = open(Instant.now().plus(Duration.ofMinutes(15)));
        long code = codeOf(orderId);

        assertThat(cancelIntent.handle(orderId)).isTrue();

        assertThat(payos.fetched).contains(code);
        assertThat(payos.cancelled).contains(code);
        assertThat(intents.findByOrder(orderId).orElseThrow().status()).isEqualTo(PaymentStatus.CANCELLED);
    }

    /** Webhook đã ký thật bằng checksum key của test — cùng cách với {@code WebhookEdgeCasesIT}. */
    private static String signedWebhook(long orderCode, long amountVnd, String reference, String code, boolean ok) {
        ObjectNode data = new ObjectMapper().createObjectNode();
        data.put("orderCode", orderCode);
        data.put("amount", amountVnd);
        data.put("description", "NT" + orderCode);
        data.put("accountNumber", "V3CAS" + orderCode);
        data.put("reference", reference);
        data.put("transactionDateTime", "2026-09-09 10:25:00");
        data.put("currency", "VND");
        data.put("paymentLinkId", "link-" + orderCode);
        data.put("code", code);
        data.put("desc", ok ? "Thanh cong" : "That bai");

        String signature = PayosSignature.sign(data, PaymentTestBase.CHECKSUM_KEY);
        return "{\"code\":\"%s\",\"desc\":\"%s\",\"success\":%s,\"data\":%s,\"signature\":\"%s\"}"
                .formatted(code, ok ? "success" : "failed", ok, data, signature);
    }
}
