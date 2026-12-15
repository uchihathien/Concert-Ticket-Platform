// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment.application.command;

import com.nexaticket.payment.application.PaymentErrorCode;
import com.nexaticket.payment.domain.port.RefundPayoutGateway;
import com.nexaticket.payment.domain.port.RefundTransfers;
import com.nexaticket.payment.domain.port.UnmatchedPayments;
import com.nexaticket.platform.web.error.ApiException;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Bước <b>cuối</b> của việc giải quyết một khoản tiền treo — transaction ngắn, không gọi mạng.
 *
 * <p>Mỗi phương thức làm ba việc cùng nhau hoặc không việc nào: đóng dòng {@code unmatched_payments}
 * ({@code UPDATE … WHERE status='PENDING' AND resolving_decision=?}), phát {@code payment.unmatched-resolved}
 * (outbox), và với REFUND thì tạo lệnh chuyển khoản. Nhờ vậy không có khoản "đã hoàn" mà sổ cái không biết, hay
 * lệnh chuyển khoản mồ côi không có khoản treo nào đã đóng.
 *
 * <p>Tách bean riêng vì {@code ResolveUnmatchedPaymentHandler} gọi Ordering qua mạng ở giữa và không được nằm
 * trong transaction — cùng lý do {@code OrderTransactions} của ordering tồn tại.
 */
@Service
public class UnmatchedResolutionTransactions {

    private final UnmatchedPayments unmatched;
    private final RefundTransfers transfers;

    public UnmatchedResolutionTransactions(UnmatchedPayments unmatched, RefundTransfers transfers) {
        this.unmatched = unmatched;
        this.transfers = transfers;
    }

    @Transactional
    public void finishConfirmed(UnmatchedPayments.Stored before, UUID adminId, String note, Instant now) {
        close(
                before,
                UnmatchedPayments.Status.RESOLVED_PAID,
                UnmatchedPayments.Decision.CONFIRM_PAID,
                adminId,
                note,
                now);
    }

    @Transactional
    public void finishRefunded(
            UnmatchedPayments.Stored before,
            UUID adminId,
            String note,
            Instant now,
            RefundPayoutGateway.Initiation initiation) {
        close(
                before,
                UnmatchedPayments.Status.RESOLVED_REFUNDED,
                UnmatchedPayments.Decision.REFUND,
                adminId,
                note,
                now);
        // Idempotent theo (SUSPENSE_REFUND, id khoản treo): kể cả khi một lần gọi trước đã tạo lệnh rồi mới hỏng.
        transfers.createIfAbsent(
                RefundTransfers.SourceType.SUSPENSE_REFUND,
                before.id(),
                before.orderId(),
                before.amountVnd(),
                initiation);
    }

    @Transactional
    public void finishRejected(UnmatchedPayments.Stored before, UUID adminId, String note, Instant now) {
        close(before, UnmatchedPayments.Status.REJECTED, UnmatchedPayments.Decision.REJECT, adminId, note, now);
    }

    private void close(
            UnmatchedPayments.Stored before,
            UnmatchedPayments.Status finalStatus,
            UnmatchedPayments.Decision decision,
            UUID adminId,
            String note,
            Instant now) {
        if (!unmatched.resolve(before.id(), finalStatus, decision, adminId, note, now)) {
            // Ai đó đã đóng khoản này giữa lúc ta đọc và lúc ghi. Rollback: handler đọc lại và rẽ nhánh.
            throw new ApiException(
                    PaymentErrorCode.UNMATCHED_ALREADY_RESOLVED,
                    "Khoản tiền treo này vừa được giải quyết bởi người khác");
        }
        unmatched.publishResolved(before, finalStatus, decision, adminId, now);
    }
}
