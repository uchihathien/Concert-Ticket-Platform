// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment.infrastructure.amqp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexaticket.payment.application.command.RefundTransferHandlers;
import com.nexaticket.platform.idempotency.ConsumedEvent;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * Nhận {@code order.refunded} và tạo lệnh chuyển khoản hoàn {@code PENDING_TRANSFER}.
 *
 * <p>Không dùng {@code ProcessedEvents}: tính idempotent nằm ở {@code UNIQUE (source_type, source_id)} của
 * {@code refund_transfers} — sự kiện giao lại, hay hai instance cùng nhận, đều chỉ tạo được một lệnh.
 *
 * <p>Chỉ nghe {@code order.refunded} (đơn đã PAID bị hoàn), <b>không</b> nghe {@code order.review-refunded}: lệnh
 * hoàn của khoản tiền treo do chính quyết định REFUND ở {@code ResolveUnmatchedPaymentHandler} tạo.
 *
 * <p>Message hỏng: ack rồi log ERROR. Giao lại không làm trường thiếu xuất hiện và sẽ chặn đầu hàng đợi; mức ERROR
 * vì đây là một khoản tiền khách đáng được trả mà chưa có lệnh.
 */
@Component
public class OrderRefundedListener {

    private static final Logger log = LoggerFactory.getLogger(OrderRefundedListener.class);
    private static final String QUEUE = "payment.ordering.refunded";

    private final RefundTransferHandlers handlers;
    private final ObjectMapper json;

    public OrderRefundedListener(RefundTransferHandlers handlers, ObjectMapper json) {
        this.handlers = handlers;
        this.json = json;
    }

    @RabbitListener(queues = QUEUE)
    public void onOrderRefunded(Message message) {
        ConsumedEvent event;
        try {
            event = ConsumedEvent.from(message, json);
        } catch (ConsumedEvent.MalformedEventException e) {
            log.error("Bỏ qua message order.refunded hỏng — MỘT KHOẢN HOÀN KHÔNG CÓ LỆNH: {}", e.getMessage());
            return;
        }
        UUID refundRequestId = event.uuid("refundRequestId");
        UUID orderId = event.uuid("orderId");
        long amountVnd = event.number("refundAmountVnd");
        if (refundRequestId == null || orderId == null || amountVnd <= 0) {
            log.error(
                    "order.refunded thiếu refundRequestId/orderId hoặc số tiền không dương (request={}, order={},"
                            + " amount={}) — KHÔNG tạo lệnh hoàn",
                    refundRequestId,
                    orderId,
                    amountVnd);
            return;
        }
        handlers.record(refundRequestId, orderId, amountVnd);
    }
}
