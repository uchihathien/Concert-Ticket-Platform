// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog.infrastructure.persistence;

import com.nexaticket.catalog.application.query.CatalogQueries;
import com.nexaticket.catalog.application.query.CatalogQueries.EventFilter;
import com.nexaticket.catalog.application.query.CatalogViews;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Đường đọc bằng SQL. */
@Repository
public class JdbcCatalogQueries implements CatalogQueries {

    /**
     * Ba cột khung bán của thẻ sự kiện ({@link CatalogViews.EventCard}). Khai TRƯỚC mọi câu dùng nó:
     * hằng số static được khởi tạo theo thứ tự viết.
     *
     * <p>Mốc đóng bán hiệu lực là {@code least(sales_close_at, starts_at)} — cùng quy tắc với giao
     * diện: suất đang diễn không nhận đặt vé mới. Suất không khai giờ kết thúc coi như kéo dài 6
     * giờ, khớp {@code GateWindow} của ticketing.
     */
    private static final String SALE_COLUMNS =
            """
                     (SELECT max(least(ss.sales_close_at, ss.starts_at)) FROM event_sessions ss
                       WHERE ss.event_id = e.id AND ss.sales_open_at <= now()
                         AND now() < least(ss.sales_close_at, ss.starts_at))          AS sales_open_until,
                     (SELECT min(ss.sales_open_at) FROM event_sessions ss
                       WHERE ss.event_id = e.id AND ss.sales_open_at > now()
                         AND ss.sales_open_at < least(ss.sales_close_at, ss.starts_at)) AS next_sales_open_at,
                     (SELECT max(coalesce(ss.ends_at, ss.starts_at + interval '6 hours')) FROM event_sessions ss
                       WHERE ss.event_id = e.id AND ss.starts_at <= now()
                         AND now() < coalesce(ss.ends_at, ss.starts_at + interval '6 hours')) AS live_until
            """;

    private final JdbcTemplate jdbc;

    public JdbcCatalogQueries(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean sessionExists(UUID eventSessionId) {
        Integer count =
                jdbc.queryForObject("SELECT count(*) FROM event_sessions WHERE id = ?", Integer.class, eventSessionId);
        return count != null && count > 0;
    }

    @Override
    public boolean sessionOnSale(UUID eventSessionId) {
        Integer count = jdbc.queryForObject(
                """
                SELECT count(*)
                  FROM event_sessions s
                  JOIN events e ON e.id = s.event_id
                 WHERE s.id = ? AND e.status = 'PUBLISHED'
                """,
                Integer.class,
                eventSessionId);
        return count != null && count > 0;
    }

    @Override
    public Optional<CatalogViews.SessionInfo> sessionInfo(UUID eventSessionId) {
        return jdbc
                .query(
                        """
                        SELECT s.id AS event_session_id, e.id AS event_id, e.title AS event_title,
                               s.starts_at, s.ends_at
                          FROM event_sessions s
                          JOIN events e ON e.id = s.event_id
                         WHERE s.id = ?
                        """,
                        (rs, i) -> new CatalogViews.SessionInfo(
                                rs.getObject("event_session_id", UUID.class),
                                rs.getObject("event_id", UUID.class),
                                rs.getString("event_title"),
                                instant(rs, "starts_at"),
                                instant(rs, "ends_at")),
                        eventSessionId)
                .stream()
                .findFirst();
    }

    /**
     * Một câu cho cả lô: LEFT JOIN để sự kiện chưa có suất nào vẫn có mặt (với danh sách suất rỗng)
     * — ban tổ chức gán nhân viên trước rồi mới thêm suất là chuyện bình thường.
     */
    @Override
    public List<CatalogViews.EventSchedule> eventSchedules(java.util.Collection<UUID> eventIds) {
        if (eventIds.isEmpty()) {
            return List.of();
        }
        Map<UUID, CatalogViews.EventSchedule> byEvent = new java.util.LinkedHashMap<>();
        jdbc.query(
                """
                SELECT e.id AS event_id, e.organization_id, e.title AS event_title, v.name AS venue_name,
                       s.id AS event_session_id, s.starts_at, s.ends_at
                  FROM events e
                  JOIN venues v ON v.id = e.venue_id
                  LEFT JOIN event_sessions s ON s.event_id = e.id
                 WHERE e.id = ANY (?)
                 ORDER BY e.id, s.starts_at, s.id
                """,
                rs -> {
                    UUID eventId = rs.getObject("event_id", UUID.class);
                    UUID organizationId = rs.getObject("organization_id", UUID.class);
                    String title = rs.getString("event_title");
                    String venue = rs.getString("venue_name");
                    CatalogViews.EventSchedule schedule = byEvent.computeIfAbsent(
                            eventId,
                            id -> new CatalogViews.EventSchedule(
                                    id, organizationId, title, venue, new java.util.ArrayList<>()));
                    UUID sessionId = rs.getObject("event_session_id", UUID.class);
                    if (sessionId != null) {
                        schedule.sessions()
                                .add(new CatalogViews.ScheduledSession(
                                        sessionId, instant(rs, "starts_at"), instant(rs, "ends_at")));
                    }
                },
                (Object) eventIds.toArray(UUID[]::new));
        return byEvent.values().stream()
                .map(schedule -> new CatalogViews.EventSchedule(
                        schedule.eventId(),
                        schedule.organizationId(),
                        schedule.eventTitle(),
                        schedule.venueName(),
                        List.copyOf(schedule.sessions())))
                .toList();
    }

    @Override
    public List<CatalogViews.SessionInfo> sessionsOfEvents(java.util.Collection<UUID> eventIds) {
        if (eventIds.isEmpty()) {
            return List.of();
        }
        return jdbc.query(
                """
                SELECT s.id AS event_session_id, e.id AS event_id, e.title AS event_title,
                       s.starts_at, s.ends_at
                  FROM event_sessions s
                  JOIN events e ON e.id = s.event_id
                 WHERE e.id = ANY (?)
                 ORDER BY s.starts_at, s.id
                """,
                (rs, i) -> new CatalogViews.SessionInfo(
                        rs.getObject("event_session_id", UUID.class),
                        rs.getObject("event_id", UUID.class),
                        rs.getString("event_title"),
                        instant(rs, "starts_at"),
                        instant(rs, "ends_at")),
                (Object) eventIds.toArray(UUID[]::new));
    }

    @Override
    public List<CatalogViews.CheckinSession> checkinSessions(UUID organizationId) {
        return jdbc.query(
                """
                SELECT s.id AS event_session_id, e.id AS event_id, e.title AS event_title,
                       v.name AS venue_name, s.starts_at, s.ends_at
                  FROM events e
                  JOIN venues v ON v.id = e.venue_id
                  JOIN event_sessions s ON s.event_id = e.id
                                                                 WHERE e.organization_id = ? AND e.status IN ('PUBLISHED', 'UNPUBLISHED')
                                                                         AND (s.ends_at IS NULL OR s.ends_at >= now())
                 ORDER BY s.starts_at, e.title, s.id
                """,
                (rs, i) -> new CatalogViews.CheckinSession(
                        rs.getObject("event_session_id", UUID.class),
                        rs.getObject("event_id", UUID.class),
                        rs.getString("event_title"),
                        rs.getString("venue_name"),
                        instant(rs, "starts_at"),
                        instant(rs, "ends_at")),
                organizationId);
    }

    /**
     * Danh sách sự kiện đang bán.
     *
     * <p>Giá thấp nhất và suất kế tiếp tính bằng subquery tương quan chứ không bằng join rồi
     * GROUP BY: chúng lọc theo những điều kiện khác nhau (suất kế tiếp phải còn ở tương lai, giá
     * thấp nhất thì không), nên gộp vào một phép gom nhóm sẽ ra sai một trong hai.
     *
     * <h3>Vì sao có CTE</h3>
     *
     * <p>Bộ lọc thời gian và giá so sánh với <b>giá trị dẫn xuất</b> — suất kế tiếp và giá thấp
     * nhất — mà hai thứ đó là subquery, không phải cột. SQL không cho tham chiếu bí danh của
     * SELECT trong chính mệnh đề WHERE của nó, nên hoặc viết lại cả subquery lần thứ hai trong
     * WHERE, hoặc tính một lần trong CTE rồi lọc bên ngoài. Cách đầu là hai bản sao của cùng một
     * phép tính, và bản sai sẽ là bản người dùng nhìn thấy.
     *
     * <p>Ba bộ lọc chữ nằm <b>trong</b> CTE chứ không ngoài: chúng cắt bớt số dòng trước khi hai
     * subquery kia phải chạy cho từng dòng còn lại.
     *
     * <p>Mọi bộ lọc đều theo kiểu "null thì bỏ qua", viết thẳng vào SQL bằng {@code ? IS NULL OR …}
     * thay vì nối chuỗi điều kiện. Nối chuỗi là chỗ mà một ngày nào đó có người nối vào giá trị của
     * người dùng.
     *
     * <p>{@code CAST(? AS text)} là BẮT BUỘC, không phải để cho đẹp. PostgreSQL suy kiểu tham số từ
     * ngữ cảnh, mà {@code ? IS NULL} không cho ngữ cảnh nào — server trả về
     * {@code could not determine data type of parameter}. Lỗi chỉ xuất hiện khi thật sự truyền
     * null, tức là đúng lúc người dùng KHÔNG lọc gì cả: trang danh sách mặc định.
     */
    @Override
    public List<CatalogViews.EventCard> publishedEvents(EventFilter filter, int limit, int offset) {
        return jdbc.query(
                CARDS_CTE + "SELECT * FROM cards" + DERIVED_FILTERS + " ORDER BY published_at DESC LIMIT ? OFFSET ?",
                (rs, i) -> card(rs),
                concat(filterParams(filter), new Object[] {limit, offset}));
    }

    /**
     * Thẻ sự kiện theo danh sách id, giữ nguyên thứ tự truyền vào.
     *
     * <p>{@code array_position} là thứ giữ thứ tự: không có nó thì PostgreSQL trả về theo thứ tự
     * nào nó thấy tiện, và danh sách "đang hot" xếp sai mà không ai thấy nó sai.
     *
     * <p>Không dùng lại {@link #CARDS_CTE}: CTE đó không chọn {@code e.id} (thẻ công khai khoá
     * theo slug) và nó mang theo ba bộ lọc mà đường này không cần. Chép phần dẫn xuất là chấp nhận
     * được ở đây vì hai câu trả lời hai câu hỏi khác nhau — gộp lại sẽ thành một CTE có năm tham
     * số mà mỗi nơi gọi chỉ dùng một nửa.
     */
    @Override
    public List<CatalogViews.EventCard> publishedEventsByIds(List<UUID> eventIds) {
        if (eventIds == null || eventIds.isEmpty()) {
            return List.of();
        }
        UUID[] ids = eventIds.toArray(UUID[]::new);
        return jdbc.query(
                """
                SELECT e.slug, e.title, e.summary, e.category, e.poster_url,
                       v.city, v.name AS venue_name,
                       (SELECT min(s.starts_at) FROM event_sessions s
                         WHERE s.event_id = e.id AND s.starts_at > now())        AS next_session_at,
                       (SELECT min(t.price_vnd) FROM ticket_types t
                          JOIN event_sessions s2 ON s2.id = t.event_session_id
                         WHERE s2.event_id = e.id)                               AS from_price_vnd,
                       (SELECT count(*) FROM event_sessions s3 WHERE s3.event_id = e.id) AS session_count,
                """
                        + SALE_COLUMNS
                        + """
                  FROM events e
                  JOIN venues v ON v.id = e.venue_id
                 WHERE e.status = 'PUBLISHED' AND e.id = ANY (?)
                 ORDER BY array_position(?, e.id)
                """,
                (rs, i) -> card(rs),
                ids,
                ids);
    }

    /**
     * Đếm đúng tập dòng mà {@link #publishedEvents} trả về.
     *
     * <p>Dùng chung {@link #CARDS_CTE}, {@link #DERIVED_FILTERS} và {@link #filterParams} với câu
     * lấy trang — không phải để gọn, mà vì hai câu lọc khác nhau nghĩa là tổng số trang không khớp
     * số dòng thật, và người dùng chỉ phát hiện điều đó ở trang cuối.
     *
     * <p>Đắt hơn bản cũ: hai subquery tương quan vẫn chạy cho mọi dòng khớp bộ lọc chữ, kể cả khi
     * không lọc theo thời gian hay giá. Chấp nhận được vì tập ấy là "sự kiện đang bán" — hàng chục
     * đến hàng trăm, không phải hàng triệu — và câu này đứng sau cache 2 phút của endpoint.
     */
    @Override
    public int countPublishedEvents(EventFilter filter) {
        Integer count = jdbc.queryForObject(
                CARDS_CTE + "SELECT count(*) FROM cards" + DERIVED_FILTERS, Integer.class, filterParams(filter));
        return count == null ? 0 : count;
    }

    /**
     * Thẻ sự kiện đã tính xong phần dẫn xuất, chưa lọc theo thời gian và giá.
     *
     * <p>{@code published_at} có mặt chỉ để {@code ORDER BY} bên ngoài dùng được — nó không lọt ra
     * {@code EventCard}.
     */
    private static final String CARDS_CTE =
            """
            WITH cards AS (
              SELECT e.slug, e.title, e.summary, e.category, e.poster_url, e.published_at,
                     v.city, v.name AS venue_name,
                     (SELECT min(s.starts_at) FROM event_sessions s
                       WHERE s.event_id = e.id AND s.starts_at > now())        AS next_session_at,
                     (SELECT min(t.price_vnd) FROM ticket_types t
                        JOIN event_sessions s2 ON s2.id = t.event_session_id
                       WHERE s2.event_id = e.id)                               AS from_price_vnd,
                     (SELECT count(*) FROM event_sessions s3 WHERE s3.event_id = e.id) AS session_count,
            """
                    + SALE_COLUMNS
                    + """
                FROM events e
                JOIN venues v ON v.id = e.venue_id
               WHERE e.status = 'PUBLISHED'
                 AND (CAST(? AS text) IS NULL
                      OR regexp_replace({TITLE_FOLD}, '\\s+', ' ', 'g')
                         LIKE '%' || CAST(? AS text) || '%')
                 AND (CAST(? AS text) IS NULL OR {CITY_KEY} = CAST(? AS text))
                 AND (CAST(? AS text) IS NULL OR e.category = CAST(? AS text))
            )
            """
                            .replace("{TITLE_FOLD}", VietnameseFold.sqlFold("e.title"))
                            .replace("{CITY_KEY}", CityKey.sql("v.city"));

    /**
     * Lọc theo suất kế tiếp và giá thấp nhất.
     *
     * <p>{@code IS NOT NULL} trong mỗi mệnh đề là bắt buộc chứ không thừa: sự kiện chưa có suất nào
     * ở tương lai có {@code next_session_at = NULL}, và trong SQL thì {@code NULL >= ?} cho ra NULL
     * chứ không phải false — WHERE loại nó y như false, nhưng người đọc sau không nên phải dựa vào
     * chi tiết ấy. Viết rõ cũng để nó khớp đúng luật cũ ở frontend: không biết ngày thì không thể
     * nói sự kiện diễn ra hôm nay.
     *
     * <p>Cả hai cận trên đều <b>không</b> lấy mốc ({@code <}): hai lựa chọn liền nhau phải rời
     * nhau, nếu không một sự kiện giá đúng 500.000đ sẽ hiện ở cả "dưới 500k" lẫn "500k–1tr".
     */
    private static final String DERIVED_FILTERS =
            """
             WHERE (CAST(? AS timestamptz) IS NULL
                    OR (next_session_at IS NOT NULL AND next_session_at >= CAST(? AS timestamptz)))
               AND (CAST(? AS timestamptz) IS NULL
                    OR (next_session_at IS NOT NULL AND next_session_at <  CAST(? AS timestamptz)))
               AND (CAST(? AS bigint) IS NULL
                    OR (from_price_vnd IS NOT NULL AND from_price_vnd >= CAST(? AS bigint)))
               AND (CAST(? AS bigint) IS NULL
                    OR (from_price_vnd IS NOT NULL AND from_price_vnd <  CAST(? AS bigint)))
            """;

    /**
     * Tham số của {@link #CARDS_CTE} + {@link #DERIVED_FILTERS}, đúng thứ tự, dựng ở <b>một</b> chỗ.
     *
     * <p>Mười bốn tham số vị trí là chỗ dễ sai nhất trong file này, và sai kiểu ấy không gây lỗi —
     * nó chỉ lặng lẽ lọc theo thành phố bằng giá trị của phân loại. Một hàm duy nhất dựng chúng là
     * cách để câu lấy trang và câu đếm không thể lệch nhau.
     */
    private static Object[] filterParams(EventFilter filter) {
        Timestamp from = filter.from() == null ? null : Timestamp.from(filter.from());
        Timestamp to = filter.to() == null ? null : Timestamp.from(filter.to());

        return new Object[] {
            // Bỏ dấu câu tìm cùng một cách với tiêu đề trong SQL: "trinh" khớp "Trịnh".
            VietnameseFold.fold(filter.query()),
            VietnameseFold.fold(filter.query()),
            // So theo khoá chứ không theo chữ: "TP. Hồ Chí Minh" và "Hồ Chí Minh" là một.
            CityKey.of(filter.city()),
            CityKey.of(filter.city()),
            blankToNull(filter.category()),
            blankToNull(filter.category()),
            from,
            from,
            to,
            to,
            filter.minPriceVnd(),
            filter.minPriceVnd(),
            filter.maxPriceVnd(),
            filter.maxPriceVnd()
        };
    }

    private static Object[] concat(Object[] head, Object[] tail) {
        Object[] all = Arrays.copyOf(head, head.length + tail.length);
        System.arraycopy(tail, 0, all, head.length, tail.length);
        return all;
    }

    /**
     * Chi tiết một sự kiện công khai.
     *
     * <p>{@code status = 'PUBLISHED'} nằm trong WHERE chứ không được kiểm ở tầng trên: đây là ranh
     * giới giữa "bản nháp của ban tổ chức" và "thứ cả internet đọc được". Để nó ở tầng trên là để
     * một lần refactor quên mất mà lộ toàn bộ sự kiện chưa công bố.
     */
    @Override
    public Optional<CatalogViews.EventDetail> publishedEventBySlug(String slug) {
        List<EventHeader> headers = jdbc.query(
                """
                SELECT e.id, e.slug, e.title, e.summary, e.description, e.category, e.poster_url,
                       v.city, v.name AS venue_name, v.address AS venue_address,
                       -- Ảnh riêng của sự kiện thắng ảnh chung của địa điểm. COALESCE ở đây chứ
                       -- không ở Java: hai cột này không bao giờ được đọc rời nhau bởi trang công
                       -- khai, nên trả cả hai lên là mở đường cho một chỗ nào đó quên thứ tự ưu tiên.
                       COALESCE(e.seat_map_image_url, v.seat_map_image_url) AS seat_map_image_url
                  FROM events e
                  JOIN venues v ON v.id = e.venue_id
                 WHERE e.status = 'PUBLISHED' AND e.slug = ?
                """,
                (rs, i) -> new EventHeader(
                        rs.getObject("id", UUID.class),
                        rs.getString("slug"),
                        rs.getString("title"),
                        rs.getString("summary"),
                        rs.getString("description"),
                        rs.getString("category"),
                        rs.getString("poster_url"),
                        rs.getString("city"),
                        rs.getString("venue_name"),
                        rs.getString("venue_address"),
                        rs.getString("seat_map_image_url")),
                slug);

        if (headers.isEmpty()) {
            return Optional.empty();
        }
        EventHeader header = headers.get(0);
        return Optional.of(new CatalogViews.EventDetail(
                header.slug(),
                header.title(),
                header.summary(),
                header.description(),
                header.category(),
                header.posterUrl(),
                header.city(),
                header.venueName(),
                header.venueAddress(),
                header.seatMapImageUrl(),
                sessionsOf(header.id())));
    }

    @Override
    public Optional<CatalogViews.SeatMapImages> seatMapImages(UUID organizationId, UUID eventId) {
        // organization_id nằm trong WHERE, không kiểm ở tầng trên: cùng lý do với mọi đường đọc
        // quản trị khác — lọc trong câu truy vấn biến IDOR thành "không tìm thấy".
        return jdbc
                .query(
                        """
                        SELECT e.seat_map_image_url AS event_image, v.seat_map_image_url AS venue_image
                          FROM events e
                          JOIN venues v ON v.id = e.venue_id
                         WHERE e.id = ? AND e.organization_id = ?
                        """,
                        (rs, i) -> new CatalogViews.SeatMapImages(
                                rs.getString("event_image"), rs.getString("venue_image")),
                        eventId,
                        organizationId)
                .stream()
                .findFirst();
    }

    @Override
    public List<String> citiesWithPublishedEvents() {
        // Mỗi thành phố một mục dù có nhiều cách viết; hiện cách viết ngắn nhất ("Hồ Chí Minh"
        // chứ không phải "TP. Hồ Chí Minh"). Lọc theo tên nào trong nhóm cũng ra cùng kết quả.
        return jdbc.queryForList(
                """
                SELECT name FROM (
                  SELECT (array_agg(btrim(v.city) ORDER BY length(btrim(v.city)), btrim(v.city)))[1] AS name
                    FROM events e
                    JOIN venues v ON v.id = e.venue_id
                   WHERE e.status = 'PUBLISHED'
                     AND btrim(coalesce(v.city, '')) <> ''
                   GROUP BY {CITY_KEY}
                ) c
                 ORDER BY name
                """
                        .replace("{CITY_KEY}", CityKey.sql("v.city")),
                String.class);
    }

    @Override
    public List<CatalogViews.AdminEventRow> organizationEvents(UUID organizationId) {
        return jdbc.query(
                """
                SELECT e.id, e.slug, e.title, e.category, e.status, e.published_at,
                       v.name AS venue_name,
                       (SELECT min(s.starts_at) FROM event_sessions s
                         WHERE s.event_id = e.id AND s.starts_at > now())        AS next_session_at,
                       (SELECT count(*) FROM event_sessions s2 WHERE s2.event_id = e.id) AS session_count,
                       (SELECT count(*) FROM ticket_types t
                          JOIN event_sessions s3 ON s3.id = t.event_session_id
                         WHERE s3.event_id = e.id)                               AS ticket_type_count,
                       (SELECT coalesce(sum(coalesce(z.capacity, z.row_count * z.seats_per_row)), 0)
                          FROM venue_zones z WHERE z.venue_id = v.id)            AS capacity
                  FROM events e
                  JOIN venues v ON v.id = e.venue_id
                 WHERE e.organization_id = ?
                 ORDER BY e.created_at DESC
                """,
                (rs, i) -> new CatalogViews.AdminEventRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("slug"),
                        rs.getString("title"),
                        rs.getString("category"),
                        rs.getString("status"),
                        instant(rs, "published_at"),
                        rs.getString("venue_name"),
                        instant(rs, "next_session_at"),
                        rs.getInt("session_count"),
                        rs.getInt("ticket_type_count"),
                        rs.getInt("capacity")),
                organizationId);
    }

    /** Suất diễn kèm hạng vé của một sự kiện công khai. */
    private List<CatalogViews.PublicSession> sessionsOf(UUID eventId) {
        Map<UUID, List<CatalogViews.PublicTier>> tiers = new LinkedHashMap<>();
        jdbc.query(
                """
                SELECT t.id, t.event_session_id, t.name, t.price_vnd,
                       z.zone_code, z.name AS zone_name,
                       coalesce(z.capacity, z.row_count * z.seats_per_row) AS capacity
                  FROM ticket_types t
                  JOIN event_sessions s ON s.id = t.event_session_id
                  JOIN venue_zones z    ON z.id = t.venue_zone_id
                 WHERE s.event_id = ?
                 ORDER BY t.sort_order, t.price_vnd
                """,
                rs -> {
                    UUID sessionId = rs.getObject("event_session_id", UUID.class);
                    tiers.computeIfAbsent(sessionId, key -> new ArrayList<>())
                            .add(new CatalogViews.PublicTier(
                                    rs.getObject("id", UUID.class),
                                    rs.getString("name"),
                                    rs.getLong("price_vnd"),
                                    rs.getString("zone_code"),
                                    rs.getString("zone_name"),
                                    rs.getInt("capacity")));
                },
                eventId);

        return jdbc.query(
                """
                SELECT id, starts_at, ends_at, sales_open_at, sales_close_at
                  FROM event_sessions
                 WHERE event_id = ?
                 ORDER BY starts_at
                """,
                (rs, i) -> {
                    UUID id = rs.getObject("id", UUID.class);
                    return new CatalogViews.PublicSession(
                            id,
                            instant(rs, "starts_at"),
                            instant(rs, "ends_at"),
                            instant(rs, "sales_open_at"),
                            instant(rs, "sales_close_at"),
                            tiers.getOrDefault(id, List.of()));
                },
                eventId);
    }

    private record EventHeader(
            UUID id,
            String slug,
            String title,
            String summary,
            String description,
            String category,
            String posterUrl,
            String city,
            String venueName,
            String venueAddress,
            String seatMapImageUrl) {}

    /** Chuỗi rỗng từ query string phải thành null, nếu không bộ lọc "để trống" sẽ lọc mất hết. */
    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static CatalogViews.EventCard card(ResultSet rs) throws SQLException {
        return new CatalogViews.EventCard(
                rs.getString("slug"),
                rs.getString("title"),
                rs.getString("summary"),
                rs.getString("category"),
                rs.getString("poster_url"),
                rs.getString("city"),
                rs.getString("venue_name"),
                instant(rs, "next_session_at"),
                nullableLong(rs, "from_price_vnd"),
                rs.getInt("session_count"),
                instant(rs, "sales_open_until"),
                instant(rs, "next_sales_open_at"),
                instant(rs, "live_until"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }
}
