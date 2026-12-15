// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexaticket.kernel.money.Money;
import com.nexaticket.ledger.domain.model.AccountCode;
import com.nexaticket.ledger.domain.port.LedgerRepository;
import com.nexaticket.ledger.infrastructure.amqp.UnmatchedPaymentListener;
import com.nexaticket.ledger.support.LedgerTestBase;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * {@code payment.unmatched} đi tới tận sổ cái thật: consumer → handler → PostgreSQL với role runtime.
 *
 * <p>Gọi thẳng {@link UnmatchedPaymentListener#onUnmatchedPayment} thay vì qua RabbitMQ — profile test tắt
 * listener container, và thứ cần kiểm là bút toán nằm trong database. Số dư tài khoản treo được so theo
 * <b>chênh lệch</b> trước/sau vì container {@code withReuse(true)} giữ lại các khoản của lần chạy trước.
 */
class UnmatchedPaymentListenerIT extends LedgerTestBase {

    @Autowired
    UnmatchedPaymentListener listener;

    @Autowired
    LedgerRepository ledger;

    @Autowired
    JdbcTemplate jdbc;

    private static Message unmatched(UUID id, long amount) {
        String body =
                """
                {"unmatchedPaymentId":"%s","provider":"PAYOS","providerTxnId":"TF-%s","payosOrderCode":1000001,
                 "orderId":null,"amountVnd":%d,"reason":"UNKNOWN_ORDER_CODE","receivedAt":"2026-09-09T03:05:00Z"}
                """
                        .formatted(id, id, amount);
        MessageProperties props = new MessageProperties();
        props.setMessageId(UUID.randomUUID().toString());
        props.setHeader("eventType", "payment.unmatched");
        props.setHeader("aggregateId", id.toString());
        return new Message(body.getBytes(StandardCharsets.UTF_8), props);
    }

    private int entriesFor(UUID id) {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM journal_entries WHERE idempotency_key = ?", Integer.class, "suspense:" + id);
        return count == null ? 0 : count;
    }

    @Test
    @DisplayName("Khoản chưa khớp: Nợ 1010 / Có 2030, số dư tài khoản treo tăng đúng số tiền, sổ vẫn cân")
    void treo_tien_vao_tai_khoan_treo() {
        UUID id = UUID.randomUUID();
        UUID suspense = ledger.platformAccountId(AccountCode.SUSPENSE);
        UUID escrow = ledger.platformAccountId(AccountCode.CASH_ESCROW);
        Money suspenseBefore = ledger.balanceOf(suspense);
        Money escrowBefore = ledger.balanceOf(escrow);

        listener.onUnmatchedPayment(unmatched(id, 2_999_999));

        assertThat(entriesFor(id)).isEqualTo(1);
        assertThat(ledger.balanceOf(suspense).minus(suspenseBefore)).isEqualTo(Money.ofVnd(2_999_999));
        assertThat(ledger.balanceOf(escrow).minus(escrowBefore)).isEqualTo(Money.ofVnd(2_999_999));
        assertThat(ledger.trialBalance().isBalanced()).isTrue();
        // Tiền chưa có chủ: bút toán không thuộc tổ chức nào.
        String org = jdbc.queryForObject(
                "SELECT organization_id::text FROM journal_entries WHERE idempotency_key = ?",
                String.class,
                "suspense:" + id);
        assertThat(org).isNull();
    }

    @Test
    @DisplayName("Outbox giao lại cùng một khoản: chỉ MỘT bút toán, số dư treo không nhân đôi")
    void giao_lai_chi_ghi_mot_lan() {
        UUID id = UUID.randomUUID();
        UUID suspense = ledger.platformAccountId(AccountCode.SUSPENSE);
        Money before = ledger.balanceOf(suspense);

        listener.onUnmatchedPayment(unmatched(id, 500_000));
        listener.onUnmatchedPayment(unmatched(id, 500_000));

        assertThat(entriesFor(id)).isEqualTo(1);
        assertThat(ledger.balanceOf(suspense).minus(before)).isEqualTo(Money.ofVnd(500_000));
    }

    @Test
    @DisplayName("Hai khoản khác nhau cộng dồn trong tài khoản treo, mỗi khoản một bút toán")
    void hai_khoan_cong_don() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID suspense = ledger.platformAccountId(AccountCode.SUSPENSE);
        Money before = ledger.balanceOf(suspense);

        listener.onUnmatchedPayment(unmatched(a, 100_000));
        listener.onUnmatchedPayment(unmatched(b, 250_000));

        assertThat(entriesFor(a)).isEqualTo(1);
        assertThat(entriesFor(b)).isEqualTo(1);
        assertThat(ledger.balanceOf(suspense).minus(before)).isEqualTo(Money.ofVnd(350_000));
    }
}
