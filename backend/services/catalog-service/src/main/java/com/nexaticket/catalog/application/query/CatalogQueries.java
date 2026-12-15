// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog.application.query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Đường đọc chạy thẳng bằng SQL.
 *
 * <p>Tách khỏi repository của domain có chủ đích: repository dựng lại aggregate để <b>ghi</b> và
 * phải đọc đủ mọi thứ để giữ bất biến; đường đọc chỉ lấy đúng cột màn hình cần và được join thoải
 * mái. Bắt trang danh sách công khai đi qua {@code EventRepository} sẽ dựng cả cây suất diễn và
 * hạng vé cho hai mươi sự kiện chỉ để hiển thị tiêu đề với giá thấp nhất.
 *
 * <p>Interface ở tầng application, cài đặt ở infrastructure — vẫn là cổng và adapter, chỉ là cổng
 * của đường đọc.
 *
 * <p>Màn hình chi tiết của khu vực quản trị <b>không</b> ở đây mà ở {@link AdminCatalogQuery}: nó
 * cần cả danh sách vướng mắc trước khi publish, thứ chỉ domain trả lời được.
 */
public interface CatalogQueries {

    /**
     * Bộ lọc của trang danh sách công khai.
     *
     * <p>Gom thành một record thay vì bảy tham số rời: {@code publishedEvents} và
     * {@code countPublishedEvents} <b>phải</b> lọc giống hệt nhau, và cách chắc chắn nhất để chúng
     * không lệch là hai hàm nhận đúng cùng một đối tượng. Bảy tham số rời thì một lần thêm điều
     * kiện sẽ được truyền vào một hàm mà quên hàm kia, và triệu chứng là tổng số trang không khớp
     * với số dòng thật — một lỗi chỉ lộ ra ở trang cuối.
     *
     * <p><b>Lọc trên giá trị dẫn xuất, không trên bảng gốc.</b> {@code from}/{@code to} so với
     * <i>suất kế tiếp</i> của sự kiện và {@code minPriceVnd}/{@code maxPriceVnd} so với <i>giá thấp
     * nhất</i> — đúng hai con số hiện trên thẻ sự kiện. Lọc theo "có suất bất kỳ trong khoảng" sẽ
     * trả về một sự kiện mà thẻ của nó hiện một ngày nằm ngoài khoảng vừa lọc, và người dùng đọc
     * đó là lỗi.
     *
     * @param query từ khoá tìm trong tiêu đề; null hoặc rỗng thì bỏ qua
     * @param city lọc theo thành phố của địa điểm; null thì bỏ qua
     * @param category lọc theo phân loại; null thì bỏ qua
     * @param from mốc sớm nhất của suất kế tiếp, lấy cả mốc này
     * @param to mốc muộn nhất, <b>không</b> lấy mốc này — khoảng nửa mở {@code [from, to)} để hai
     *     lựa chọn liền nhau ("tháng này", "tháng sau") không cùng nhận một sự kiện
     * @param maxPriceVnd cũng không lấy mốc trên, cùng lý do: "dưới 500k" và "500k–1tr" phải rời nhau
     */
    record EventFilter(
            String query, String city, String category, Instant from, Instant to, Long minPriceVnd, Long maxPriceVnd) {

        /** Không lọc gì — trang danh sách mặc định. */
        public static EventFilter none() {
            return new EventFilter(null, null, null, null, null, null, null);
        }
    }

    /** Sự kiện đang bán, cho trang công khai. */
    List<CatalogViews.EventCard> publishedEvents(EventFilter filter, int limit, int offset);

    int countPublishedEvents(EventFilter filter);

    /**
     * Thẻ sự kiện cho một danh sách id, giữ nguyên thứ tự được truyền vào.
     *
     * <p>Thứ tự là cả nội dung của lời gọi này — nó đến từ bảng xếp hạng bán chạy. Trả về theo thứ
     * tự khác nghĩa là trang chủ hiện "đang hot" mà xếp sai.
     *
     * <p>Sự kiện đã gỡ khỏi trang công khai thì biến mất khỏi kết quả chứ không để lại chỗ trống:
     * bảng xếp hạng đến từ một service khác và có thể nhắc tới sự kiện vừa bị rút.
     */
    List<CatalogViews.EventCard> publishedEventsByIds(List<UUID> eventIds);

    Optional<CatalogViews.EventDetail> publishedEventBySlug(String slug);

    /** Thành phố đang có sự kiện bán — dựng bộ lọc từ dữ liệu thật thay vì hard-code. */
    List<String> citiesWithPublishedEvents();

    /** Bảng sự kiện của khu vực quản trị, gồm cả bản nháp. */
    List<CatalogViews.AdminEventRow> organizationEvents(UUID organizationId);

    /** Suất của sự kiện đã xuất bản mà nhân viên có thể chọn để soát vé. */
    List<CatalogViews.CheckinSession> checkinSessions(UUID organizationId);

    /**
     * Giờ diễn của một suất, <b>bất kể</b> trạng thái sự kiện.
     *
     * <p>Người hỏi là máy soát vé: vé đã bán thì vẫn phải soát được, kể cả khi ban tổ chức đã rút
     * sự kiện khỏi trang bán.
     */
    Optional<CatalogViews.SessionInfo> sessionInfo(UUID eventSessionId);

    /** Lịch diễn của nhiều sự kiện một lần. Sự kiện không tồn tại thì không có trong kết quả. */
    List<CatalogViews.EventSchedule> eventSchedules(java.util.Collection<UUID> eventIds);

    /**
     * Mọi suất của những sự kiện này, <b>bất kể</b> trạng thái — cùng lý do với {@link #sessionInfo}.
     *
     * <p>Người hỏi là ticketing-service: nó cần giờ kết thúc của suất cuối để biết tài khoản nhân
     * viên soát vé hết hạn lúc nào, và giờ của từng suất để dựng ca trực.
     */
    List<CatalogViews.SessionInfo> sessionsOfEvents(java.util.Collection<UUID> eventIds);

    /**
     * Suất diễn này có thật không.
     *
     * <p>Cố ý KHÔNG đòi sự kiện phải đang ở trạng thái PUBLISHED. Đường gọi duy nhất là báo giá lúc
     * tạo đơn, và lúc đó khách đã giữ được chỗ — nghĩa là suất đã từng lên bán. Ban tổ chức rút sự
     * kiện xuống giữa chừng không được làm hỏng những lần checkout đang dở: chặn bán thêm là việc
     * của Inventory qua cửa sổ bán, không phải của bước báo giá.
     */
    /**
     * Hai tấm ảnh sơ đồ liên quan tới một sự kiện, cho màn hình quản trị.
     *
     * <p>Trang công khai chỉ nhận <b>một</b> địa chỉ đã giải sẵn ({@code EventDetail}). Màn hình
     * quản trị thì cần cả hai: ban tổ chức phải thấy được mình đang dùng ảnh riêng hay đang mượn
     * ảnh của địa điểm, nếu không thì nút "gỡ ảnh" trông như không có tác dụng — gỡ ảnh riêng
     * xong, ảnh địa điểm hiện lên thế chỗ.
     *
     * @return rỗng khi sự kiện không tồn tại hoặc không thuộc tổ chức này
     */
    Optional<CatalogViews.SeatMapImages> seatMapImages(UUID organizationId, UUID eventId);

    boolean sessionExists(UUID eventSessionId);

    /**
     * Suất này có đang được bán không — tức sự kiện của nó đang {@code PUBLISHED}.
     *
     * <p>Khác {@link #sessionExists}: một suất của sự kiện đã rút xuống hay đã huỷ vẫn tồn tại (vé
     * đã bán vẫn phải soát được), nhưng không được nhận thêm đơn mới.
     */
    boolean sessionOnSale(UUID eventSessionId);
}
