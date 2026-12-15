// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ledger.application.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nexaticket.kernel.money.Money;
import com.nexaticket.ledger.domain.model.AccountCode;
import com.nexaticket.ledger.domain.model.Direction;
import com.nexaticket.ledger.domain.model.JournalEntry;
import com.nexaticket.ledger.domain.model.Posting;
import com.nexaticket.ledger.domain.port.LedgerRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Ba bút toán hoàn tiền với repository giả: canh <b>định khoản</b> (tài khoản, chiều, số tiền), tính idempotent
 * theo khoá, và việc bút toán đảo trỏ về N1. Số dư thật trên PostgreSQL do {@code RecordRefundIT} canh.
 */
@ExtendWith(MockitoExtension.class)
class RecordRefundHandlerTest {

    private static final Instant NOW = Instant.parse("2026-09-10T03:00:00Z");

    private static final UUID HELD = UUID.fromString("00000000-0000-4000-8000-000000002011");
    private static final UUID REFUND_PAYABLE = UUID.fromString("00000000-0000-4000-8000-000000002020");
    private static final UUID SUSPENSE = UUID.fromString("00000000-0000-4000-8000-000000002030");
    private static final UUID REVENUE = UUID.fromString("00000000-0000-4000-8000-000000004010");
    private static final UUID ESCROW = UUID.fromString("00000000-0000-4000-8000-000000001010");

    @Mock
    LedgerRepository ledger;

    RecordRefundHandler handler;
    UUID org;
    UUID orderId;
    UUID requestId;

    @BeforeEach
    void setUp() {
        handler = new RecordRefundHandler(ledger);
        org = UUID.randomUUID();
        orderId = UUID.randomUUID();
        requestId = UUID.randomUUID();
        lenient().when(ledger.platformAccountId(AccountCode.REFUND_PAYABLE)).thenReturn(REFUND_PAYABLE);
        lenient().when(ledger.platformAccountId(AccountCode.SUSPENSE)).thenReturn(SUSPENSE);
        lenient().when(ledger.platformAccountId(AccountCode.COMMISSION_REVENUE)).thenReturn(REVENUE);
        lenient().when(ledger.platformAccountId(AccountCode.CASH_ESCROW)).thenReturn(ESCROW);
        lenient()
                .when(ledger.organizationAccountId(AccountCode.ORGANIZER_PAYABLE_HELD, org))
                .thenReturn(HELD);
        lenient().when(ledger.findByIdempotencyKey(any())).thenReturn(Optional.empty());
    }

    private JournalEntry appended() {
        ArgumentCaptor<JournalEntry> captor = ArgumentCaptor.forClass(JournalEntry.class);
        verify(ledger).append(captor.capture());
        return captor.getValue();
    }

    private static Posting line(JournalEntry entry, UUID account) {
        return entry.postings().stream()
                .filter(p -> p.accountId().equals(account))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Không có định khoản trên tài khoản " + account));
    }

    private RecordRefundHandler.OrderRefund orderRefund(long total, long commission) {
        return new RecordRefundHandler.OrderRefund(
                requestId, orderId, org, Money.ofVnd(total), Money.ofVnd(commission), NOW, "hoàn");
    }

    private JournalEntry entryWithKey(UUID id, String type, String key, JournalEntry.SourceRef source) {
        return JournalEntry.builder()
                .id(id)
                .entryType(type)
                .occurredAt(NOW)
                .source(source)
                .organizationId(org)
                .idempotencyKey(key)
                .createdBy("test")
                .debit(HELD, Money.ofVnd(100))
                .credit(REFUND_PAYABLE, Money.ofVnd(100))
                .build();
    }

    @Test
    @DisplayName("Đảo N1: hoàn 3.000.000, hoa hồng 150.000 → Nợ 2011 2.850.000 + Nợ 4010 150.000 / Có 2020 3.000.000")
    void dao_n1() {
        UUID id = handler.reverseOrderPayment(orderRefund(3_000_000, 150_000));

        JournalEntry entry = appended();
        assertThat(id).isEqualTo(entry.id());
        assertThat(entry.postings()).hasSize(3);
        assertThat(line(entry, HELD).direction()).isEqualTo(Direction.DEBIT);
        assertThat(line(entry, HELD).amount()).isEqualTo(Money.ofVnd(2_850_000));
        assertThat(line(entry, REVENUE).direction()).isEqualTo(Direction.DEBIT);
        assertThat(line(entry, REVENUE).amount()).isEqualTo(Money.ofVnd(150_000));
        assertThat(line(entry, REFUND_PAYABLE).direction()).isEqualTo(Direction.CREDIT);
        assertThat(line(entry, REFUND_PAYABLE).amount()).isEqualTo(Money.ofVnd(3_000_000));
        assertThat(entry.entryType()).isEqualTo("ORDER_REFUNDED");
        assertThat(entry.idempotencyKey()).isEqualTo("refund:" + requestId);
        assertThat(entry.organizationId()).isEqualTo(org);
        assertThat(entry.occurredAt()).isEqualTo(NOW);
    }

    @Test
    @DisplayName("Hoa hồng 0: không sinh dòng 0 đồng trên 4010")
    void dao_n1_khong_hoa_hong() {
        handler.reverseOrderPayment(orderRefund(1_000_000, 0));

        JournalEntry entry = appended();
        assertThat(entry.postings()).hasSize(2);
        assertThat(entry.postings()).noneMatch(p -> p.accountId().equals(REVENUE));
    }

    @Test
    @DisplayName("Bút toán đảo trỏ về N1 'order:<id>' khi N1 đã có")
    void dao_n1_tro_ve_n1() {
        UUID n1 = UUID.randomUUID();
        when(ledger.findByIdempotencyKey("order:" + orderId))
                .thenReturn(Optional.of(entryWithKey(
                        n1, "PAYMENT_CONFIRMED", "order:" + orderId, JournalEntry.SourceRef.payment(orderId))));

        handler.reverseOrderPayment(orderRefund(100, 0));

        assertThat(appended().reversesEntryId()).isEqualTo(n1);
    }

    @Test
    @DisplayName("Không có N1 (consumer order.paid chưa chạy tới): vẫn ghi, không trỏ về đâu")
    void dao_n1_khong_co_n1() {
        handler.reverseOrderPayment(orderRefund(100, 0));

        assertThat(appended().reversesEntryId()).isNull();
    }

    @Test
    @DisplayName("Yêu cầu hoàn đã ghi sổ: trả bút toán cũ, KHÔNG ghi lần hai")
    void idempotent_theo_khoa() {
        UUID existing = UUID.randomUUID();
        when(ledger.findByIdempotencyKey("refund:" + requestId))
                .thenReturn(Optional.of(entryWithKey(
                        existing, "ORDER_REFUNDED", "refund:" + requestId, JournalEntry.SourceRef.refund(requestId))));

        UUID id = handler.reverseOrderPayment(orderRefund(100, 0));

        assertThat(id).isEqualTo(existing);
        verify(ledger, never()).append(any());
    }

    @Test
    @DisplayName("Giải toả 2030 → 2020: Nợ 2030 / Có 2020, không gán tổ chức")
    void tien_treo_sang_phai_tra_hoan() {
        UUID unmatched = UUID.randomUUID();

        handler.reclassifySuspenseToRefund(
                new RecordRefundHandler.SuspenseRefund(unmatched, Money.ofVnd(750_000), NOW, "hoàn tiền treo"));

        JournalEntry entry = appended();
        assertThat(entry.postings()).hasSize(2);
        assertThat(line(entry, SUSPENSE).direction()).isEqualTo(Direction.DEBIT);
        assertThat(line(entry, SUSPENSE).amount()).isEqualTo(Money.ofVnd(750_000));
        assertThat(line(entry, REFUND_PAYABLE).direction()).isEqualTo(Direction.CREDIT);
        assertThat(entry.idempotencyKey()).isEqualTo("suspense-refund:" + unmatched);
        assertThat(entry.entryType()).isEqualTo("SUSPENSE_REFUND_DECIDED");
        assertThat(entry.organizationId()).isNull();
    }

    @Test
    @DisplayName("Chuyển khoản hoàn xong: Nợ 2020 / Có 1010; gọi lặp không ghi lần hai")
    void chuyen_khoan_hoan() {
        UUID transfer = UUID.randomUUID();
        var command = new RecordRefundHandler.RefundTransfer(transfer, Money.ofVnd(300_000), NOW, "đã chuyển");

        handler.recordRefundTransfer(command);

        JournalEntry entry = appended();
        assertThat(line(entry, REFUND_PAYABLE).direction()).isEqualTo(Direction.DEBIT);
        assertThat(line(entry, ESCROW).direction()).isEqualTo(Direction.CREDIT);
        assertThat(entry.idempotencyKey()).isEqualTo("refund-transfer:" + transfer);

        when(ledger.findByIdempotencyKey("refund-transfer:" + transfer)).thenReturn(Optional.of(entry));
        handler.recordRefundTransfer(command);

        // Vẫn chỉ đúng một lần append (lần đầu).
        verify(ledger).append(any());
    }
}
