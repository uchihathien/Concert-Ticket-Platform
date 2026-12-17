// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog.domain.model;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Một suất diễn của sự kiện, cùng các hạng vé bán ở suất đó.
 *
 * <p>Giá gắn với suất chứ không với sự kiện: cùng một vở kịch, suất tối thứ Bảy và suất chiều thứ
 * Ba hiếm khi cùng giá. Gắn giá ở tầng sự kiện sẽ khiến mọi ban tổ chức muốn phân biệt phải tạo
 * hai sự kiện trùng tên.
 *
 * @param maxSeatedPerHold trần do ban tổ chức khai; {@code null} nghĩa là theo mặc định nền tảng.
 *     Kế thừa chỉ được giải lúc publish, xem {@link PurchaseLimits#resolve}.
 */
public record EventSession(
        UUID id,
        UUID eventId,
        Instant startsAt,
        Instant endsAt,
        Instant salesOpenAt,
        Instant salesCloseAt,
        Integer maxSeatedPerHold,
        Integer maxStandingPerHold,
        Integer maxUnitsPerHold,
        Integer maxTicketsPerCustomer,
        List<TicketType> ticketTypes) {

    public EventSession {
        if (startsAt == null || salesOpenAt == null || salesCloseAt == null) {
            throw new IllegalArgumentException("Suất diễn phải có giờ diễn và cửa bán");
        }
        ticketTypes = List.copyOf(ticketTypes);
    }

    public static EventSession create(
            UUID eventId,
            Instant startsAt,
            Instant endsAt,
            Instant salesOpenAt,
            Instant salesCloseAt,
            Integer maxSeatedPerHold,
            Integer maxStandingPerHold,
            Integer maxUnitsPerHold,
            Integer maxTicketsPerCustomer) {
        return new EventSession(
                UUID.randomUUID(),
                eventId,
                startsAt,
                endsAt,
                salesOpenAt,
                salesCloseAt,
                maxSeatedPerHold,
                maxStandingPerHold,
                maxUnitsPerHold,
                maxTicketsPerCustomer,
                List.of());
    }

    /**
     * Cửa bán có hợp lệ không.
     *
     * <p>Cửa bán phải mở trước giờ diễn và đóng <b>trước hoặc đúng</b> giờ diễn. Trước đây cho phép
     * kéo dài quá giờ diễn (bán cho người đến muộn), nhưng nghiệp vụ đã chốt: suất đang diễn không
     * nhận đặt vé mới. Inventory chỉ biết {@code salesCloseAt}, nên luật phải nằm ở đây.
     */
    public boolean hasValidSalesWindow() {
        return salesCloseAt.isAfter(salesOpenAt) && salesOpenAt.isBefore(startsAt) && !salesCloseAt.isAfter(startsAt);
    }

    public boolean sellsSomething() {
        return !ticketTypes.isEmpty();
    }

    /** Giá thấp nhất của suất, dùng cho nhãn "từ 500.000đ". Không có hạng vé nào thì trả null. */
    public Long fromPriceVnd() {
        return ticketTypes.stream().mapToLong(TicketType::priceVnd).min().stream()
                .boxed()
                .findFirst()
                .orElse(null);
    }
}
