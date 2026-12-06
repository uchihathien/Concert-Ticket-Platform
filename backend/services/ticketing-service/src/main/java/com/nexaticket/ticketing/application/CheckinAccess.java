// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ticketing.application;

import com.nexaticket.kernel.access.Permission;
import com.nexaticket.kernel.id.TenantId;
import com.nexaticket.platform.security.tenant.TenantContext;
import com.nexaticket.platform.security.tenant.TenantScope;
import com.nexaticket.platform.web.error.ApiException;
import com.nexaticket.ticketing.domain.port.CatalogPort;
import com.nexaticket.ticketing.domain.port.CheckinAssignmentRepository;
import com.nexaticket.ticketing.domain.port.CheckinAssignmentRepository.Assignment;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Ai được soát vé của suất nào — kiểm ở <b>mọi</b> lượt quét, không dựa vào việc app ẩn hiện gì.
 *
 * <p>Hai đường vào, và chỉ hai:
 *
 * <ul>
 *   <li>Người quản lý được sự kiện của tổ chức ({@link Permission#CATALOG_MANAGE} — chủ tổ chức,
 *       quản trị, quản lý sự kiện): soát mọi sự kiện <b>của tổ chức mình</b>, không cần được gán.
 *   <li>Người chỉ có {@link Permission#CHECKIN_SCAN} (thành viên vai Staff): chỉ những sự kiện hoặc
 *       suất ban tổ chức đã gán cho họ, và chỉ khi phân công <b>còn hiệu lực</b> — suất cuối trong
 *       phạm vi được gán chưa kết thúc quá 6 giờ.
 * </ul>
 *
 * <p>Hết hạn không cần job nào khoá tài khoản: hạn được so ngay ở đây. Người đó vẫn là thành viên
 * Staff của tổ chức để lần sau ban tổ chức gán tiếp.
 *
 * <p>"Của tổ chức mình" không kiểm ở đây mà ở {@code CheckInHandler}: vé phải thuộc tổ chức trên
 * đường dẫn, nên người của tổ chức khác không soát được dù lọt qua bước này.
 */
@Component
public class CheckinAccess {

    private static final Logger log = LoggerFactory.getLogger(CheckinAccess.class);

    private final CheckinAssignmentRepository assignments;
    private final CatalogPort catalog;
    private final CheckinShifts shifts;
    private final Clock clock;

    public CheckinAccess(
            CheckinAssignmentRepository assignments, CatalogPort catalog, CheckinShifts shifts, Clock clock) {
        this.assignments = assignments;
        this.catalog = catalog;
        this.shifts = shifts;
        this.clock = clock;
    }

    /**
     * Phạm vi của một lượt QUÉT.
     *
     * @param shiftGate cổng của ca đang trực — ghi vào lượt quét thay cho thứ máy gửi lên; {@code null}
     *     với người quản lý sự kiện (không bị ràng buộc ca)
     */
    public record ScannerScope(TenantScope scope, String shiftGate) {}

    /**
     * Như {@link #requireScanner}, cộng thêm ràng buộc CA cho nhân viên chỉ có vai soát vé: phải có
     * phiên ca đang mở ở một ca của đúng suất này, và đang trong khung giờ của ca (sớm tối đa 30 phút).
     *
     * <p>Dùng cho mọi đường GHI một lượt quét (quét, đồng bộ offline, cho vào bằng tra cứu). Đường
     * chỉ đọc (lịch sử) vẫn là {@link #requireScanner}: xem lại sau ca không phải là soát vé.
     *
     * @param at thời điểm của lượt quét — lượt quét offline đồng bộ muộn thì là lúc máy quét, không
     *     phải lúc gửi lên
     */
    public ScannerScope requireScannerOnShift(TenantId organizationId, UUID eventSessionId, Instant at) {
        Instant when = at != null ? at : clock.instant();
        // Hạn phân công cũng xét tại lúc quét: lượt quét hợp lệ gửi lên muộn không được bị từ chối
        // chỉ vì phân công đã hết hạn trong lúc máy chưa có mạng.
        TenantScope scope = requireScannerAt(organizationId, eventSessionId, when);
        if (TenantContext.has(Permission.CATALOG_MANAGE, organizationId)) {
            return new ScannerScope(scope, null);
        }
        // Lượt quét đã xảy ra (offline): tìm ca bao trùm thời điểm quét, kể cả khi ca đã đóng.
        var covering = at != null
                ? shifts.shiftCovering(organizationId.value(), scope.userId().value(), eventSessionId, when)
                : shifts.activeShift(organizationId.value(), scope.userId().value(), eventSessionId, when);
        return covering.map(shift -> new ScannerScope(scope, shift.gateName())).orElseThrow(() -> {
            log.warn(
                    "Từ chối SHIFT_NOT_ACTIVE: nhân viên {} quét suất {} lúc {} khi không trong ca",
                    scope.userId().value(),
                    eventSessionId,
                    when);
            return new ApiException(
                    TicketingErrorCode.SHIFT_NOT_ACTIVE, "Bạn chưa bắt đầu ca trực của suất này, hoặc ca đã kết thúc.");
        });
    }

    /** Đòi quyền soát vé cho suất này; trả về phạm vi của người gọi. */
    public TenantScope requireScanner(TenantId organizationId, UUID eventSessionId) {
        return requireScannerAt(organizationId, eventSessionId, clock.instant());
    }

    /**
     * Cửa vào của một LÔ đồng bộ offline: phải có quyền soát vé và đã được gán suất này, nhưng không
     * xét hạn phân công. Hạn và ca trực được kiểm cho từng lượt, tại thời điểm quét của lượt đó, bằng
     * {@link #requireScannerOnShift}.
     */
    public void requireScannerForSync(TenantId organizationId, UUID eventSessionId) {
        requireScannerAt(organizationId, eventSessionId, null);
    }

    private TenantScope requireScannerAt(TenantId organizationId, UUID eventSessionId, Instant at) {
        TenantScope scope = TenantContext.requirePermission(Permission.CHECKIN_SCAN, organizationId);
        requireAssigned(
                TenantContext.has(Permission.CATALOG_MANAGE, organizationId),
                organizationId.value(),
                scope.userId().value(),
                eventSessionId,
                at);
        return scope;
    }

    /**
     * @param managesOrganization người gọi quản lý được sự kiện của tổ chức — tách thành tham số để
     *     luật này kiểm được mà không cần dựng cả ngữ cảnh đăng nhập
     */
    public void requireAssigned(boolean managesOrganization, UUID organizationId, UUID userId, UUID eventSessionId) {
        requireAssigned(managesOrganization, organizationId, userId, eventSessionId, clock.instant());
    }

    /** @param at thời điểm xét hạn phân công; {@code null} là chỉ kiểm đã được gán, không xét hạn */
    void requireAssigned(
            boolean managesOrganization, UUID organizationId, UUID userId, UUID eventSessionId, Instant at) {
        if (managesOrganization) {
            return;
        }
        // Không đọc được suất thuộc sự kiện nào thì KHÔNG cho qua. Khác với bước kiểm giờ mở cổng
        // (catalog im lặng thì bỏ qua): ở đó cái mất là một quy tắc về giờ, còn ở đây cái mất là
        // chính câu trả lời "người này có được phép không".
        UUID eventId = catalog.sessionInfo(eventSessionId)
                .map(CatalogPort.SessionInfo::eventId)
                .orElseThrow(CheckinAccess::unverified);

        List<Assignment> covering = assignments.forUserEvent(organizationId, userId, eventId).stream()
                .filter(row ->
                        row.eventSessionId() == null || row.eventSessionId().equals(eventSessionId))
                .toList();
        if (covering.isEmpty()) {
            throw new ApiException(TicketingErrorCode.NOT_YOUR_EVENT, "Bạn chưa được gán soát vé cho suất này.");
        }

        if (at == null) {
            return;
        }

        CatalogPort.EventSchedule schedule;
        try {
            schedule = catalog.eventSchedules(List.of(eventId)).get(eventId);
        } catch (CatalogPort.CatalogUnavailableException e) {
            throw unverified();
        }
        if (schedule == null) {
            throw unverified();
        }
        boolean active = covering.stream()
                .anyMatch(row -> CheckinAssignments.window(row, schedule).activeAt(at));
        if (!active) {
            throw new ApiException(
                    TicketingErrorCode.CHECKIN_ASSIGNMENT_EXPIRED,
                    "Phân công soát vé cho sự kiện này đã hết hạn. Liên hệ ban tổ chức nếu cần gán lại.");
        }
    }

    private static ApiException unverified() {
        return new ApiException(
                TicketingErrorCode.NOT_YOUR_EVENT,
                "Chưa xác minh được quyền soát vé cho suất này. Thử lại sau ít phút.");
    }
}
