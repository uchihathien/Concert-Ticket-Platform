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
 * Ba bút toán của luồng hoàn tiền. Mỗi bút toán cân bằng, idempotent theo khoá riêng, và mỗi chặng chỉ dịch chuyển
 * tiền giữa các tài khoản — không chặng nào "tạo" hay "xoá" tiền.
 *
 * <pre>
 *  1) Đơn đã PAID được hoàn — ĐẢO N1 (reverseOrderPayment), khoá refund:&lt;refundRequestId&gt;
 *       Nợ  2011 Phải trả tổ chức (giữ)   phần tổ chức        (hoàn trả khoản đã ghi có cho tổ chức)
 *       Nợ  4010 Doanh thu hoa hồng       hoa hồng            (hoàn trả hoa hồng đã ghi nhận lúc bán)
 *           Có  2020 Phải trả hoàn tiền           tổng         (nền tảng nợ khách)
 *
 *  2) Khoản tiền treo được quyết định hoàn (reclassifySuspenseToRefund), khoá suspense-refund:&lt;unmatchedId&gt;
 *       Nợ  2030 Tài khoản treo           số tiền
 *           Có  2020 Phải trả hoàn tiền           số tiền
 *
 *  3) Admin đã chuyển khoản cho khách (recordRefundTransfer), khoá refund-transfer:&lt;transferId&gt;
 *       Nợ  2020 Phải trả hoàn tiền       số tiền
 *           Có  1010 Tiền ký quỹ                  số tiền
 * </pre>
 *
 * <p>Chặng 1/2 đưa khoản phải trả khách vào 2020 ngay lúc quyết định hoàn; chặng 3 chỉ xảy ra khi tiền thật rời
 * tài khoản (có thể nhiều ngày sau, vì chuyển khoản là việc tay). Hai bước tách ra để số dư 2020 luôn là "tiền đã
 * hứa hoàn mà chưa trả" — đúng thứ người đối soát cần nhìn.
 *
 * <p><b>Rủi ro còn lại ở chặng 1:</b> nợ 2011 giả định phần của tổ chức còn nằm ở "đang giữ". Nếu kỳ giữ tiền đã
 * qua và phần đó đã chuyển sang 2012/chi trả, số dư 2011 của tổ chức có thể âm. Đó là bút toán đảo đúng về mặt kế
 * toán (hoàn trả đúng khoản đã ghi có), và số âm chính là khoản tổ chức nợ nền tảng — nên không chặn ở đây, mà để
 * hiện ra trên số dư tổ chức cho người đối soát thấy.
 */
@Service
public class RecordRefundHandler {

    private final LedgerRepository ledger;

    public RecordRefundHandler(LedgerRepository ledger) {
        this.ledger = ledger;
    }

    /** @return id bút toán (có sẵn nếu yêu cầu hoàn này đã được ghi sổ) */
    @Transactional
    public UUID reverseOrderPayment(OrderRefund command) {
        var existing = ledger.findByIdempotencyKey(command.idempotencyKey());
        if (existing.isPresent()) {
            return existing.get().id();
        }

        Money refund = command.refundAmount();
        Money commission = command.commission();
        Money organizerShare = refund.minus(commission);

        JournalEntry.Builder builder = JournalEntry.builder()
                .entryType("ORDER_REFUNDED")
                .occurredAt(command.refundedAt())
                .source(JournalEntry.SourceRef.refund(command.refundRequestId()))
                .organizationId(command.organizationId())
                .idempotencyKey(command.idempotencyKey())
                .memo(command.memo())
                .createdBy("ledger-service");

        // Trỏ về bút toán N1 gốc khi có, để người đối soát lần được từ khoản hoàn về lúc bán. Không có N1 (consumer
        // order.paid chưa chạy tới) thì vẫn ghi: thứ tự giữa hai queue không được đảm bảo, và bút toán đảo đứng
        // đúng một mình vì nó tự cân bằng.
        ledger.findByIdempotencyKey("order:" + command.orderId()).ifPresent(n1 -> builder.reversesEntryId(n1.id()));

        if (!organizerShare.isZero()) {
            builder.debit(
                    ledger.organizationAccountId(AccountCode.ORGANIZER_PAYABLE_HELD, command.organizationId()),
                    organizerShare);
        }
        if (!commission.isZero()) {
            builder.debit(ledger.platformAccountId(AccountCode.COMMISSION_REVENUE), commission);
        }
        builder.credit(ledger.platformAccountId(AccountCode.REFUND_PAYABLE), refund);

        JournalEntry entry = builder.build();
        ledger.append(entry);
        return entry.id();
    }

    @Transactional
    public UUID reclassifySuspenseToRefund(SuspenseRefund command) {
        var existing = ledger.findByIdempotencyKey(command.idempotencyKey());
        if (existing.isPresent()) {
            return existing.get().id();
        }
        JournalEntry entry = JournalEntry.builder()
                .entryType("SUSPENSE_REFUND_DECIDED")
                .occurredAt(command.resolvedAt())
                .source(JournalEntry.SourceRef.refund(command.unmatchedPaymentId()))
                // Khoản treo chưa có chủ: không gán tổ chức (cùng lý do RecordSuspenseReceiptHandler).
                .organizationId(null)
                .idempotencyKey(command.idempotencyKey())
                .memo(command.memo())
                .createdBy("ledger-service")
                .debit(ledger.platformAccountId(AccountCode.SUSPENSE), command.amount())
                .credit(ledger.platformAccountId(AccountCode.REFUND_PAYABLE), command.amount())
                .build();
        ledger.append(entry);
        return entry.id();
    }

    @Transactional
    public UUID recordRefundTransfer(RefundTransfer command) {
        var existing = ledger.findByIdempotencyKey(command.idempotencyKey());
        if (existing.isPresent()) {
            return existing.get().id();
        }
        JournalEntry entry = JournalEntry.builder()
                .entryType("REFUND_TRANSFERRED")
                .occurredAt(command.transferredAt())
                .source(JournalEntry.SourceRef.refund(command.refundTransferId()))
                .organizationId(null)
                .idempotencyKey(command.idempotencyKey())
                .memo(command.memo())
                .createdBy("ledger-service")
                .debit(ledger.platformAccountId(AccountCode.REFUND_PAYABLE), command.amount())
                .credit(ledger.platformAccountId(AccountCode.CASH_ESCROW), command.amount())
                .build();
        ledger.append(entry);
        return entry.id();
    }

    /**
     * @param commission hoa hồng <b>đã chốt</b> của đơn (nguyên số trong {@code order.refunded}); không tính lại,
     *     cùng lý do {@code RecordPaymentHandler.Command.ofOrder}: phải khớp đúng số đã ghi lúc bán
     */
    public record OrderRefund(
            UUID refundRequestId,
            UUID orderId,
            UUID organizationId,
            Money refundAmount,
            Money commission,
            Instant refundedAt,
            String memo) {

        public String idempotencyKey() {
            return "refund:" + refundRequestId;
        }
    }

    public record SuspenseRefund(UUID unmatchedPaymentId, Money amount, Instant resolvedAt, String memo) {

        public String idempotencyKey() {
            return "suspense-refund:" + unmatchedPaymentId;
        }
    }

    public record RefundTransfer(UUID refundTransferId, Money amount, Instant transferredAt, String memo) {

        public String idempotencyKey() {
            return "refund-transfer:" + refundTransferId;
        }
    }
}
