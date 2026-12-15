// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ledger.application.command;

import com.nexaticket.kernel.money.Money;
import com.nexaticket.ledger.domain.model.AccountCode;
import com.nexaticket.ledger.domain.model.JournalEntry;
import com.nexaticket.ledger.domain.port.LedgerRepository;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ghi nhận tiền khách chuyển vào tài khoản ký quỹ — bút toán N1 của custodial-funds.md §3.
 *
 * <pre>
 *   Nợ  1010 Tiền ký quỹ                 3.000.000
 *       Có  2011 Phải trả tổ chức (giữ)          2.850.000
 *       Có  4010 Doanh thu hoa hồng                150.000
 * </pre>
 *
 * <p>Hoa hồng ghi nhận <b>ngay lúc bán</b>, không đợi chi trả. Tỷ lệ lấy từ snapshot trong
 * {@code order_items} nên đổi biểu phí sau này không làm sai sổ cũ.
 *
 * <p>Tiền vào tài khoản 2011 (đang giữ) chứ không phải 2012 (khả dụng): tổ chức chỉ rút được sau
 * khi sự kiện kết thúc cộng kỳ giữ tiền.
 */
@Service
public class RecordPaymentHandler {

    private final LedgerRepository ledger;
    private final Clock clock;

    public RecordPaymentHandler(LedgerRepository ledger, Clock clock) {
        this.ledger = ledger;
        this.clock = clock;
    }

    /**
     * @param commissionBps tỷ lệ hoa hồng theo basis point (500 = 5%)
     * @return id của bút toán đã ghi
     */
    @Transactional
    public UUID handle(Command command) {
        return post(command, AccountCode.CASH_ESCROW, "PAYMENT_CONFIRMED");
    }

    /**
     * Đơn được công nhận đã trả nhờ một khoản <b>tiền treo</b> mà admin xác nhận. Tiền đã nằm trong sổ từ lúc vào
     * (Nợ 1010 / Có 2030 ở {@code RecordSuspenseReceiptHandler}), nên bút toán N1 ở đây ghi Nợ <b>2030</b> chứ
     * không phải Nợ 1010 — Nợ 1010 lần nữa là đếm tiền mặt hai lần.
     *
     * <pre>
     *   Nợ  2030 Tài khoản treo              3.000.000
     *       Có  2011 Phải trả tổ chức (giữ)          2.850.000
     *       Có  4010 Doanh thu hoa hồng                150.000
     * </pre>
     *
     * <p>Cùng khoá {@code order:<id>} với {@link #handle}: một đơn chỉ có đúng một bút toán N1, dù nó tới bằng
     * đường nào — nên {@code order.paid} giao lại không ghi thêm, và hai đường không thể cùng ghi.
     */
    @Transactional
    public UUID handleFromSuspense(Command command) {
        return post(command, AccountCode.SUSPENSE, "PAYMENT_CONFIRMED_FROM_SUSPENSE");
    }

    private UUID post(Command command, AccountCode debitAccount, String entryType) {
        // Consumer retry là chuyện thường ngày; ghi lại lần hai phải là no-op.
        var existing = ledger.findByIdempotencyKey(command.idempotencyKey());
        if (existing.isPresent()) {
            return existing.get().id();
        }

        Money gross = command.grossAmount();
        Money commission = command.commission();
        Money organizerShare = gross.minus(commission);

        JournalEntry.Builder builder = JournalEntry.builder()
                .entryType(entryType)
                .occurredAt(command.occurredAt())
                .source(JournalEntry.SourceRef.payment(command.paymentAttemptId()))
                .organizationId(command.organizationId())
                .idempotencyKey(command.idempotencyKey())
                .memo(command.memo())
                .createdBy("ledger-service")
                .debit(ledger.platformAccountId(debitAccount), gross);

        // Hai dòng có, mỗi dòng có thể bằng 0 — và định khoản 0 đồng bị JournalEntry từ chối:
        // hoa hồng 0% hợp lệ (sự kiện phi lợi nhuận), và 100% cũng hợp lệ (ck_commission_bps cho
        // tới 10000) — khi đó tổ chức không nhận gì. Bỏ hẳn dòng 0 thay vì làm hỏng cả bút toán.
        if (!organizerShare.isZero()) {
            builder.credit(
                    ledger.organizationAccountId(AccountCode.ORGANIZER_PAYABLE_HELD, command.organizationId()),
                    organizerShare);
        }
        if (!commission.isZero()) {
            builder.credit(ledger.platformAccountId(AccountCode.COMMISSION_REVENUE), commission);
        }

        JournalEntry entry = builder.build();
        ledger.append(entry);
        return entry.id();
    }

    /**
     * @param commission số tiền hoa hồng <b>đã chốt</b>, không tính lại ở đây
     * @param commissionBps tỷ lệ đã áp, chỉ để đối soát và hiển thị
     */
    public record Command(
            UUID paymentAttemptId,
            UUID organizationId,
            Money grossAmount,
            Money commission,
            int commissionBps,
            java.time.Instant occurredAt,
            String idempotencyKey,
            String memo) {

        /** Hoa hồng suy ra từ tỷ lệ trên tổng. Dùng khi người gọi không có sẵn số tiền đã chốt. */
        public static Command of(
                UUID paymentAttemptId, UUID organizationId, Money grossAmount, int commissionBps, Clock clock) {
            return new Command(
                    paymentAttemptId,
                    organizationId,
                    grossAmount,
                    grossAmount.percentOf(commissionBps),
                    commissionBps,
                    clock.instant(),
                    "payment:" + paymentAttemptId,
                    null);
        }

        /**
         * Hoa hồng lấy nguyên từ đơn hàng.
         *
         * <p>Ordering cộng hoa hồng <b>từ từng dòng</b> rồi gửi kèm sự kiện {@code order.paid}, và
         * con số đó mới là con số đã ghi vào {@code orders.commission_vnd}. Tính lại ở đây bằng
         * {@code percentOf} trên tổng cho ra kết quả lệch tới một đồng khi làm tròn — 3 dòng
         * 333.333đ ở 5% cho 16.666×3 = 49.998, còn tính trên tổng 999.999 cho 49.999. Sổ cái phải
         * khớp chứng từ gốc, nên nó nhận số của chứng từ chứ không tự tính lại.
         */
        public static Command ofOrder(
                UUID orderId,
                UUID organizationId,
                Money grossAmount,
                Money commission,
                int commissionBps,
                java.time.Instant paidAt) {
            return new Command(
                    orderId, organizationId, grossAmount, commission, commissionBps, paidAt, "order:" + orderId, null);
        }
    }
}
