// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexaticket.payment.domain.port.UnmatchedPayments;
import com.nexaticket.payment.support.PaymentTestBase;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sổ tiền chưa khớp trên PostgreSQL thật: idempotent theo giao dịch ngân hàng, sự kiện sổ cái nằm CÙNG
 * transaction với dòng ghi nhận, và hàng đợi thử lại việc đánh dấu đơn.
 *
 * <p>Mã giao dịch duy nhất cho mỗi lần chạy: container {@code withReuse(true)} giữ lại dòng của lần trước,
 * và khoá {@code (provider, provider_txn_id)} trùng sẽ biến ca "ghi mới" thành ca "đã có".
 */
class UnmatchedPaymentsIT extends PaymentTestBase {

    private static final String TXN_PREFIX = "UM"
            + Long.toHexString(ThreadLocalRandom.current().nextLong(1L << 40)).toUpperCase(Locale.ROOT);

    @Autowired
    UnmatchedPayments unmatched;

    @Autowired
    PlatformTransactionManager txManager;

    @Autowired
    JdbcTemplate jdbc;

    private TransactionTemplate tx() {
        return new TransactionTemplate(txManager);
    }

    private static UnmatchedPayments.Unmatched row(
            UUID id, String txn, UUID orderId, boolean orderAlreadyFlagged, String rawJson) {
        return new UnmatchedPayments.Unmatched(
                id,
                "PAYOS",
                txn,
                1_000_001L,
                orderId,
                "NT1000001",
                2_999_999L,
                3_000_000L,
                UnmatchedPayments.Reason.AMOUNT_MISMATCH,
                orderAlreadyFlagged,
                rawJson,
                "Chuyển thiếu",
                Instant.now());
    }

    private boolean record(UnmatchedPayments.Unmatched row) {
        return Boolean.TRUE.equals(tx().execute(status -> unmatched.recordIfAbsent(row)));
    }

    private int count(String sql, Object... args) {
        Integer value = jdbc.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
    }

    private int rowsFor(String txn) {
        return count("SELECT count(*) FROM unmatched_payments WHERE provider = 'PAYOS' AND provider_txn_id = ?", txn);
    }

    private int outboxFor(UUID aggregateId) {
        return count("SELECT count(*) FROM outbox WHERE aggregate_id = ?", aggregateId);
    }

    @Test
    @DisplayName("Ghi lần đầu: true, MỘT dòng unmatched_payments và MỘT sự kiện payment.unmatched mang đúng số tiền")
    void ghi_lan_dau() {
        UUID id = UUID.randomUUID();
        String txn = TXN_PREFIX + "-A";

        assertThat(record(row(id, txn, UUID.randomUUID(), false, "{\"raw\":true}")))
                .isTrue();

        assertThat(rowsFor(txn)).isEqualTo(1);
        assertThat(outboxFor(id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT event_type FROM outbox WHERE aggregate_id = ?", String.class, id))
                .isEqualTo("payment.unmatched");
        assertThat(jdbc.queryForObject("SELECT exchange FROM outbox WHERE aggregate_id = ?", String.class, id))
                .isEqualTo("nexaticket.payment");
        assertThat(jdbc.queryForObject(
                        "SELECT payload->>'amountVnd' FROM outbox WHERE aggregate_id = ?", String.class, id))
                .isEqualTo("2999999");
        assertThat(jdbc.queryForObject(
                        "SELECT payload->>'unmatchedPaymentId' FROM outbox WHERE aggregate_id = ?", String.class, id))
                .isEqualTo(id.toString());
    }

    @Test
    @DisplayName(
            "Cùng giao dịch ghi lần hai (webhook giao lại / đối soát chạy chồng): false, KHÔNG thêm dòng, KHÔNG thêm sự kiện")
    void ghi_lan_hai_khong_nhan_doi() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        String txn = TXN_PREFIX + "-B";

        assertThat(record(row(first, txn, UUID.randomUUID(), false, null))).isTrue();
        assertThat(record(row(second, txn, UUID.randomUUID(), false, null))).isFalse();

        assertThat(rowsFor(txn)).isEqualTo(1);
        // Dòng giữ lại là dòng ĐẦU, và chỉ nó có sự kiện: sổ cái chỉ nhận một bút toán treo cho giao dịch này.
        assertThat(outboxFor(first)).isEqualTo(1);
        assertThat(outboxFor(second)).isZero();
    }

    @Test
    @DisplayName("Hai giao dịch khác nhau trên cùng một đơn: cả hai được ghi, mỗi giao dịch một sự kiện")
    void hai_giao_dich_khac_nhau() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID order = UUID.randomUUID();

        assertThat(record(row(a, TXN_PREFIX + "-C1", order, false, null))).isTrue();
        assertThat(record(row(b, TXN_PREFIX + "-C2", order, false, null))).isTrue();

        assertThat(outboxFor(a)).isEqualTo(1);
        assertThat(outboxFor(b)).isEqualTo(1);
    }

    @Test
    @DisplayName("Transaction ngoài rollback: dòng ghi nhận VÀ sự kiện cùng mất — không có sự kiện mồ côi nào")
    void rollback_mat_ca_hai() {
        UUID id = UUID.randomUUID();
        String txn = TXN_PREFIX + "-D";

        assertThatThrownBy(() -> tx().executeWithoutResult(status -> {
                    unmatched.recordIfAbsent(row(id, txn, UUID.randomUUID(), false, null));
                    throw new IllegalStateException("rollback");
                }))
                .isInstanceOf(IllegalStateException.class);

        assertThat(rowsFor(txn)).isZero();
        assertThat(outboxFor(id)).isZero();
    }

    @Test
    @DisplayName("Payload thô không phải JSON: vẫn ghi được (lưu {}), không làm mất dòng ghi nhận của khoản tiền thật")
    void payload_khong_phai_json() {
        UUID id = UUID.randomUUID();
        String txn = TXN_PREFIX + "-E";

        assertThat(record(row(id, txn, UUID.randomUUID(), false, "đây không phải json")))
                .isTrue();

        assertThat(jdbc.queryForObject(
                        "SELECT raw_payload::text FROM unmatched_payments WHERE provider_txn_id = ?",
                        String.class,
                        txn))
                .isEqualTo("{}");
    }

    @Test
    @DisplayName("Payload JSON hợp lệ được lưu nguyên")
    void payload_json_hop_le() {
        String txn = TXN_PREFIX + "-F";

        record(row(UUID.randomUUID(), txn, UUID.randomUUID(), false, "{\"source\":\"reconcile\"}"));

        assertThat(jdbc.queryForObject(
                        "SELECT raw_payload->>'source' FROM unmatched_payments WHERE provider_txn_id = ?",
                        String.class,
                        txn))
                .isEqualTo("reconcile");
    }

    @Test
    @DisplayName("Hàng đợi thử lại: chỉ khoản CÓ đơn và CHƯA đánh dấu; markOrderFlagged đưa nó ra khỏi hàng đợi")
    void hang_doi_thu_lai() {
        UUID needsFlag = UUID.randomUUID();
        UUID alreadyFlagged = UUID.randomUUID();
        UUID noOrder = UUID.randomUUID();
        record(row(needsFlag, TXN_PREFIX + "-G1", UUID.randomUUID(), false, null));
        record(row(alreadyFlagged, TXN_PREFIX + "-G2", UUID.randomUUID(), true, null));
        record(row(noOrder, TXN_PREFIX + "-G3", null, true, null));

        List<UUID> waiting = unmatched.findAwaitingOrderFlag(1_000).stream()
                .map(UnmatchedPayments.Unmatched::id)
                .toList();

        assertThat(waiting).contains(needsFlag).doesNotContain(alreadyFlagged, noOrder);
        UnmatchedPayments.Unmatched loaded = unmatched.findAwaitingOrderFlag(1_000).stream()
                .filter(u -> u.id().equals(needsFlag))
                .findFirst()
                .orElseThrow();
        assertThat(loaded.amountVnd()).isEqualTo(2_999_999L);
        assertThat(loaded.expectedAmountVnd()).isEqualTo(3_000_000L);
        assertThat(loaded.reason()).isEqualTo(UnmatchedPayments.Reason.AMOUNT_MISMATCH);

        unmatched.markOrderFlagged(needsFlag);

        assertThat(unmatched.findAwaitingOrderFlag(1_000).stream().map(UnmatchedPayments.Unmatched::id))
                .doesNotContain(needsFlag);
    }

    @Test
    @DisplayName("Số tiền không dương bị database từ chối (ck_unmatched_amount) — không bao giờ treo 0đ")
    void so_tien_khong_duong() {
        UnmatchedPayments.Unmatched zero = new UnmatchedPayments.Unmatched(
                UUID.randomUUID(),
                "PAYOS",
                TXN_PREFIX + "-H",
                1_000_001L,
                null,
                null,
                0L,
                null,
                UnmatchedPayments.Reason.UNKNOWN_ORDER_CODE,
                true,
                null,
                "x",
                Instant.now());

        assertThatThrownBy(() -> record(zero))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }
}
