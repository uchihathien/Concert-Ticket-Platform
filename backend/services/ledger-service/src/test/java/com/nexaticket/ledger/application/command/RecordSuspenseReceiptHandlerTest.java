// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ledger.application.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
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
import org.mockito.ArgumentCaptor;

/**
 * Tiền vào mà không thành vé: Nợ 1010 / Có 2030 (tài khoản treo). Repository giả — canh <b>định khoản</b>;
 * số dư thật trên PostgreSQL do {@code UnmatchedPaymentListenerIT} canh.
 */
class RecordSuspenseReceiptHandlerTest {

    private static final Instant RECEIVED = Instant.parse("2026-09-09T03:05:00Z");
    private static final UUID ESCROW = UUID.fromString("00000000-0000-4000-8000-000000001010");
    private static final UUID SUSPENSE = UUID.fromString("00000000-0000-4000-8000-000000002030");

    private LedgerRepository ledger;
    private RecordSuspenseReceiptHandler handler;
    private UUID unmatchedId;

    @BeforeEach
    void setUp() {
        ledger = mock(LedgerRepository.class);
        lenient().when(ledger.platformAccountId(AccountCode.CASH_ESCROW)).thenReturn(ESCROW);
        lenient().when(ledger.platformAccountId(AccountCode.SUSPENSE)).thenReturn(SUSPENSE);
        lenient().when(ledger.findByIdempotencyKey(any())).thenReturn(Optional.empty());
        handler = new RecordSuspenseReceiptHandler(ledger);
        unmatchedId = UUID.randomUUID();
    }

    private RecordSuspenseReceiptHandler.Command command(long amount) {
        return new RecordSuspenseReceiptHandler.Command(unmatchedId, Money.ofVnd(amount), RECEIVED, "memo");
    }

    private JournalEntry appended() {
        ArgumentCaptor<JournalEntry> captor = ArgumentCaptor.forClass(JournalEntry.class);
        verify(ledger).append(captor.capture());
        return captor.getValue();
    }

    @Test
    @DisplayName("Định khoản: Nợ 1010 Tiền ký quỹ / Có 2030 Tài khoản treo, cùng một số tiền, đúng hai dòng")
    void dinh_khoan() {
        UUID id = handler.handle(command(2_999_999));

        JournalEntry entry = appended();
        assertThat(id).isEqualTo(entry.id());
        assertThat(entry.postings()).hasSize(2);
        Posting debit =
                entry.postings().stream().filter(Posting::isDebit).findFirst().orElseThrow();
        Posting credit =
                entry.postings().stream().filter(p -> !p.isDebit()).findFirst().orElseThrow();
        assertThat(debit.accountId()).isEqualTo(ESCROW);
        assertThat(debit.direction()).isEqualTo(Direction.DEBIT);
        assertThat(credit.accountId()).isEqualTo(SUSPENSE);
        assertThat(credit.direction()).isEqualTo(Direction.CREDIT);
        assertThat(debit.amount()).isEqualTo(Money.ofVnd(2_999_999));
        assertThat(credit.amount()).isEqualTo(Money.ofVnd(2_999_999));
        assertThat(entry.total()).isEqualTo(Money.ofVnd(2_999_999));
    }

    @Test
    @DisplayName(
            "Đầu bút toán: khoá 'suspense:<id>', KHÔNG gán tổ chức, thời điểm là lúc nhận tiền, nguồn là khoản chưa khớp")
    void dau_but_toan() {
        handler.handle(command(100_000));

        JournalEntry entry = appended();
        assertThat(entry.entryType()).isEqualTo("UNMATCHED_PAYMENT_RECEIVED");
        assertThat(entry.idempotencyKey()).isEqualTo("suspense:" + unmatchedId);
        // Tiền chưa có chủ: gán bừa cho một tổ chức sẽ làm số dư của họ sai đi một khoản họ không có quyền gì.
        assertThat(entry.organizationId()).isNull();
        assertThat(entry.occurredAt()).isEqualTo(RECEIVED);
        assertThat(entry.source()).isEqualTo(JournalEntry.SourceRef.payment(unmatchedId));
        assertThat(entry.memo()).isEqualTo("memo");
        assertThat(entry.createdBy()).isEqualTo("ledger-service");
    }

    @Test
    @DisplayName("Message giao lại (khoá đã có): trả về bút toán cũ, KHÔNG ghi bút toán thứ hai")
    void idempotent() {
        JournalEntry existing = mock(JournalEntry.class);
        UUID existingId = UUID.randomUUID();
        when(existing.id()).thenReturn(existingId);
        when(ledger.findByIdempotencyKey("suspense:" + unmatchedId)).thenReturn(Optional.of(existing));

        UUID id = handler.handle(command(100_000));

        assertThat(id).isEqualTo(existingId);
        verify(ledger, never()).append(any());
    }

    @Test
    @DisplayName("Hai khoản khác nhau có hai khoá khác nhau — không khoản nào nuốt khoản kia")
    void khoa_theo_tung_khoan() {
        var a = new RecordSuspenseReceiptHandler.Command(UUID.randomUUID(), Money.ofVnd(1), RECEIVED, "a");
        var b = new RecordSuspenseReceiptHandler.Command(UUID.randomUUID(), Money.ofVnd(1), RECEIVED, "b");

        assertThat(a.idempotencyKey()).isNotEqualTo(b.idempotencyKey());
    }
}
