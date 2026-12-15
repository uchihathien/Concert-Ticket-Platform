// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog.application.command;

import com.nexaticket.catalog.application.CatalogAccess;
import com.nexaticket.catalog.application.CatalogErrorCode;
import com.nexaticket.catalog.domain.model.Event;
import com.nexaticket.catalog.domain.model.EventStatus;
import com.nexaticket.catalog.domain.port.EventRepository;
import com.nexaticket.platform.outbox.OutboxWriter;
import com.nexaticket.platform.web.error.ApiException;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Huỷ sự kiện, và xoá hẳn bản nháp.
 *
 * <p>Hai lệnh nhìn giống nhau nhưng khác hẳn về hệ quả, nên chúng nằm cạnh nhau ở đây để chỗ khác
 * nhau đó không bị bỏ sót:
 *
 * <ul>
 *   <li><b>Xoá</b> chỉ áp dụng cho bản nháp chưa từng lên bán. Khi đó chưa có tồn kho, chưa có vé,
 *       chưa có gì ở service khác trỏ vào — xoá là xoá sạch, và một sự kiện gõ nhầm không phải nằm
 *       lại trong danh sách mãi mãi.
 *   <li><b>Huỷ</b> áp dụng cho sự kiện đã bán. Không xoá gì cả: tồn kho, vé đã phát và bản ghi
 *       thanh toán đều còn nguyên, vì đó là những thứ cần để hoàn tiền và để đối soát. Chỉ trạng
 *       thái đổi, và sự kiện biến khỏi trang công khai.
 * </ul>
 *
 * <p><b>Huỷ thì dừng bán.</b> Bản trước không báo gì cho Inventory, với lý lẽ rằng "không bán nữa"
 * là việc của cửa bán. Nhưng một sự kiện đã huỷ thì không còn đường nào để đóng cửa bán: suất không
 * sửa được nữa, đồng bộ lại chỉ dành cho sự kiện đang bán. Kết quả là vé của một sự kiện đã huỷ vẫn
 * bán được tới hết {@code salesCloseAt}, và mỗi vé bán thêm là một khoản phải hoàn. Nên huỷ phát
 * {@code session.sales_halted} cho từng suất — chỉ đóng cửa giữ chỗ, không xoá ghế, không đụng vé
 * đã phát. Hoàn tiền cho vé đã bán vẫn là quy trình riêng (docs/02-catalog-admin/state-machines.md).
 */
@Service
public class CancelEventHandler {

    private final EventRepository events;
    private final OutboxWriter outbox;
    private final CatalogAccess access;
    private final Clock clock;

    public CancelEventHandler(EventRepository events, OutboxWriter outbox, CatalogAccess access, Clock clock) {
        this.events = events;
        this.outbox = outbox;
        this.access = access;
        this.clock = clock;
    }

    @Transactional
    public void cancel(UUID organizationId, UUID eventId) {
        Event event = load(organizationId, eventId);
        if (event.status() == EventStatus.CANCELLED) {
            throw new ApiException(CatalogErrorCode.INVALID_EVENT_STATE, "Sự kiện đã huỷ rồi");
        }
        // Bản nháp chưa từng có tồn kho bên Inventory, nên không có cửa nào để đóng. UNPUBLISHED
        // thì vẫn phát: sự kiện có thể đã bị rút xuống từ trước khi message này tồn tại.
        boolean hasInventory = event.status() != EventStatus.DRAFT;

        event.cancel();
        events.update(event);
        if (hasInventory) {
            SessionSalesHaltedPayload.appendForEachSession(
                    outbox, event, SessionSalesHaltedPayload.REASON_CANCELLED, clock.instant());
        }
    }

    @Transactional
    public void deleteDraft(UUID organizationId, UUID eventId) {
        Event event = load(organizationId, eventId);
        if (!event.isDeletable()) {
            throw new ApiException(
                    CatalogErrorCode.INVALID_EVENT_STATE,
                    "Chỉ xoá được bản nháp chưa từng lên bán; sự kiện đã bán thì dùng huỷ");
        }
        events.deleteEvent(event.id());
    }

    private Event load(UUID organizationId, UUID eventId) {
        access.requireCatalogManager(organizationId);
        return events.findByIdForOrganization(organizationId, eventId)
                .orElseThrow(() -> new ApiException(CatalogErrorCode.EVENT_NOT_FOUND, "Event not found"));
    }
}
