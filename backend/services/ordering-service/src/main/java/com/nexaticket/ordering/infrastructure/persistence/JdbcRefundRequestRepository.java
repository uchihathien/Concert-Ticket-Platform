// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.infrastructure.persistence;

import com.nexaticket.ordering.domain.model.RefundRequest;
import com.nexaticket.ordering.domain.port.RefundRequestRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcRefundRequestRepository implements RefundRequestRepository {

    private static final String COLUMNS =
            """
            id, order_id, user_id, source, reason, status, admin_note, refund_amount_vnd, idempotency_key,
            decided_by, requested_at, decided_at
            """;

    private final JdbcTemplate jdbc;

    public JdbcRefundRequestRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(RefundRequest r) {
        try {
            jdbc.update(
                    """
                    INSERT INTO refund_requests (id, order_id, user_id, source, reason, status, refund_amount_vnd,
                                                 idempotency_key, requested_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    r.id(),
                    r.orderId(),
                    r.userId(),
                    r.source().name(),
                    r.reason(),
                    r.status().name(),
                    r.refundAmountVnd(),
                    r.idempotencyKey(),
                    Timestamp.from(r.requestedAt()));
        } catch (DuplicateKeyException e) {
            throw new DuplicateRefundException(e);
        }
    }

    @Override
    public Optional<RefundRequest> findById(UUID id) {
        return jdbc
                .query("SELECT " + COLUMNS + " FROM refund_requests WHERE id = ?", JdbcRefundRequestRepository::map, id)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<RefundRequest> findByIdempotencyKey(String key) {
        return jdbc
                .query(
                        "SELECT " + COLUMNS + " FROM refund_requests WHERE idempotency_key = ?",
                        JdbcRefundRequestRepository::map,
                        key)
                .stream()
                .findFirst();
    }

    @Override
    public List<RefundRequest> findByOrder(UUID orderId) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM refund_requests WHERE order_id = ? ORDER BY requested_at DESC",
                JdbcRefundRequestRepository::map,
                orderId);
    }

    @Override
    public Optional<RefundRequest> findOpenByOrder(UUID orderId) {
        return jdbc
                .query(
                        "SELECT " + COLUMNS + " FROM refund_requests WHERE order_id = ? AND status = 'REQUESTED'",
                        JdbcRefundRequestRepository::map,
                        orderId)
                .stream()
                .findFirst();
    }

    @Override
    public List<RefundRequest> findByStatus(RefundRequest.Status status, int limit) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM refund_requests WHERE status = ? ORDER BY requested_at LIMIT ?",
                JdbcRefundRequestRepository::map,
                status.name(),
                limit);
    }

    @Override
    public boolean decide(UUID id, RefundRequest.Status newStatus, String adminNote, UUID decidedBy, Instant at) {
        // `AND status = 'REQUESTED'` là toàn bộ ý nghĩa: hai admin cùng duyệt/từ chối thì Postgres xếp họ
        // thành hàng ở dòng này, và bên đến sau thấy 0 dòng thay vì ghi đè quyết định của bên trước.
        return jdbc.update(
                        """
                        UPDATE refund_requests
                           SET status = ?, admin_note = ?, decided_by = ?, decided_at = ?
                         WHERE id = ? AND status = 'REQUESTED'
                        """,
                        newStatus.name(),
                        adminNote,
                        decidedBy,
                        Timestamp.from(at),
                        id)
                == 1;
    }

    private static RefundRequest map(ResultSet rs, int row) throws SQLException {
        Timestamp decidedAt = rs.getTimestamp("decided_at");
        return new RefundRequest(
                rs.getObject("id", UUID.class),
                rs.getObject("order_id", UUID.class),
                rs.getObject("user_id", UUID.class),
                RefundRequest.Source.valueOf(rs.getString("source")),
                rs.getString("reason"),
                RefundRequest.Status.valueOf(rs.getString("status")),
                rs.getString("admin_note"),
                rs.getLong("refund_amount_vnd"),
                rs.getString("idempotency_key"),
                rs.getObject("decided_by", UUID.class),
                rs.getTimestamp("requested_at").toInstant(),
                decidedAt == null ? null : decidedAt.toInstant());
    }
}
