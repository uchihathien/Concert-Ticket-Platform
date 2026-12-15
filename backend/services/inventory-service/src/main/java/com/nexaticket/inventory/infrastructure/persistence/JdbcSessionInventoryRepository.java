// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.inventory.infrastructure.persistence;

import com.nexaticket.inventory.domain.model.PurchaseLimits;
import com.nexaticket.inventory.domain.model.SessionInventory;
import com.nexaticket.inventory.domain.port.SessionInventoryRepository;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcSessionInventoryRepository implements SessionInventoryRepository {

    private final JdbcTemplate jdbc;

    public JdbcSessionInventoryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Giờ đóng bán trả về là giờ đóng bán <b>hiệu lực</b>: giờ ban tổ chức đã lên lịch, hoặc mốc
     * Catalog rút/huỷ sự kiện nếu mốc đó tới sớm hơn và chưa bị một lần publish mới hơn vượt qua.
     *
     * <p>Gộp ở đây — thay vì thêm một cờ "đang dừng" để từng nơi tự kiểm — vì mọi đường nhận người
     * mua mới đều đã đi qua {@link SessionInventory#isSalesOpenAt}. Một cờ riêng là một chỗ để
     * đường giữ chỗ tiếp theo quên kiểm.
     *
     * <p>Mốc dừng theo đồng hồ của Catalog, còn cửa giữ chỗ so với đồng hồ của service này: lệch
     * đồng hồ giữa hai bên là khoảng suất còn mở thêm sau lệnh dừng. Trong khoảng đó chốt báo giá
     * bên Catalog vẫn từ chối đơn mới, nên không vé nào được bán.
     */
    @Override
    public Optional<SessionInventory> findBySessionId(UUID eventSessionId) {
        List<SessionInventory> found = jdbc.query(
                """
                SELECT si.id, si.event_session_id, si.event_id, si.organization_id,
                       si.sales_open_at,
                       CASE WHEN g.halted_at IS NOT NULL
                                 AND (g.published_at IS NULL OR g.halted_at >= g.published_at)
                            THEN LEAST(si.sales_close_at, g.halted_at)
                            ELSE si.sales_close_at
                       END AS sales_close_at,
                       si.max_seated_per_hold, si.max_standing_per_hold,
                       si.max_units_per_hold, si.max_tickets_per_customer,
                       si.hold_ttl_seconds
                  FROM session_inventory si
                  LEFT JOIN session_sales_gate g ON g.event_session_id = si.event_session_id
                 WHERE si.event_session_id = ?
                """,
                (rs, i) -> new SessionInventory(
                        rs.getObject("id", UUID.class),
                        rs.getObject("event_session_id", UUID.class),
                        rs.getObject("event_id", UUID.class),
                        rs.getObject("organization_id", UUID.class),
                        rs.getTimestamp("sales_open_at").toInstant(),
                        rs.getTimestamp("sales_close_at").toInstant(),
                        new PurchaseLimits(
                                rs.getInt("max_seated_per_hold"),
                                rs.getInt("max_standing_per_hold"),
                                rs.getInt("max_units_per_hold"),
                                rs.getInt("max_tickets_per_customer")),
                        Duration.ofSeconds(rs.getInt("hold_ttl_seconds"))),
                eventSessionId);
        return found.stream().findFirst();
    }

    @Override
    public long currentAvailabilityVersion(UUID eventSessionId) {
        Long version = jdbc
                .query(
                        "SELECT availability_version FROM session_inventory WHERE event_session_id = ?",
                        (rs, i) -> rs.getLong("availability_version"),
                        eventSessionId)
                .stream()
                .findFirst()
                .orElse(null);
        return version == null ? 0L : version;
    }

    /**
     * Tăng version của suất VÀ gán version đó cho mọi chỗ đã đổi trong giao dịch này ({@code status_version IS
     * NULL}, do các UPDATE của {@link JdbcSeatRepository} đặt) — một câu lệnh, một vòng mạng.
     *
     * <p>Hàng {@code session_inventory} bị khoá tới COMMIT, nên version tăng đúng theo thứ tự commit: người đọc thấy
     * version V thì mọi thay đổi commit sau sẽ mang version lớn hơn V. Đó là điều làm cho
     * {@code GET …/seats/changes?since=V} không bỏ sót gì (V0105). CTE con thấy được các chỗ NULL do chính giao
     * dịch này đặt ở câu trước; chỗ NULL chưa commit của giao dịch khác thì không thấy, và không phải chờ khoá.
     */
    static final String BUMP_VERSION_SQL =
            """
            WITH bumped AS (
                UPDATE session_inventory
                   SET availability_version = nextval('availability_version_seq')
                 WHERE event_session_id = ?
                RETURNING availability_version
            ), stamped AS (
                UPDATE session_seats
                   SET status_version = (SELECT availability_version FROM bumped)
                 WHERE event_session_id = ? AND status_version IS NULL
                   AND EXISTS (SELECT 1 FROM bumped)
            )
            SELECT availability_version FROM bumped
            """;

    @Override
    public long bumpAvailabilityVersion(UUID eventSessionId) {
        Long version = jdbc
                .query(BUMP_VERSION_SQL, (rs, i) -> rs.getLong("availability_version"), eventSessionId, eventSessionId)
                .stream()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Không có tồn kho cho suất " + eventSessionId));
        return version;
    }
}
