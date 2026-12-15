// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.inventory.infrastructure.amqp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexaticket.inventory.application.command.SettleReservationHandler;
import com.nexaticket.platform.idempotency.ConsumedEvent;
import com.nexaticket.platform.idempotency.ProcessedEvents;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Nhả ghế khi đơn được hoàn tiền: {@code order.refunded} (đơn PAID) và {@code order.review-refunded} (đơn
 * MANUAL_REVIEW giữ ghế) cùng vào một queue vì với Inventory đó là một việc.
 *
 * <p>Idempotent thật sự nằm ở {@link SettleReservationHandler#refund}: đổi trạng thái đặt chỗ có điều kiện
 * {@code WHERE status IN (SETTLED, RESERVED)}, nên giao lại không nhả ghế lần hai — điều quan trọng vì ghế đã nhả
 * có thể đã được bán cho khách khác, và nhả lần hai sẽ lấy mất ghế của người đó.
 */
@Component
public class OrderRefundedListener {

    private static final Logger log = LoggerFactory.getLogger(OrderRefundedListener.class);
    private static final String QUEUE = "inventory.ordering.refunded";

    private final SettleReservationHandler settleReservation;
    private final ProcessedEvents processedEvents;
    private final ObjectMapper json;

    public OrderRefundedListener(
            SettleReservationHandler settleReservation, ProcessedEvents processedEvents, ObjectMapper json) {
        this.settleReservation = settleReservation;
        this.processedEvents = processedEvents;
        this.json = json;
    }

    @RabbitListener(queues = QUEUE)
    @Transactional
    public void onOrderRefunded(Message message) {
        ConsumedEvent event;
        try {
            event = ConsumedEvent.from(message, json);
        } catch (ConsumedEvent.MalformedEventException e) {
            log.error("Bỏ qua message hoàn tiền hỏng — GHẾ CỦA ĐƠN ĐÃ HOÀN CHƯA ĐƯỢC NHẢ: {}", e.getMessage());
            return;
        }
        if (!processedEvents.markIfNew(QUEUE, event.eventId().toString())) {
            log.debug("Sự kiện {} đã xử lý trước đó", event.eventId());
            return;
        }
        UUID orderId = event.uuid("orderId");
        if (orderId == null) {
            log.error("Message {} thiếu orderId, bỏ qua", event.eventType());
            return;
        }
        if (settleReservation.refund(orderId)) {
            log.info("Đã nhả ghế của đơn {} ({})", orderId, event.eventType());
        } else {
            log.debug("Đơn {} không còn đặt chỗ nào để nhả", orderId);
        }
    }
}
