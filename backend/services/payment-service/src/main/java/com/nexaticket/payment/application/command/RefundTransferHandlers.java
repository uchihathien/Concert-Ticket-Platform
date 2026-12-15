// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment.application.command;

import com.nexaticket.payment.application.PaymentErrorCode;
import com.nexaticket.payment.domain.port.RefundPayoutGateway;
import com.nexaticket.payment.domain.port.RefundTransfers;
import com.nexaticket.platform.web.error.ApiException;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lệnh chuyển khoản hoàn tiền: tạo khi đơn được hoàn, xác nhận khi admin đã chuyển.
 *
 * <p>Một lớp cho cả hai vì chúng chia sẻ cùng {@link RefundTransfers} và cùng quy tắc: trạng thái chỉ đi tiến
 * ({@code PENDING_TRANSFER → REFUNDED}) bằng cập nhật có điều kiện, và mọi thao tác idempotent.
 *
 * <p>{@link #record} <b>không</b> nằm trong transaction khi gọi {@link RefundPayoutGateway#initiate} — bản thủ
 * công không gọi mạng nhưng một provider thật sẽ có — rồi mới mở transaction ngắn để ghi.
 */
@Service
public class RefundTransferHandlers {

    private static final Logger log = LoggerFactory.getLogger(RefundTransferHandlers.class);

    private final RefundTransfers transfers;
    private final RefundPayoutGateway gateway;
    private final Tx tx;
    private final Clock clock;

    public RefundTransferHandlers(RefundTransfers transfers, RefundPayoutGateway gateway, Tx tx, Clock clock) {
        this.transfers = transfers;
        this.gateway = gateway;
        this.tx = tx;
        this.clock = clock;
    }

    /**
     * Ghi nhận lệnh hoàn cho một đơn đã PAID bị hoàn ({@code order.refunded}). Idempotent theo
     * {@code (ORDER_REFUND, refundRequestId)}.
     *
     * @return true nếu lần gọi này tạo lệnh
     */
    public boolean record(UUID refundRequestId, UUID orderId, long amountVnd) {
        if (amountVnd <= 0) {
            throw new IllegalArgumentException("Số tiền hoàn phải dương: " + amountVnd);
        }
        RefundPayoutGateway.Initiation initiation = gateway.initiate(refundRequestId, amountVnd);
        boolean created =
                tx.create(RefundTransfers.SourceType.ORDER_REFUND, refundRequestId, orderId, amountVnd, initiation);
        if (created) {
            log.warn("Lệnh hoàn {}đ cho đơn {} ({}) — chờ chuyển khoản", amountVnd, orderId, initiation.status());
        }
        return created;
    }

    /**
     * Admin xác nhận đã chuyển tiền cho khách. {@code bankReference} (mã giao dịch ngân hàng) bắt buộc: không có
     * nó thì không đối chiếu được sao kê.
     *
     * @return lệnh sau khi xác nhận; gọi lặp trả lại đúng lệnh đã REFUNDED, không phát gì thêm
     */
    public RefundTransfers.Transfer complete(UUID id, String bankReference, UUID adminId) {
        if (bankReference == null || bankReference.isBlank()) {
            throw new ApiException(
                    PaymentErrorCode.NOTE_REQUIRED, "Xác nhận đã chuyển khoản bắt buộc có mã giao dịch ngân hàng");
        }
        return tx.complete(id, bankReference.strip(), adminId, clock);
    }

    public List<RefundTransfers.Transfer> queue(RefundTransfers.Status status, int limit) {
        return transfers.findByStatus(status, Math.min(Math.max(limit, 1), 200));
    }

    /** Điểm vào cho controller (trả view, nhận trạng thái dạng chuỗi) — xem {@link RefundTransferView}. */
    public List<RefundTransferView> queueView(String status, int limit) {
        RefundTransfers.Status parsed;
        try {
            parsed = RefundTransfers.Status.valueOf(status == null ? "" : status.strip());
        } catch (IllegalArgumentException e) {
            throw new ApiException(
                    com.nexaticket.platform.web.error.ErrorCode.Common.VALIDATION_FAILED,
                    "Trạng thái lệnh chuyển khoản không hợp lệ: " + status);
        }
        return queue(parsed, limit).stream().map(RefundTransferView::of).toList();
    }

    public RefundTransferView completeView(UUID id, String bankReference, UUID adminId) {
        return RefundTransferView.of(complete(id, bankReference, adminId));
    }

    /** Transaction ngắn, không gọi mạng. Bean riêng vì {@code @Transactional} chạy qua proxy. */
    @Service
    public static class Tx {

        private final RefundTransfers transfers;

        public Tx(RefundTransfers transfers) {
            this.transfers = transfers;
        }

        @Transactional
        public boolean create(
                RefundTransfers.SourceType type,
                UUID sourceId,
                UUID orderId,
                long amountVnd,
                RefundPayoutGateway.Initiation initiation) {
            return transfers.createIfAbsent(type, sourceId, orderId, amountVnd, initiation);
        }

        @Transactional
        public RefundTransfers.Transfer complete(UUID id, String bankReference, UUID adminId, Clock clock) {
            RefundTransfers.Transfer current = transfers
                    .findById(id)
                    .orElseThrow(() ->
                            new ApiException(PaymentErrorCode.REFUND_TRANSFER_NOT_FOUND, "Refund transfer not found"));
            if (current.status() == RefundTransfers.Status.REFUNDED) {
                return current; // gọi lặp
            }
            // false = người khác vừa xác nhận giữa lúc đọc và lúc ghi; đọc lại trả kết quả của họ, không phát gì.
            transfers.complete(id, bankReference, adminId, clock.instant());
            return transfers.findById(id).orElseThrow();
        }
    }
}
