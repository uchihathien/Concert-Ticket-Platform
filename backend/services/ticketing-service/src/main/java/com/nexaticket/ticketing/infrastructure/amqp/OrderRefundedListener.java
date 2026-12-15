// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ticketing.infrastructure.amqp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexaticket.platform.idempotency.ConsumedEvent;
import com.nexaticket.platform.idempotency.ProcessedEvents;
import com.nexaticket.ticketing.domain.port.TicketRepository;
import java.time.Clock;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Nhận {@code order.refunded} và thu hồi vé của đơn — QR của đơn đã hoàn không còn quét vào cửa được.
 *
 * <p>{@link TicketRepository#revokeByOrder} chỉ đổi vé {@code VALID → REVOKED} bằng
 * {@code UPDATE … WHERE order_id=? AND status='VALID'}: gọi lặp không thu hồi thêm gì (idempotent), và vé
 * {@code CHECKED_IN} <b>không bị đụng tới</b> — người đã vào cửa thì trạng thái đó là bằng chứng, và đổi nó sẽ
 * xoá mất. Ordering đã chặn hoàn tự động khi có vé đã soát; nếu vẫn có (đua check-in đúng lúc hoàn), vé đó giữ
 * nguyên và hiện ở báo cáo vào cửa cho người đối soát.
 *
 * <p>{@code ProcessedEvents} chỉ để bớt một câu UPDATE khi message giao lại; tính đúng đắn đã nằm ở điều kiện
 * {@code status='VALID'}.
 *
 * <p>Hàng đợi riêng {@code ticketing.ordering.refunded}: việc phát vé ({@code ticketing.ordering.paid}) và thu
 * hồi vé không chặn nhau.
 */
@Component
public class OrderRefundedListener {

    private static final Logger log = LoggerFactory.getLogger(OrderRefundedListener.class);
    private static final String QUEUE = "ticketing.ordering.refunded";

    private final TicketRepository tickets;
    private final ProcessedEvents processedEvents;
    private final ObjectMapper json;
    private final Clock clock;

    public OrderRefundedListener(
            TicketRepository tickets, ProcessedEvents processedEvents, ObjectMapper json, Clock clock) {
        this.tickets = tickets;
        this.processedEvents = processedEvents;
        this.json = json;
        this.clock = clock;
    }

    @RabbitListener(queues = QUEUE)
    @Transactional
    public void onOrderRefunded(Message message) {
        ConsumedEvent event;
        try {
            event = ConsumedEvent.from(message, json);
        } catch (ConsumedEvent.MalformedEventException e) {
            log.error("Bỏ qua message order.refunded hỏng — VÉ CỦA ĐƠN ĐÃ HOÀN CHƯA ĐƯỢC THU HỒI: {}", e.getMessage());
            return;
        }
        if (!processedEvents.markIfNew(QUEUE, event.eventId().toString())) {
            log.debug("Sự kiện {} đã xử lý trước đó", event.eventId());
            return;
        }
        UUID orderId = event.uuid("orderId");
        if (orderId == null) {
            log.error("Message order.refunded thiếu orderId, không thu hồi được vé");
            return;
        }
        int revoked = tickets.revokeByOrder(orderId, "REFUNDED", clock.instant());
        log.info("Đã thu hồi {} vé của đơn {} do hoàn tiền", revoked, orderId);
    }
}
