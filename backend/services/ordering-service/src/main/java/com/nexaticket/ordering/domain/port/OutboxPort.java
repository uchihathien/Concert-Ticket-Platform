// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.domain.port;

import com.nexaticket.ordering.domain.model.Order;
import com.nexaticket.ordering.domain.model.RefundRequest;

/**
 * Phát integration event của Ordering.
 *
 * <p>Là port chứ không gọi thẳng {@code OutboxWriter} để tầng application không phải biết tên
 * exchange và hình dạng payload — và để test khẳng định "có bắn sự kiện gì" mà không phải đọc
 * bảng outbox.
 */
public interface OutboxPort {

    void orderCreated(Order order);

    void orderPaid(Order order);

    /** Hết hạn thanh toán hoặc khách huỷ — Inventory nghe để nhả chỗ. */
    void orderClosed(Order order);

    /**
     * Đơn <b>đã PAID</b> được hoàn tiền (routing key {@code order.refunded}). Ticketing thu hồi vé, Inventory
     * nhả ghế, Ledger đảo bút toán N1, Payment ghi nhận lệnh chuyển khoản trả khách, Notification báo khách.
     */
    void orderRefunded(Order order, RefundRequest request);

    /**
     * Đơn <b>MANUAL_REVIEW</b> được hoàn tiền (routing key {@code order.review-refunded}) — tiền vào một đơn
     * đã đóng rồi trả lại. Cố ý KHÁC {@code order.refunded}: đơn này chưa từng PAID nên không có vé để thu
     * hồi, không có bút toán N1 để đảo, và read model doanh thu của analytics chưa từng cộng nó — gửi nó
     * chung routing key sẽ trừ một khoản doanh thu chưa bao giờ có.
     */
    void orderReviewRefunded(Order order, java.util.UUID unmatchedPaymentId);

    /** Yêu cầu hoàn tiền bị từ chối ({@code order.refund-rejected}) — Notification báo khách kèm lý do. */
    void refundRejected(Order order, RefundRequest request);
}
