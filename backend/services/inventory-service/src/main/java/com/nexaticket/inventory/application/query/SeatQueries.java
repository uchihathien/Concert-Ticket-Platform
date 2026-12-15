// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.inventory.application.query;

import com.nexaticket.inventory.application.InventoryErrorCode;
import com.nexaticket.inventory.domain.model.PurchaseLimits;
import com.nexaticket.inventory.domain.model.SessionInventory;
import com.nexaticket.inventory.domain.port.SeatRepository;
import com.nexaticket.inventory.domain.port.SessionInventoryRepository;
import com.nexaticket.platform.web.error.ApiException;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Đường đọc sơ đồ chỗ.
 *
 * <p>Trả DTO của tầng application chứ không trả aggregate ra ngoài — controller không được chạm vào
 * domain (tactical-ddd.md §7).
 */
@Service
public class SeatQueries {

    private final SessionInventoryRepository sessions;
    private final SeatRepository seats;

    public SeatQueries(SessionInventoryRepository sessions, SeatRepository seats) {
        this.sessions = sessions;
        this.seats = seats;
    }

    /**
     * @param viewerId người đang xem, hoặc {@code null} nếu chưa đăng nhập
     */
    @Transactional(readOnly = true)
    public SeatMapView seatMap(UUID eventSessionId, UUID viewerId) {
        SessionInventory inventory = sessions.findBySessionId(eventSessionId)
                .orElseThrow(() -> new ApiException(InventoryErrorCode.SESSION_NOT_FOUND, "Event session not found"));

        // Đọc version TRƯỚC khi đọc ghế. Ngược lại (như bản cũ) thì một lần giữ chỗ chen giữa hai lệnh đọc làm
        // version MỚI đi kèm dữ liệu CŨ; ETag lấy từ version đó nên client giữ dữ liệu cũ dưới ETag mới và
        // nhận 304 mãi tới lần đổi sau. Version cũ đi kèm dữ liệu mới thì vô hại: lần sau chỉ tải lại thừa một lần.
        long version = sessions.currentAvailabilityVersion(eventSessionId);

        var seatRows = seats.seatedRows(eventSessionId).stream()
                .map(SeatQueries::toSeat)
                .toList();

        return new SeatMapView(
                eventSessionId,
                version,
                seatRows,
                standingZones(eventSessionId),
                allowanceOf(inventory, eventSessionId, viewerId));
    }

    /**
     * Phần thay đổi kể từ {@code sinceVersion}: chỉ những chỗ đã đổi, đọc thẳng từ PostgreSQL theo index — không
     * đọc lại cả suất, không cache. Xem V0105 về vì sao "status_version > since" không bỏ sót thay đổi nào.
     *
     * <p>REPEATABLE READ: version và các chỗ phải đến từ CÙNG một snapshot. Đọc ở hai snapshot (READ COMMITTED) thì
     * một giao dịch commit chen giữa hai câu làm client nhận version mới mà thiếu chỗ của giao dịch đó — lần sau
     * nó hỏi từ version mới và mất hẳn thay đổi ấy.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SeatMapChangesView seatMapChanges(UUID eventSessionId, long sinceVersion, UUID viewerId) {
        SessionInventory inventory = sessions.findBySessionId(eventSessionId)
                .orElseThrow(() -> new ApiException(InventoryErrorCode.SESSION_NOT_FOUND, "Event session not found"));
        long version = sessions.currentAvailabilityVersion(eventSessionId);

        if (sinceVersion > version) {
            return new SeatMapChangesView(eventSessionId, version, true, List.of(), null, null);
        }

        var changed = seats.seatedRowsChangedSince(eventSessionId, sinceVersion).stream()
                .map(SeatQueries::toSeat)
                .toList();
        var zones = seats.standingChangedSince(eventSessionId, sinceVersion) ? standingZones(eventSessionId) : null;

        return new SeatMapChangesView(
                eventSessionId, version, false, changed, zones, allowanceOf(inventory, eventSessionId, viewerId));
    }

    private List<SeatMapView.StandingZone> standingZones(UUID eventSessionId) {
        return seats.standingZones(eventSessionId).stream()
                .map(z -> new SeatMapView.StandingZone(
                        z.zoneCode(), z.ticketTypeId(), z.ticketTypeName(), z.priceVnd(), z.available(), z.capacity()))
                .toList();
    }

    private SeatMapView.PurchaseAllowance allowanceOf(SessionInventory inventory, UUID eventSessionId, UUID viewerId) {
        if (viewerId == null) {
            return null;
        }
        PurchaseLimits limits = inventory.limits();
        int used = seats.countUnitsHeldBy(eventSessionId, viewerId);
        return new SeatMapView.PurchaseAllowance(limits.maxTicketsPerCustomer(), used, limits.remainingFor(used));
    }

    private static SeatMapView.Seat toSeat(SeatRepository.SeatRow r) {
        return new SeatMapView.Seat(
                r.id(),
                r.seatCode(),
                r.zoneCode(),
                r.sectionLabel(),
                r.rowLabel(),
                r.seatLabel(),
                r.posX(),
                r.posY(),
                r.ticketTypeId(),
                r.ticketTypeName(),
                r.priceVnd(),
                r.status());
    }

    /**
     * Version hiện tại của suất — một câu truy vấn nhẹ, không dựng sơ đồ.
     *
     * <p>Để trả 304 mà không phải đọc và dựng hàng chục nghìn ghế chỉ để rồi vứt đi. Suất không tồn tại trả 0:
     * không ai có ETag "0-…" nên request đó luôn đi tiếp vào {@link #seatMap} và nhận 404 ở đó.
     */
    @Transactional(readOnly = true)
    public long availabilityVersion(UUID eventSessionId) {
        return sessions.currentAvailabilityVersion(eventSessionId);
    }

    /**
     * Tồn kho gộp theo zone và trạng thái, cho màn hình quản trị của ban tổ chức.
     *
     * <p>Ném {@code SESSION_NOT_FOUND} khi suất chưa được dựng tồn kho. Với sự kiện còn nháp thì đó
     * là trạng thái bình thường, không phải sự cố — bên gọi (bảng điều khiển của catalog) hiểu 404
     * đúng như vậy và hiện "chưa lên bán" thay vì báo lỗi.
     */
    @Transactional(readOnly = true)
    public SeatStatusView seatStatus(UUID eventSessionId) {
        sessions.findBySessionId(eventSessionId)
                .orElseThrow(() -> new ApiException(InventoryErrorCode.SESSION_NOT_FOUND, "Event session not found"));

        List<SeatStatusView.ZoneStatus> zones = seats.zoneStatusCounts(eventSessionId).stream()
                .map(row -> new SeatStatusView.ZoneStatus(
                        row.zoneCode(),
                        row.admissionType(),
                        row.available(),
                        row.held(),
                        row.reserved(),
                        row.sold(),
                        row.blocked()))
                .toList();

        return new SeatStatusView(eventSessionId, sessions.currentAvailabilityVersion(eventSessionId), zones);
    }
}
