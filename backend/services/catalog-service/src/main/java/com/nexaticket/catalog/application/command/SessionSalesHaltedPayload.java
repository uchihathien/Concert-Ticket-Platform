// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog.application.command;

import com.nexaticket.catalog.domain.model.Event;
import com.nexaticket.catalog.domain.model.EventSession;
import com.nexaticket.platform.outbox.OutboxWriter;
import java.time.Instant;

/**
 * Hợp đồng của sự kiện {@code session.sales_halted}: "suất này ngừng nhận người mua mới".
 *
 * <p>Phát khi sự kiện bị rút xuống hoặc bị huỷ — mỗi suất một message, cùng cách chia với
 * {@code session.published}. Trước khi có message này, rút/huỷ chỉ đổi một cột ở Catalog: trang
 * công khai biến mất, nhưng Inventory không hề biết và vẫn cho giữ chỗ tới hết {@code salesCloseAt}
 * — ai còn cầm {@code sessionId} vẫn mua được vé của một sự kiện đã huỷ.
 *
 * <p><b>{@code haltedAt} là mốc theo đồng hồ của Catalog, và nó là thứ làm cho hai loại message
 * không phụ thuộc thứ tự.</b> {@code session.published} mang {@code publishedAt} cùng đồng hồ;
 * Inventory coi suất là đang dừng khi và chỉ khi {@code haltedAt >= publishedAt}. Rút xuống rồi bán
 * lại ngay thì dù hai message tới Inventory theo thứ tự nào, mốc mới hơn vẫn thắng.
 *
 * <p>Mọi UUID và mốc thời gian là {@link String}, cùng lý do với {@link SessionPublishedPayload}.
 *
 * @param reason {@code UNPUBLISHED} (tạm dừng, có thể bán lại) hoặc {@code CANCELLED} (dứt khoát)
 */
public record SessionSalesHaltedPayload(
        String eventSessionId, String eventId, String organizationId, String reason, String haltedAt) {

    static final String EXCHANGE = "nexaticket.catalog";
    static final String EVENT_TYPE = "session.sales_halted";
    static final String REASON_UNPUBLISHED = "UNPUBLISHED";
    static final String REASON_CANCELLED = "CANCELLED";

    /**
     * Ghi vào outbox một message cho mỗi suất của sự kiện.
     *
     * <p>Phải gọi trong cùng transaction với lệnh đổi trạng thái: hoặc sự kiện đã rút/huỷ <b>và</b>
     * Inventory sẽ được báo, hoặc không có gì xảy ra. Đổi trạng thái xong mới phát ở một transaction
     * khác thì một lần sập giữa chừng để lại đúng cái lỗi mà message này sinh ra để chữa.
     */
    static void appendForEachSession(OutboxWriter outbox, Event event, String reason, Instant haltedAt) {
        for (EventSession session : event.sessions()) {
            outbox.append(EXCHANGE, "EventSession", session.id(), EVENT_TYPE, of(event, session, reason, haltedAt));
        }
    }

    static SessionSalesHaltedPayload of(Event event, EventSession session, String reason, Instant haltedAt) {
        return new SessionSalesHaltedPayload(
                session.id().toString(),
                event.id().toString(),
                event.organizationId().toString(),
                reason,
                haltedAt.toString());
    }
}
