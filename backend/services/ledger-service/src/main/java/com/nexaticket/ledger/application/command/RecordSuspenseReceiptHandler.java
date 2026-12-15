// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ledger.application.command;

import com.nexaticket.kernel.money.Money;
import com.nexaticket.ledger.domain.model.AccountCode;
import com.nexaticket.ledger.domain.model.JournalEntry;
import com.nexaticket.ledger.domain.port.LedgerRepository;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ghi nhận tiền đã vào tài khoản ký quỹ nhưng <b>chưa xác định được chủ</b> — vào tài khoản treo.
 *
 * <pre>
 *   Nợ  1010 Tiền ký quỹ          3.000.000
 *       Có  2030 Tài khoản treo           3.000.000
 * </pre>
 *
 * <p>Nguyên tắc của {@link AccountCode#SUSPENSE}: <i>mọi đồng vào tài khoản đều phải có bút toán</i>.
 * Một khoản khách chuyển muộn, chuyển thiếu hoặc chuyển nhầm không tạo ra vé, nên không có
 * {@code order.paid} nào đưa nó vào sổ qua đường thường (N1) — và nếu không có bút toán này, số dư
 * tiền thật trong ngân hàng lệch với sổ cái đúng bằng tổng các khoản đó mà không dấu vết nào giải
 * thích.
 *
 * <p>Khoản treo là <b>nợ phải trả</b> (số dư Có), không phải doanh thu: nền tảng đang giữ tiền của
 * người khác. Khi người đối soát quyết định — hoàn lại khách, hoặc nhận nó thành một đơn — thì ghi
 * bút toán chuyển ra khỏi 2030 tương ứng; việc đó ngoài phạm vi ở đây.
 *
 * <p>Idempotent theo {@code unmatchedPaymentId}: outbox gửi lại sau khi mất xác nhận từ broker là chuyện
 * thường ngày, và mỗi khoản chỉ được treo một lần. Phía payment-service đã chặn ghi trùng theo
 * {@code (provider, provider_txn_id)} — đây là lớp phòng thủ thứ hai, ở chính sổ cái.
 */
@Service
public class RecordSuspenseReceiptHandler {

    private final LedgerRepository ledger;

    public RecordSuspenseReceiptHandler(LedgerRepository ledger) {
        this.ledger = ledger;
    }

    /** @return id bút toán (có sẵn nếu khoản này đã được treo từ trước) */
    @Transactional
    public UUID handle(Command command) {
        var existing = ledger.findByIdempotencyKey(command.idempotencyKey());
        if (existing.isPresent()) {
            return existing.get().id();
        }

        JournalEntry entry = JournalEntry.builder()
                .entryType("UNMATCHED_PAYMENT_RECEIVED")
                .occurredAt(command.receivedAt())
                .source(JournalEntry.SourceRef.payment(command.unmatchedPaymentId()))
                // Không có tổ chức: tiền chưa có chủ, và gán bừa vào một tổ chức sẽ làm số dư của họ
                // sai đi một khoản họ không có quyền gì.
                .organizationId(null)
                .idempotencyKey(command.idempotencyKey())
                .memo(command.memo())
                .createdBy("ledger-service")
                .debit(ledger.platformAccountId(AccountCode.CASH_ESCROW), command.amount())
                .credit(ledger.platformAccountId(AccountCode.SUSPENSE), command.amount())
                .build();
        ledger.append(entry);
        return entry.id();
    }

    /**
     * @param unmatchedPaymentId id dòng {@code unmatched_payments} bên payment-service — khoá chống trùng
     * @param amount số tiền thực nhận, không phải số tiền đơn cần
     * @param receivedAt thời điểm payment-service ghi nhận khoản tiền
     * @param memo mô tả cho người đối soát: nhà cung cấp, mã giao dịch, đơn, lý do
     */
    public record Command(UUID unmatchedPaymentId, Money amount, Instant receivedAt, String memo) {

        public String idempotencyKey() {
            return "suspense:" + unmatchedPaymentId;
        }
    }
}
