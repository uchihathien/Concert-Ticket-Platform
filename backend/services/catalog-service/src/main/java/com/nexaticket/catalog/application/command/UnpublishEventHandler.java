// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog.application.command;

import com.nexaticket.catalog.application.CatalogAccess;
import com.nexaticket.catalog.application.CatalogErrorCode;
import com.nexaticket.catalog.domain.model.Event;
import com.nexaticket.catalog.domain.port.EventRepository;
import com.nexaticket.platform.outbox.OutboxWriter;
import com.nexaticket.platform.web.error.ApiException;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Rút sự kiện khỏi trang công khai, và dừng bán thêm.
 *
 * <p>Tồn kho vẫn còn, ghế đã bán vẫn thuộc về người mua, vé đã phát vẫn quét được ở cửa. "Rút
 * xuống" chỉ có nghĩa là <b>không bán thêm nữa</b> — và để câu đó đúng thì Inventory phải được báo.
 * Bản trước chỉ đổi một cột ở Catalog: trang công khai biến mất, nhưng ai còn giữ link trực tiếp
 * tới suất diễn vẫn giữ chỗ và trả tiền được tới hết cửa bán.
 *
 * <p>Thứ được phát là {@code session.sales_halted}, <b>không phải</b> lệnh xoá tồn kho: Inventory
 * chỉ đóng cửa giữ chỗ của suất, không đụng một ghế nào. Publish lại là mở bán lại — mốc publish
 * mới hơn mốc dừng thì thắng ({@link SessionSalesHaltedPayload}).
 */
@Service
public class UnpublishEventHandler {

    private final EventRepository events;
    private final OutboxWriter outbox;
    private final CatalogAccess access;
    private final Clock clock;

    public UnpublishEventHandler(EventRepository events, OutboxWriter outbox, CatalogAccess access, Clock clock) {
        this.events = events;
        this.outbox = outbox;
        this.access = access;
        this.clock = clock;
    }

    @Transactional
    public void handle(UUID organizationId, UUID eventId) {
        access.requireCatalogManager(organizationId);

        Event event = events.findByIdForOrganization(organizationId, eventId)
                .orElseThrow(() -> new ApiException(CatalogErrorCode.EVENT_NOT_FOUND, "Event not found"));
        if (!event.status().isVisibleToPublic()) {
            throw new ApiException(CatalogErrorCode.EVENT_NOT_PUBLISHED, "Sự kiện không ở trạng thái đang bán");
        }

        event.unpublish();
        events.update(event);
        SessionSalesHaltedPayload.appendForEachSession(
                outbox, event, SessionSalesHaltedPayload.REASON_UNPUBLISHED, clock.instant());
    }
}
