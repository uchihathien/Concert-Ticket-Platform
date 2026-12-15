// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.inventory.infrastructure.persistence;

import com.nexaticket.inventory.domain.port.SessionMaterializer;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Dựng {@code session_inventory} và {@code session_seats}.
 *
 * <p><b>Materialize lại một suất đã có tồn kho là KHÔNG được phép</b> và bị bỏ qua lặng lẽ. Lý do
 * không phải kỹ thuật: nếu suất đã bán vé, dựng lại danh sách chỗ sẽ xoá hoặc dịch chuyển những
 * chỗ mà khách đang giữ và đã trả tiền. Sửa một suất đang bán là một nghiệp vụ riêng, phức tạp
 * hơn nhiều so với "chạy lại materialize", và nó phải được thiết kế tường minh chứ không rơi ra
 * như tác dụng phụ của một message trùng.
 */
@Repository
public class JdbcSessionMaterializer implements SessionMaterializer {

    private static final Logger log = LoggerFactory.getLogger(JdbcSessionMaterializer.class);

    private final JdbcTemplate jdbc;

    public JdbcSessionMaterializer(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Dựng tồn kho cho một suất, và <b>đồng bộ lại cấu hình</b> nếu suất đã có.
     *
     * <p>Bản trước dùng {@code ON CONFLICT DO NOTHING} cho cả dòng suất, nên cửa bán và các trần
     * mua vé chỉ được ghi đúng MỘT LẦN — lúc publish đầu tiên. Ban tổ chức sửa giờ mở bán rồi
     * publish lại thì Catalog đổi, màn hình quản trị nói đã đổi, còn Inventory — chỗ thật sự chặn
     * khách — vẫn giữ giá trị cũ vĩnh viễn. Không có lỗi nào hiện ra ở đâu cả.
     *
     * <p>{@code RETURNING (xmax = 0)} phân biệt INSERT với UPDATE, và phân biệt đó là BẮT BUỘC:
     * người gọi dùng kết quả {@code > 0} để biết "suất vừa dựng xong" rồi mới chạy bộ dữ liệu mẫu.
     * Trả 1 cho một lần UPDATE sẽ khiến bộ dữ liệu mẫu bán thêm một mớ ghế ngẫu nhiên vào một suất
     * có thể đã bán vé thật.
     */
    @Override
    public int materialize(SessionManifest manifest) {
        Boolean inserted = jdbc.queryForObject(
                """
                INSERT INTO session_inventory (
                    id, event_session_id, event_id, organization_id, sales_open_at, sales_close_at,
                    max_seated_per_hold, max_standing_per_hold, max_units_per_hold,
                    max_tickets_per_customer, materialized_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (event_session_id) DO UPDATE SET
                    sales_open_at            = EXCLUDED.sales_open_at,
                    sales_close_at           = EXCLUDED.sales_close_at,
                    max_seated_per_hold      = EXCLUDED.max_seated_per_hold,
                    max_standing_per_hold    = EXCLUDED.max_standing_per_hold,
                    max_units_per_hold       = EXCLUDED.max_units_per_hold,
                    max_tickets_per_customer = EXCLUDED.max_tickets_per_customer,
                    materialized_at          = EXCLUDED.materialized_at
                RETURNING (xmax = 0)
                """,
                Boolean.class,
                UUID.randomUUID(),
                manifest.eventSessionId(),
                manifest.eventId(),
                manifest.organizationId(),
                Timestamp.from(manifest.salesOpenAt()),
                Timestamp.from(manifest.salesCloseAt()),
                manifest.maxSeatedPerHold(),
                manifest.maxStandingPerHold(),
                manifest.maxUnitsPerHold(),
                manifest.maxTicketsPerCustomer(),
                Timestamp.from(Instant.now()));

        if (!Boolean.TRUE.equals(inserted)) {
            int moved = syncSeatPositions(manifest);
            int repriced = syncUnsoldPrices(manifest);
            if (moved + repriced > 0) {
                // Chỗ đổi giá/toạ độ đã được đặt status_version = NULL; tăng version để client đang mở sơ đồ thấy
                // giá mới — qua ETag của GET /seats lẫn qua GET /seats/changes. Không tăng thì client giữ ETag cũ
                // nhận 304 và tiếp tục thấy giá cũ tới lần giữ chỗ kế tiếp của suất.
                jdbc.queryForObject(
                        JdbcSessionInventoryRepository.BUMP_VERSION_SQL,
                        Long.class,
                        manifest.eventSessionId(),
                        manifest.eventSessionId());
            }
            log.info(
                    "Suất {} đã có tồn kho: đã đồng bộ lại cửa bán, trần mua vé, toạ độ {} chỗ và giá {} chỗ chưa bán, "
                            + "không dựng lại chỗ",
                    manifest.eventSessionId(),
                    moved,
                    repriced);
            return 0;
        }

        List<Object[]> rows = new ArrayList<>();
        for (SeatLine seat : manifest.seats()) {
            rows.add(new Object[] {
                UUID.randomUUID(),
                manifest.eventSessionId(),
                seat.seatCode(),
                seat.zoneCode(),
                "SEATED",
                seat.sectionLabel(),
                seat.rowLabel(),
                seat.seatLabel(),
                seat.posX(),
                seat.posY(),
                seat.ticketTypeId(),
                seat.ticketTypeName(),
                seat.priceVnd(),
                // Chỗ bị chặn vẫn có mặt trong tồn kho để sơ đồ hiện đúng hình dạng khán phòng,
                // nhưng ở trạng thái BLOCKED nên không lọt vào đường giữ chỗ.
                seat.blocked() ? "BLOCKED" : "AVAILABLE"
            });
        }
        for (StandingBlock block : manifest.standingBlocks()) {
            rows.addAll(expandStanding(manifest.eventSessionId(), block));
        }

        jdbc.batchUpdate(
                """
                INSERT INTO session_seats (
                    id, event_session_id, seat_code, zone_code, admission_type,
                    section_label, row_label, seat_label, pos_x, pos_y,
                    ticket_type_id, ticket_type_name, price_vnd, status)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                rows);

        log.info("Đã dựng {} đơn vị tồn kho cho suất {}", rows.size(), manifest.eventSessionId());
        return rows.size();
    }

    /**
     * Cập nhật <b>toạ độ</b> chỗ ngồi của một suất đã dựng.
     *
     * <h2>Vì sao cần, và vì sao chỉ toạ độ</h2>
     *
     * <p>Toạ độ được chốt lúc publish lần đầu và không có đường nào sửa. Những suất publish trước
     * khi Catalog biết tính hình học đã chốt <b>chỉ số hàng/cột</b> thay vì toạ độ mét trên mặt
     * bằng — trên dữ liệu thật của hệ thống này là 52 trên 63 suất. Sơ đồ của chúng vẽ ra ghế của
     * mọi khu chồng lên nhau, nên giao diện phải phát hiện rồi từ chối vẽ
     * ({@code seatPositionsFitFloorPlan}). Đây là đường chữa: publish lại thì toạ độ đúng theo.
     *
     * <p>Chỉ toạ độ, cố ý. Trạng thái, người đang giữ KHÔNG đụng tới (ghi đè trạng thái xoá sạch mọi lần
     * giữ chỗ đang chạy), và giá của chỗ đã bán / đang giữ cũng không — giá của chỗ CHƯA bán được đồng bộ
     * riêng ở {@link #syncUnsoldPrices}. Toạ độ thì an toàn — nó chỉ quyết định chỗ ấy được vẽ ở
     * đâu, và thứ tự cấp phát "gần sân khấu trước".
     *
     * @return số chỗ thật sự đổi vị trí; 0 là trường hợp thường, nghĩa là toạ độ đã đúng sẵn
     */
    private int syncSeatPositions(SessionManifest manifest) {
        List<Object[]> rows = new ArrayList<>();
        for (SeatLine seat : manifest.seats()) {
            rows.add(new Object[] {seat.posX(), seat.posY(), manifest.eventSessionId(), seat.seatCode()});
        }
        if (rows.isEmpty()) {
            return 0;
        }

        // `IS DISTINCT FROM` chứ không `<>`: pos_x cũ có thể NULL, và `NULL <> 1` cho ra NULL —
        // tức là không hàng nào khớp, và câu lệnh âm thầm không làm gì.
        int[] affected = jdbc.batchUpdate(
                """
                UPDATE session_seats SET pos_x = ?, pos_y = ?, status_version = NULL
                 WHERE event_session_id = ? AND seat_code = ?
                   AND (pos_x IS DISTINCT FROM ? OR pos_y IS DISTINCT FROM ?)
                """,
                rows.stream()
                        .map(row -> new Object[] {row[0], row[1], row[2], row[3], row[0], row[1]})
                        .toList());

        return java.util.Arrays.stream(affected).map(n -> Math.max(n, 0)).sum();
    }

    /**
     * Đồng bộ <b>giá</b> cho những chỗ CHƯA có ai đụng tới ({@code AVAILABLE}, {@code BLOCKED}).
     *
     * <p>Sửa giá hạng vé chỉ được phép khi sự kiện đã rút xuống (EditableEvent), rồi publish lại. Trước đây
     * giá không được đồng bộ ở đường này, nên Catalog — thứ khách đọc trên trang sự kiện — nói một giá còn
     * Inventory — nguồn giá của đơn — giữ giá cũ: khách thấy 25.000đ và bị tính 2.500.000đ (đo được trên dữ
     * liệu demo). Sửa theo chiều ngược lại thì nền tảng bán dưới giá niêm yết.
     *
     * <p>Chỉ chỗ chưa bán, vì đó đúng là mối lo của bản trước: chỗ đã bán, đang giữ hay đã đặt mà bị đổi giá
     * thì khách đã thấy và đã chấp nhận giá cũ, và hoá đơn phải khớp với nó. Đơn lưu giá ở dòng đơn lúc
     * bán nên không bị ảnh hưởng.
     *
     * @return số chỗ thật sự đổi giá hoặc tên hạng vé
     */
    private int syncUnsoldPrices(SessionManifest manifest) {
        List<Object[]> rows = new ArrayList<>();
        for (SeatLine seat : manifest.seats()) {
            rows.add(new Object[] {
                seat.priceVnd(),
                seat.ticketTypeName(),
                manifest.eventSessionId(),
                seat.seatCode(),
                seat.priceVnd(),
                seat.ticketTypeName()
            });
        }
        int changed = 0;
        if (!rows.isEmpty()) {
            changed += java.util.Arrays.stream(jdbc.batchUpdate(
                            """
                            UPDATE session_seats SET price_vnd = ?, ticket_type_name = ?, status_version = NULL
                             WHERE event_session_id = ? AND seat_code = ?
                               AND status IN ('AVAILABLE', 'BLOCKED')
                               AND (price_vnd IS DISTINCT FROM ? OR ticket_type_name IS DISTINCT FROM ?)
                            """,
                            rows))
                    .map(n -> Math.max(n, 0))
                    .sum();
        }
        for (StandingBlock block : manifest.standingBlocks()) {
            changed += jdbc.update(
                    """
                    UPDATE session_seats SET price_vnd = ?, ticket_type_name = ?, status_version = NULL
                     WHERE event_session_id = ? AND zone_code = ? AND admission_type = 'STANDING'
                       AND status IN ('AVAILABLE', 'BLOCKED')
                       AND (price_vnd IS DISTINCT FROM ? OR ticket_type_name IS DISTINCT FROM ?)
                    """,
                    block.priceVnd(),
                    block.ticketTypeName(),
                    manifest.eventSessionId(),
                    block.zoneCode(),
                    block.priceVnd(),
                    block.ticketTypeName());
        }
        return changed;
    }

    /**
     * Sinh đơn vị ảo cho vé đứng (ADR-1012).
     *
     * <p>Mỗi người vào cửa cần một vé QR riêng để soát, nên vẫn phải có một đơn vị tồn kho cho mỗi
     * người — chỉ là danh tính đơn vị đó không có ý nghĩa với khách và không hiện trên sơ đồ.
     * Nhờ cách này, chốt chặn oversell là <b>y hệt</b> cho cả hai loại vé.
     */
    private static List<Object[]> expandStanding(UUID eventSessionId, StandingBlock block) {
        List<Object[]> rows = new ArrayList<>(block.quantity());
        for (int i = 1; i <= block.quantity(); i++) {
            rows.add(new Object[] {
                UUID.randomUUID(),
                eventSessionId,
                "%s-GA-%06d".formatted(block.zoneCode(), i),
                block.zoneCode(),
                "STANDING",
                null,
                null,
                null,
                null,
                null,
                block.ticketTypeId(),
                block.ticketTypeName(),
                block.priceVnd(),
                "AVAILABLE"
            });
        }
        return rows;
    }
}
