// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexaticket.payment.application.command.OpenIntentHandler;
import com.nexaticket.payment.domain.model.PaymentIntent;
import com.nexaticket.payment.domain.port.PaymentIntentRepository;
import com.nexaticket.payment.support.FakePayos;
import com.nexaticket.payment.support.PaymentTestBase;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Câu SQL chọn intent cần đối soát — thứ mà mock không trả lời được: điều kiện PENDING/đã đóng, mốc
 * {@code last_reconciled_at}, hạn {@code lookback}, và thứ tự cũ nhất trước.
 *
 * <p>Không so sánh cả danh sách: container {@code withReuse(true)} còn intent của các lần chạy khác. Mỗi ca
 * chỉ hỏi "intent CỦA TÔI có nằm trong tập ứng viên không", và đặt {@code created_at} rất cũ để nó nằm đầu
 * hàng, không bị cắt bởi {@code LIMIT}.
 */
class ReconcileCandidatesIT extends PaymentTestBase {

    private static final long AMOUNT = 1_500_000L;
    private static final Instant ANCIENT = Instant.parse("2000-01-01T00:00:00Z");

    @Autowired
    OpenIntentHandler openIntent;

    @Autowired
    PaymentIntentRepository intents;

    @Autowired
    FakePayos.FakePayosGateway payos;

    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void reset() {
        payos.reset();
    }

    private UUID open(Instant expiresAt) {
        UUID orderId = UUID.randomUUID();
        openIntent.handle(new OpenIntentHandler.Command(orderId, UUID.randomUUID(), AMOUNT, expiresAt));
        return orderId;
    }

    private UUID openOld() {
        UUID orderId = open(Instant.now().plus(Duration.ofMinutes(15)));
        setCreatedAt(orderId, ANCIENT);
        return orderId;
    }

    private void setCreatedAt(UUID orderId, Instant at) {
        jdbc.update("UPDATE payment_intents SET created_at = ? WHERE order_id = ?", Timestamp.from(at), orderId);
    }

    private void close(UUID orderId, String status) {
        jdbc.update("UPDATE payment_intents SET status = ?, cancelled_at = now() WHERE order_id = ?", status, orderId);
    }

    private List<UUID> candidates() {
        return candidates(1_000);
    }

    private List<UUID> candidates(int batch) {
        return intents
                .findReconcileCandidates(
                        new PaymentIntentRepository.ReconcileWindow(
                                Instant.now(),
                                Duration.ofMinutes(2),
                                Duration.ofMinutes(10),
                                Duration.ofMinutes(5),
                                Duration.ofDays(3)),
                        batch)
                .stream()
                .map(PaymentIntent::orderId)
                .toList();
    }

    @Test
    @DisplayName("PENDING vừa mở (chưa quá pendingGrace) chưa bị hỏi; đủ tuổi thì được hỏi")
    void pending_moi_mo_chua_hoi() {
        UUID orderId = open(Instant.now().plus(Duration.ofMinutes(15)));

        assertThat(candidates()).doesNotContain(orderId);

        setCreatedAt(orderId, ANCIENT);
        assertThat(candidates()).contains(orderId);
    }

    @Test
    @DisplayName("Vừa hỏi xong (trong recheckInterval): không hỏi lại; quá 10 phút: hỏi lại")
    void khong_hoi_lai_ngay() {
        UUID orderId = openOld();
        assertThat(candidates()).contains(orderId);

        intents.markReconciled(orderId, Instant.now().minus(Duration.ofMinutes(1)));
        assertThat(candidates()).doesNotContain(orderId);

        intents.markReconciled(orderId, Instant.now().minus(Duration.ofMinutes(11)));
        assertThat(candidates()).contains(orderId);
    }

    @Test
    @DisplayName("Intent đã đóng nằm trong lookback: được hỏi; hỏi xong SAU hạn link + closedGrace thì rời danh sách")
    void intent_dong_duoc_hoi_mot_lan_sau_han_link() {
        // Hạn link đã qua 30 phút.
        UUID orderId = open(Instant.now().minus(Duration.ofMinutes(30)));
        setCreatedAt(orderId, ANCIENT);
        close(orderId, "EXPIRED");
        assertThat(candidates()).contains(orderId);

        // Hỏi lúc link mới hết hạn 2 phút: payOS còn có thể nhận tiền vào link → phải hỏi lại sau đó.
        jdbc.update(
                "UPDATE payment_intents SET last_reconciled_at = expires_at + interval '2 minutes' WHERE order_id = ?",
                orderId);
        assertThat(candidates()).contains(orderId);

        // Hỏi lúc link đã hết hạn 6 phút (> closedGrace 5 phút): xong, không hỏi nữa.
        jdbc.update(
                "UPDATE payment_intents SET last_reconciled_at = expires_at + interval '6 minutes' WHERE order_id = ?",
                orderId);
        assertThat(candidates()).doesNotContain(orderId);
    }

    @Test
    @DisplayName("Intent huỷ (CANCELLED) cũng được xét như intent hết hạn")
    void intent_huy_cung_duoc_xet() {
        UUID orderId = open(Instant.now().minus(Duration.ofMinutes(30)));
        setCreatedAt(orderId, ANCIENT);
        close(orderId, "CANCELLED");

        assertThat(candidates()).contains(orderId);
    }

    @Test
    @DisplayName("Intent đóng đã quá lookback (10 ngày): bị bỏ — không hỏi payOS mãi về dữ liệu cũ")
    void qua_lookback_thi_bo() {
        UUID orderId = open(Instant.now().minus(Duration.ofDays(10)));
        setCreatedAt(orderId, ANCIENT);
        close(orderId, "EXPIRED");

        assertThat(candidates()).doesNotContain(orderId);
    }

    @Test
    @DisplayName("Intent đã CONFIRMED: không hỏi")
    void da_xac_nhan_khong_hoi() {
        UUID orderId = openOld();
        jdbc.update(
                "UPDATE payment_intents SET status = 'CONFIRMED', provider = 'PAYOS', provider_txn_id = ?,"
                        + " paid_amount_vnd = ?, confirmed_at = now() WHERE order_id = ?",
                "CF-" + UUID.randomUUID(),
                AMOUNT,
                orderId);

        assertThat(candidates()).doesNotContain(orderId);
    }

    @Test
    @DisplayName("Intent thời SePay (không có link payOS): không hỏi — không có mã nào để hỏi")
    void intent_cu_khong_co_link() {
        UUID orderId = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO payment_intents (order_id, organization_id, reference, amount_vnd, status,
                                             vietqr_payload, bank_bin, bank_account_number, expires_at, created_at)
                VALUES (?, ?, ?, ?, 'PENDING', 'x', '970422', '123', now() + interval '1 hour', ?)
                """,
                orderId,
                UUID.randomUUID(),
                "NTLEG" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                AMOUNT,
                Timestamp.from(ANCIENT));

        assertThat(candidates()).doesNotContain(orderId);
    }

    @Test
    @DisplayName("Cũ nhất trước: intent tạo sớm hơn đứng trước intent tạo muộn hơn")
    void cu_nhat_truoc() {
        UUID older = open(Instant.now().plus(Duration.ofMinutes(15)));
        UUID newer = open(Instant.now().plus(Duration.ofMinutes(15)));
        setCreatedAt(older, Instant.parse("1990-01-01T00:00:00Z"));
        setCreatedAt(newer, Instant.parse("1990-02-01T00:00:00Z"));

        List<UUID> ordered = candidates();

        assertThat(ordered).contains(older, newer);
        assertThat(ordered.indexOf(older)).isLessThan(ordered.indexOf(newer));
    }

    @Test
    @DisplayName("Batch size được tôn trọng: không bao giờ trả nhiều hơn LIMIT")
    void ton_trong_batch() {
        openOld();
        openOld();

        assertThat(candidates(1)).hasSizeLessThanOrEqualTo(1);
    }
}
