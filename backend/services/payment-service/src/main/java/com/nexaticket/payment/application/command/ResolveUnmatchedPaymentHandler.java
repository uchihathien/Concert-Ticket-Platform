// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment.application.command;

import com.nexaticket.payment.application.PaymentErrorCode;
import com.nexaticket.payment.domain.port.OrderingPort;
import com.nexaticket.payment.domain.port.RefundPayoutGateway;
import com.nexaticket.payment.domain.port.UnmatchedPayments;
import com.nexaticket.platform.web.error.ApiException;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Admin giải quyết một khoản tiền treo — luồng 3.1.
 *
 * <p>Ba quyết định, mỗi quyết định đưa khoản treo tới một trạng thái cuối:
 *
 * <ul>
 *   <li>{@code CONFIRM_PAID} → {@code RESOLVED_PAID}: tiền đúng là của đơn. Ordering giành lại ghế và chuyển đơn
 *       → PAID (outbox {@code order.paid} → vé), sổ cái ghi Nợ 2030 / Có 2011+4010 từ chính sự kiện đó.
 *   <li>{@code REFUND} → {@code RESOLVED_REFUNDED}: trả lại khách. Lệnh chuyển khoản hoàn được tạo, sổ cái đảo
 *       Nợ 2030 / Có 2020; đơn MANUAL_REVIEW (nếu có) → REFUNDED.
 *   <li>{@code REJECT} → {@code REJECTED}: đóng không hạch toán, <b>bắt buộc ghi chú</b>. Tiền vẫn ở 2030 và hiện
 *       trên bảng cân đối thử — đóng một khoản treo không làm tiền biến mất khỏi sổ.
 * </ul>
 *
 * <h2>Chống ghi kép và quyết định xung đột</h2>
 *
 * <ol>
 *   <li><b>Claim</b> ({@code UPDATE … SET resolving_decision=? WHERE status='PENDING' AND (resolving_decision IS
 *       NULL OR =?)}): hai admin bấm hai quyết định khác nhau thì đúng một người giữ chốt, người kia nhận 409.
 *       Cùng quyết định thì cả hai qua được, và bước 3 chỉ cho một người đóng.
 *   <li>Gọi Ordering (qua mạng, ngoài transaction). Ordering từ chối dứt khoát ⇒ <b>nhả chốt</b> (admin chọn cách
 *       khác); không liên lạc được ⇒ <b>giữ chốt</b>, gọi lại cùng quyết định làm nốt — mọi thao tác của Ordering
 *       idempotent theo id khoản treo.
 *   <li>Một transaction: đóng khoản ({@code … WHERE status='PENDING' AND resolving_decision=?}) + outbox + lệnh
 *       chuyển khoản. Gọi lại sau khi đã đóng trả lại kết quả cũ, không phát gì thêm.
 * </ol>
 *
 * <p>Không {@code @Transactional}: lời gọi Ordering không được nằm trong transaction.
 */
@Service
public class ResolveUnmatchedPaymentHandler {

    private static final Logger log = LoggerFactory.getLogger(ResolveUnmatchedPaymentHandler.class);

    private final UnmatchedPayments unmatched;
    private final OrderingPort ordering;
    private final RefundPayoutGateway payout;
    private final UnmatchedResolutionTransactions tx;
    private final Clock clock;

    public ResolveUnmatchedPaymentHandler(
            UnmatchedPayments unmatched,
            OrderingPort ordering,
            RefundPayoutGateway payout,
            UnmatchedResolutionTransactions tx,
            Clock clock) {
        this.unmatched = unmatched;
        this.ordering = ordering;
        this.payout = payout;
        this.tx = tx;
        this.clock = clock;
    }

    /**
     * @param replay true khi khoản này đã được giải quyết bằng đúng quyết định này từ trước — không làm gì thêm
     */
    public record Result(UnmatchedPayments.Stored unmatched, boolean replay) {}

    public Result handle(UUID id, UnmatchedPayments.Decision decision, String note, UUID adminId) {
        if (decision == UnmatchedPayments.Decision.REJECT && (note == null || note.isBlank())) {
            throw new ApiException(
                    PaymentErrorCode.NOTE_REQUIRED,
                    "Đóng một khoản tiền treo bắt buộc phải có ghi chú (resolutionNote)");
        }
        String cleanNote = note == null || note.isBlank() ? null : note.strip();

        UnmatchedPayments.Stored row = load(id);
        if (row.status().isResolved()) {
            return replayOrConflict(row, decision);
        }
        if (decision == UnmatchedPayments.Decision.CONFIRM_PAID && row.orderId() == null) {
            throw new ApiException(
                    PaymentErrorCode.UNMATCHED_CANNOT_CONFIRM,
                    "Khoản này không gắn với đơn nào (orderCode lạ) nên không xác nhận được — hãy hoàn tiền hoặc đóng");
        }

        if (!unmatched.claim(id, decision)) {
            UnmatchedPayments.Stored current = load(id);
            if (current.status().isResolved()) {
                return replayOrConflict(current, decision);
            }
            throw new ApiException(
                    PaymentErrorCode.UNMATCHED_DECISION_CONFLICT,
                    "Khoản này đang được xử lý theo quyết định khác (" + current.resolvingDecision() + ")");
        }

        try {
            switch (decision) {
                case CONFIRM_PAID -> confirmPaid(row, cleanNote, adminId);
                case REFUND -> refund(row, cleanNote, adminId);
                case REJECT -> tx.finishRejected(row, adminId, cleanNote, clock.instant());
            }
        } catch (ApiException e) {
            if (e.errorCode() == PaymentErrorCode.UNMATCHED_ALREADY_RESOLVED) {
                // Người thứ hai cùng quyết định thua cuộc đua ở bước đóng: đọc lại, nếu là cùng quyết định thì
                // là gọi lặp hợp lệ.
                UnmatchedPayments.Stored current = load(id);
                if (current.status().isResolved()) {
                    return replayOrConflict(current, decision);
                }
            }
            throw e;
        }
        log.warn("TIỀN TREO {} giải quyết bởi {} bằng {}", id, adminId, decision);
        return new Result(load(id), false);
    }

    public List<UnmatchedPayments.Stored> queue(UnmatchedPayments.Status status, int limit) {
        return unmatched.findByStatus(status, Math.min(Math.max(limit, 1), 200));
    }

    /** Điểm vào cho controller: tên quyết định là chuỗi, kết quả là view — xem {@link UnmatchedPaymentView}. */
    public UnmatchedPaymentView resolve(UUID id, String decision, String note, UUID adminId) {
        return UnmatchedPaymentView.of(
                handle(id, parse(UnmatchedPayments.Decision.class, decision, "quyết định"), note, adminId)
                        .unmatched());
    }

    public List<UnmatchedPaymentView> queueView(String status, int limit) {
        return queue(parse(UnmatchedPayments.Status.class, status, "trạng thái"), limit).stream()
                .map(UnmatchedPaymentView::of)
                .toList();
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String value, String what) {
        try {
            return Enum.valueOf(type, value == null ? "" : value.strip());
        } catch (IllegalArgumentException e) {
            throw new ApiException(
                    com.nexaticket.platform.web.error.ErrorCode.Common.VALIDATION_FAILED,
                    "Giá trị " + what + " không hợp lệ: " + value);
        }
    }

    private void confirmPaid(UnmatchedPayments.Stored row, String note, UUID adminId) {
        try {
            ordering.confirmResolved(row.orderId(), row.id(), row.amountVnd());
        } catch (OrderingPort.OrderingRejectedException e) {
            // Ordering đã quyết là KHÔNG và chưa đổi gì: nhả chốt để admin chọn cách khác (thường là hoàn tiền).
            unmatched.releaseClaim(row.id(), UnmatchedPayments.Decision.CONFIRM_PAID);
            throw new ApiException(
                    PaymentErrorCode.ORDERING_REJECTED,
                    "Ordering không xác nhận được đơn: " + e.code() + " — hãy hoàn tiền hoặc đóng khoản này");
        } catch (OrderingPort.OrderingUnavailableException e) {
            throw new ApiException(
                    PaymentErrorCode.ORDERING_UNAVAILABLE, "Chưa liên lạc được ordering-service, gọi lại để làm nốt");
        }
        tx.finishConfirmed(row, adminId, note, clock.instant());
    }

    private void refund(UnmatchedPayments.Stored row, String note, UUID adminId) {
        if (row.orderId() != null) {
            try {
                ordering.refundResolved(row.orderId(), row.id(), note);
            } catch (OrderingPort.OrderingRejectedException e) {
                unmatched.releaseClaim(row.id(), UnmatchedPayments.Decision.REFUND);
                throw new ApiException(
                        PaymentErrorCode.ORDERING_REJECTED, "Ordering từ chối cập nhật đơn: " + e.code());
            } catch (OrderingPort.OrderingUnavailableException e) {
                throw new ApiException(
                        PaymentErrorCode.ORDERING_UNAVAILABLE,
                        "Chưa liên lạc được ordering-service, gọi lại để làm nốt");
            }
        }
        RefundPayoutGateway.Initiation initiation = payout.initiate(row.id(), row.amountVnd());
        tx.finishRefunded(row, adminId, note, clock.instant(), initiation);
    }

    private UnmatchedPayments.Stored load(UUID id) {
        return unmatched
                .findById(id)
                .orElseThrow(
                        () -> new ApiException(PaymentErrorCode.UNMATCHED_NOT_FOUND, "Unmatched payment not found"));
    }

    private static Result replayOrConflict(UnmatchedPayments.Stored row, UnmatchedPayments.Decision decision) {
        if (row.resolvingDecision() == decision) {
            return new Result(row, true);
        }
        throw new ApiException(
                PaymentErrorCode.UNMATCHED_ALREADY_RESOLVED,
                "Khoản này đã được giải quyết: " + row.status() + " — không đổi được sang " + decision);
    }
}
