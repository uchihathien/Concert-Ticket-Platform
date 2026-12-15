// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.inventory.infrastructure.persistence;

import com.nexaticket.inventory.domain.port.SessionSalesGate;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * {@link SessionSalesGate} trên bảng {@code session_sales_gate}.
 *
 * <p>Phía ĐỌC của cửa này nằm ở {@link JdbcSessionInventoryRepository#findBySessionId}: nó gộp mốc
 * dừng vào giờ đóng bán mà đường giữ chỗ vốn đã kiểm, nên không có cửa thứ hai nào để ai đó quên
 * gọi.
 */
@Repository
public class JdbcSessionSalesGate implements SessionSalesGate {

    private final JdbcTemplate jdbc;

    public JdbcSessionSalesGate(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Chỉ tiến, không lùi: một lệnh dừng giao lại — hoặc một lệnh CŨ HƠN tới muộn — không được kéo
     * mốc dừng về quá khứ. Kéo về là một mốc publish nằm giữa hai lệnh sẽ mở lại suất đã huỷ.
     *
     * <p>Lý do đi theo mốc: nó là lý do của lệnh dừng mới nhất, không phải của lệnh tới sau cùng.
     */
    @Override
    public void halt(UUID eventSessionId, Instant haltedAt, String reason) {
        jdbc.update(
                """
                INSERT INTO session_sales_gate (event_session_id, halted_at, halt_reason)
                VALUES (?, ?, ?)
                ON CONFLICT (event_session_id) DO UPDATE SET
                    halt_reason = CASE
                        WHEN session_sales_gate.halted_at IS NULL
                          OR EXCLUDED.halted_at >= session_sales_gate.halted_at
                        THEN EXCLUDED.halt_reason
                        ELSE session_sales_gate.halt_reason
                    END,
                    halted_at   = GREATEST(session_sales_gate.halted_at, EXCLUDED.halted_at),
                    updated_at  = now()
                """,
                eventSessionId,
                Timestamp.from(haltedAt),
                reason);
    }

    /** Cùng quy tắc chỉ-tiến: đồng bộ lại (resync) mang mốc publish cũ và không được đè mốc mới. */
    @Override
    public void resume(UUID eventSessionId, Instant publishedAt) {
        jdbc.update(
                """
                INSERT INTO session_sales_gate (event_session_id, published_at)
                VALUES (?, ?)
                ON CONFLICT (event_session_id) DO UPDATE SET
                    published_at = GREATEST(session_sales_gate.published_at, EXCLUDED.published_at),
                    updated_at   = now()
                """,
                eventSessionId,
                Timestamp.from(publishedAt));
    }
}
