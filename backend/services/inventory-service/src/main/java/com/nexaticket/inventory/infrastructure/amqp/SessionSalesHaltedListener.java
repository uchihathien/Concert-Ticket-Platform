// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.inventory.infrastructure.amqp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexaticket.inventory.application.command.SalesGateHandler;
import com.nexaticket.platform.idempotency.ConsumedEvent;
import com.nexaticket.platform.idempotency.ProcessedEvents;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Nhận {@code session.sales_halted} từ Catalog: sự kiện bị rút xuống hoặc bị huỷ, suất ngừng nhận
 * người mua mới.
 *
 * <p>Trước khi có consumer này, rút/huỷ chỉ đổi trạng thái ở Catalog. Inventory — chỗ thật sự chặn
 * khách — không biết gì, nên vé của một sự kiện đã huỷ vẫn giữ chỗ và bán được tới hết khung giờ
 * bán. Mỗi vé như thế là một khoản phải hoàn.
 *
 * <p>Cùng hợp đồng với các consumer khác: message hỏng thì ack và bỏ, message trùng thì bỏ, lỗi lúc
 * ghi thì ném lại để được giao lại.
 */
@Component
public class SessionSalesHaltedListener {

    private static final Logger log = LoggerFactory.getLogger(SessionSalesHaltedListener.class);
    private static final String QUEUE = "inventory.catalog.session-sales-halted";

    private final SalesGateHandler salesGate;
    private final ProcessedEvents processedEvents;
    private final ObjectMapper json;

    public SessionSalesHaltedListener(SalesGateHandler salesGate, ProcessedEvents processedEvents, ObjectMapper json) {
        this.salesGate = salesGate;
        this.processedEvents = processedEvents;
        this.json = json;
    }

    @RabbitListener(queues = QUEUE)
    @Transactional
    public void onSalesHalted(Message message) {
        ConsumedEvent event;
        try {
            event = ConsumedEvent.from(message, json);
        } catch (ConsumedEvent.MalformedEventException e) {
            log.error("Bỏ qua message session.sales_halted hỏng: {}", e.getMessage());
            return;
        }

        if (!processedEvents.markIfNew(QUEUE, event.eventId().toString())) {
            log.debug("Sự kiện {} đã xử lý trước đó", event.eventId());
            return;
        }

        UUID eventSessionId = event.uuid("eventSessionId");
        Instant haltedAt = instant(event.text("haltedAt"));
        if (eventSessionId == null || haltedAt == null) {
            // Hỏng VĨNH VIỄN: giao lại bao nhiêu lần cũng thế, và ném ở đây là chặn cả queue phía
            // sau — tức là chặn luôn những lệnh dừng bán hợp lệ của các sự kiện khác.
            log.error(
                    "Message session.sales_halted {} thiếu hoặc sai eventSessionId/haltedAt, bỏ qua", event.eventId());
            return;
        }
        String reason = event.text("reason");

        // Lỗi lúc ghi thì để nó thoát ra: transaction rollback kéo theo cả dấu processed_events,
        // và message được giao lại. Nuốt lỗi ở đây là mất một lệnh dừng bán mà không ai biết.
        salesGate.halt(eventSessionId, haltedAt, reason == null ? "UNKNOWN" : reason);
        log.info("Đã dừng bán suất {} từ {} ({})", eventSessionId, haltedAt, reason);
    }

    private static Instant instant(String value) {
        if (value == null) {
            return null;
        }
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
