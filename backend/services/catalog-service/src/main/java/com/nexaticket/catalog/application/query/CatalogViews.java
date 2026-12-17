// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog.application.query;

import com.nexaticket.catalog.domain.model.LayoutShape;
import com.nexaticket.catalog.domain.model.StageArea;
import com.nexaticket.catalog.domain.model.ZoneLayout;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * DTO của đường đọc.
 *
 * <p>Gom vào một file vì chúng chỉ có nghĩa khi đọc cùng nhau: đây là hình dạng JSON mà frontend
 * nhận, và một thay đổi ở đây thường kéo theo hai ba record khác. Tách ra mười file làm việc rà
 * lại hợp đồng phải mở mười tab.
 *
 * <p>Đây là DTO của tầng application, không phải aggregate của domain: controller chỉ được chạm
 * vào tầng application (ArchitectureRules.hexagonalLayers), và đường đọc không cần bất biến của
 * aggregate — nó cần đúng những cột mà màn hình hiển thị.
 */
public final class CatalogViews {

    private CatalogViews() {}

    /**
     * Một thẻ sự kiện trên trang danh sách công khai.
     *
     * <p>Ba trường khung bán cho phép giao diện hiện trạng thái (đang mở bán, sắp mở bán, đã đóng
     * bán, đang diễn ra, đã kết thúc) mà không phải tải chi tiết từng sự kiện. Chúng là mốc thời
     * gian chứ không phải một nhãn tính sẵn: thẻ được cache 2 phút, còn nhãn thì đổi đúng lúc qua
     * mốc — client tự so với giờ hiện tại.
     *
     * @param salesOpenUntil có suất đang mở bán: mốc đóng bán hiệu lực (sớm hơn giữa
     *     {@code salesCloseAt} và giờ diễn) muộn nhất trong các suất đó; {@code null} khi không có
     *     suất nào đang bán
     * @param nextSalesOpenAt mốc mở bán sớm nhất của các suất CHƯA mở bán; {@code null} khi không có
     * @param liveUntil có suất đang diễn: giờ kết thúc muộn nhất của chúng (không khai giờ kết thúc
     *     thì coi như 6 giờ, khớp cổng soát vé); {@code null} khi không có suất nào đang diễn
     */
    public record EventCard(
            String slug,
            String title,
            String summary,
            String category,
            String posterUrl,
            String city,
            String venueName,
            Instant nextSessionAt,
            Long fromPriceVnd,
            int sessionCount,
            Instant salesOpenUntil,
            Instant nextSalesOpenAt,
            Instant liveUntil) {

        /** Thẻ không kèm khung bán — cho nơi chỉ cần thông tin hiển thị. */
        public EventCard(
                String slug,
                String title,
                String summary,
                String category,
                String posterUrl,
                String city,
                String venueName,
                Instant nextSessionAt,
                Long fromPriceVnd,
                int sessionCount) {
            this(
                    slug,
                    title,
                    summary,
                    category,
                    posterUrl,
                    city,
                    venueName,
                    nextSessionAt,
                    fromPriceVnd,
                    sessionCount,
                    null,
                    null,
                    null);
        }
    }

    /** Trang chi tiết công khai. */
    public record EventDetail(
            String slug,
            String title,
            String summary,
            String description,
            String category,
            String posterUrl,
            String city,
            String venueName,
            String venueAddress,
            /**
             * Ảnh sơ đồ khu vực ghế do ban tổ chức tải lên, đã giải: ảnh riêng của sự kiện nếu
             * có, không thì ảnh chung của địa điểm, không nữa thì {@code null} — và khi ấy giao
             * diện dùng sơ đồ hệ thống tự vẽ. Giải ở câu truy vấn chứ không ở giao diện: thứ tự
             * ưu tiên là một luật, và một luật nằm trong TypeScript của bốn app là bốn bản sao.
             */
            String seatMapImageUrl,
            List<PublicSession> sessions) {}

    public record PublicSession(
            UUID id,
            Instant startsAt,
            Instant endsAt,
            Instant salesOpenAt,
            Instant salesCloseAt,
            List<PublicTier> tiers) {

        /** Nhãn "từ 500.000đ". Không có hạng vé nào thì null, và frontend ẩn nhãn. */
        public Long fromPriceVnd() {
            return tiers.stream().mapToLong(PublicTier::priceVnd).min().stream()
                    .boxed()
                    .findFirst()
                    .orElse(null);
        }
    }

    public record PublicTier(UUID id, String name, long priceVnd, String zoneCode, String zoneName, int capacity) {}

    /**
     * Ảnh sơ đồ khu vực ghế, nhìn từ màn hình quản trị.
     *
     * @param eventImageUrl ảnh riêng của sự kiện, {@code null} nếu chưa đặt
     * @param venueImageUrl ảnh chung của địa điểm, {@code null} nếu chưa đặt
     */
    public record SeatMapImages(String eventImageUrl, String venueImageUrl) {

        /**
         * Tấm khách thật sự nhìn thấy. Cùng thứ tự ưu tiên với câu truy vấn của trang công khai.
         *
         * <p>{@code @JsonProperty} là bắt buộc: với record, Jackson chỉ tuần tự hoá các thành
         * phần khai trong ngoặc. Một phương thức dẫn xuất không mang annotation sẽ lặng lẽ vắng
         * mặt trong JSON — không lỗi, chỉ là một trường không bao giờ tới nơi.
         */
        @com.fasterxml.jackson.annotation.JsonProperty("effectiveImageUrl")
        public String effectiveImageUrl() {
            return eventImageUrl != null ? eventImageUrl : venueImageUrl;
        }
    }

    /** Một dòng trong bảng sự kiện của khu vực quản trị. Có cả nháp. */
    public record AdminEventRow(
            UUID id,
            String slug,
            String title,
            String category,
            String status,
            Instant publishedAt,
            String venueName,
            Instant nextSessionAt,
            int sessionCount,
            int ticketTypeCount,
            int capacity) {}

    /** Chi tiết một sự kiện trong khu vực quản trị, đủ để dựng cả trang chỉnh sửa. */
    public record AdminEventDetail(
            UUID id,
            String slug,
            String title,
            String summary,
            String description,
            String category,
            String posterUrl,
            String status,
            Instant publishedAt,
            AdminVenue venue,
            List<AdminSession> sessions,
            /** Những gì còn thiếu để publish. Rỗng nghĩa là bấm Publish được. */
            List<String> blockers) {}

    public record AdminSession(
            UUID id,
            Instant startsAt,
            Instant endsAt,
            Instant salesOpenAt,
            Instant salesCloseAt,
            Integer maxSeatedPerHold,
            Integer maxStandingPerHold,
            Integer maxUnitsPerHold,
            Integer maxTicketsPerCustomer,
            List<AdminTicketType> ticketTypes) {}

    /** Dữ liệu tối thiểu cho staff chọn suất diễn để check-in. */
    public record CheckinSession(
            UUID eventSessionId, UUID eventId, String eventTitle, String venueName, Instant startsAt, Instant endsAt) {}

    /**
     * Giờ diễn và tên sự kiện của một suất — thứ ticketing-service cần để kiểm giờ mở cổng và để
     * ghi tên sự kiện vào thông báo check-in.
     *
     * @param endsAt {@code null} khi ban tổ chức không khai giờ kết thúc
     */
    public record SessionInfo(UUID eventSessionId, UUID eventId, String eventTitle, Instant startsAt, Instant endsAt) {}

    /**
     * Lịch diễn của một sự kiện — ticketing-service dùng để biết phân công soát vé còn hiệu lực
     * không (hết hạn sau suất cuối 6 giờ) và để kiểm sự kiện có đúng của tổ chức không.
     *
     * @param sessions mọi suất, kể cả đã qua, sớm nhất trước
     */
    public record EventSchedule(
            UUID eventId, UUID organizationId, String eventTitle, String venueName, List<ScheduledSession> sessions) {}

    /** @param endsAt {@code null} khi ban tổ chức không khai giờ kết thúc */
    public record ScheduledSession(UUID eventSessionId, Instant startsAt, Instant endsAt) {}

    public record AdminTicketType(
            UUID id, UUID venueZoneId, String zoneCode, String zoneName, String name, long priceVnd, int capacity) {}

    /**
     * @param stage {@code null} nghĩa là địa điểm chưa khai sân khấu và dùng sân khấu mặc định.
     *     Cố ý giữ {@code null} thay vì giải sẵn: đây là DTO của màn hình <b>sửa</b>, và nó phải
     *     phân biệt được "chưa khai" với "khai đúng bằng mặc định" — gửi lại bản đã giải sẵn qua
     *     {@code PUT} sẽ biến mọi địa điểm thành đã-khai sau một lần lưu. Bản đã giải nằm ở
     *     {@code GET /venues/{id}/floor-plan}, nơi không ai gửi ngược lại.
     */
    public record AdminVenue(
            UUID id, String name, String city, String address, int capacity, AdminStage stage, List<AdminZone> zones) {}

    public record AdminStage(String shape, double x, double y, double width, double height) {

        /** {@code null} đi thẳng qua: màn hình sửa phải phân biệt "chưa khai" với "khai bằng mặc định". */
        public static AdminStage of(StageArea stage) {
            return stage == null
                    ? null
                    : new AdminStage(
                            stage.shape().name(), stage.x(), stage.y(), stage.width(), stage.effectiveHeight());
        }
    }

    /** @param layout {@code null} nghĩa là khu chưa đặt vị trí và bố cục tự động xếp nó */
    public record AdminZone(
            UUID id,
            String zoneCode,
            String name,
            String kind,
            Integer rowCount,
            Integer seatsPerRow,
            Integer capacity,
            int seatCount,
            AdminZoneLayout layout) {}

    /**
     * @param rotationDeg chỉ có nghĩa với {@code GRID}; ba trường sau chỉ có nghĩa với {@code ARC}.
     *     Trường không dùng được trả {@code null} chứ không trả 0 — 0 là một bán kính hợp lệ về mặt
     *     kiểu, và màn hình sửa sẽ hiện nó ra như một giá trị đã khai.
     */
    public record AdminZoneLayout(
            String shape,
            double originX,
            double originY,
            Double rotationDeg,
            Double innerRadius,
            Double startAngleDeg,
            Double endAngleDeg) {

        public static AdminZoneLayout of(ZoneLayout layout) {
            if (layout == null) {
                return null;
            }
            // Cột nào có nghĩa là tuỳ hình, và TABLE dùng CẢ bán kính lẫn góc xoay — nên không
            // còn là câu hỏi "có phải ARC không" như khi mới có hai hình.
            boolean arc = layout.shape() == LayoutShape.ARC;
            boolean turns = layout.shape() != LayoutShape.ARC;
            boolean round = layout.shape() != LayoutShape.GRID;
            return new AdminZoneLayout(
                    layout.shape().name(),
                    layout.originX(),
                    layout.originY(),
                    turns ? layout.rotationDeg() : null,
                    round ? layout.innerRadius() : null,
                    arc ? layout.startAngleDeg() : null,
                    arc ? layout.endAngleDeg() : null);
        }
    }
}
