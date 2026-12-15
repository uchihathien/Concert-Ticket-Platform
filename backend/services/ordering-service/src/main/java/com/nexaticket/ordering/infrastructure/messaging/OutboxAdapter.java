// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.infrastructure.messaging;

import com.nexaticket.ordering.domain.model.Order;
import com.nexaticket.ordering.domain.model.RefundRequest;
import com.nexaticket.ordering.domain.port.OutboxPort;
import com.nexaticket.platform.outbox.OutboxWriter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Phát sự kiện của Ordering qua transactional outbox.
 *
 * <p>Payload cố ý <b>không</b> chứa danh sách ghế: consumer nào cần chi tiết thì gọi
 * {@code GET /internal/orders/{id}}. Nhét cả đơn vào message sẽ biến mọi thay đổi cấu trúc đơn
 * hàng thành một đợt phá vỡ hợp đồng với mọi consumer.
 */
@Component
public class OutboxAdapter implements OutboxPort {

    private static final String EXCHANGE = "nexaticket.ordering";

    private final OutboxWriter writer;

    public OutboxAdapter(OutboxWriter writer) {
        this.writer = writer;
    }

    @Override
    public void orderCreated(Order order) {
        writer.append(EXCHANGE, "Order", order.id(), "order.created", basePayload(order));
    }

    @Override
    public void orderPaid(Order order) {
        Map<String, Object> payload = basePayload(order);
        // Ledger cần đúng ba số này để ghi bút toán N1; gửi kèm để nó không phải gọi ngược lại
        // Ordering ngay trong lúc xử lý webhook.
        payload.put("commissionBps", order.commissionBps());
        payload.put("commissionVnd", order.commission().amountVnd());
        payload.put("paidAt", order.paidAt().toString());
        if (order.resolvedUnmatchedId() != null) {
            // Đơn được công nhận đã trả nhờ một khoản tiền treo: tiền đã nằm trong sổ từ lúc vào (Nợ 1010 /
            // Có 2030), nên Ledger phải ghi Nợ 2030 chứ không phải Nợ 1010 lần nữa — nếu không, tiền mặt
            // bị đếm hai lần.
            payload.put("unmatchedPaymentId", order.resolvedUnmatchedId().toString());
        }
        writer.append(EXCHANGE, "Order", order.id(), "order.paid", payload);
    }

    @Override
    public void orderRefunded(Order order, RefundRequest request) {
        Map<String, Object> payload = basePayload(order);
        // Ledger đảo đúng những gì N1 đã ghi: hoàn tổng, trừ lại phần tổ chức và hoa hồng. Gửi kèm để nó
        // không phải gọi ngược Ordering.
        payload.put("commissionVnd", order.commission().amountVnd());
        payload.put("refundAmountVnd", request.refundAmountVnd());
        payload.put("refundRequestId", request.id().toString());
        payload.put("refundSource", request.source().name());
        payload.put("reason", request.reason());
        payload.put("refundedAt", order.refundedAt().toString());
        writer.append(EXCHANGE, "Order", order.id(), "order.refunded", payload);
    }

    @Override
    public void orderReviewRefunded(Order order, UUID unmatchedPaymentId) {
        Map<String, Object> payload = basePayload(order);
        payload.put("unmatchedPaymentId", unmatchedPaymentId.toString());
        payload.put("refundedAt", order.refundedAt().toString());
        writer.append(EXCHANGE, "Order", order.id(), "order.review-refunded", payload);
    }

    @Override
    public void refundRejected(Order order, RefundRequest request) {
        Map<String, Object> payload = basePayload(order);
        payload.put("refundRequestId", request.id().toString());
        payload.put("adminNote", request.adminNote());
        writer.append(EXCHANGE, "Order", order.id(), "order.refund-rejected", payload);
    }

    @Override
    public void orderClosed(Order order) {
        Map<String, Object> payload = basePayload(order);
        payload.put("closeReason", order.closeReason());
        // Routing key phân biệt hết hạn với huỷ tay: Inventory xử lý như nhau, nhưng analytics
        // và notification thì không — email "đơn của bạn đã hết hạn" khác hẳn khi khách tự huỷ.
        writer.append(
                EXCHANGE, "Order", order.id(), "order." + order.status().name().toLowerCase(), payload);
    }

    private static Map<String, Object> basePayload(Order order) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("orderId", order.id().toString());
        payload.put("orderNumber", order.orderNumber().value());
        payload.put("organizationId", order.organizationId().toString());
        payload.put("eventSessionId", order.eventSessionId().toString());
        // Read model doanh thu khoá theo suất diễn nhưng nhóm theo sự kiện, và cột `event_id` của
        // nó là NOT NULL. Đơn tạo trước V0102 không có giá trị này; consumer bỏ qua message thiếu
        // nó thay vì chết.
        payload.put("eventId", order.eventId() == null ? null : order.eventId().toString());
        payload.put("userId", order.userId().toString());
        payload.put("totalVnd", order.total().amountVnd());
        payload.put("ticketCount", order.items().size());
        return payload;
    }
}
