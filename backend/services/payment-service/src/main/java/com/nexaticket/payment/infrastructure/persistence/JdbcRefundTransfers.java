// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment.infrastructure.persistence;

import com.nexaticket.payment.domain.port.RefundPayoutGateway;
import com.nexaticket.payment.domain.port.RefundTransfers;
import com.nexaticket.platform.outbox.OutboxWriter;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * Sổ lệnh chuyển khoản hoàn tiền. Phải gọi trong transaction (outbox từ chối chạy ngoài transaction): lệnh
 * {@code REFUNDED} và sự kiện {@code payment.refund-transferred} sống hoặc chết cùng nhau — có lệnh đã trả mà
 * sổ cái không biết là một khoản tiền đã rời tài khoản mà không có bút toán.
 */
@Repository
public class JdbcRefundTransfers implements RefundTransfers {

    static final String EXCHANGE = "nexaticket.payment";
    static final String TRANSFERRED_EVENT = "payment.refund-transferred";

    private static final String COLUMNS =
            """
            id, source_type, source_id, order_id, amount_vnd, provider, status, bank_reference,
            created_at, completed_at, completed_by
            """;

    private static final RowMapper<Transfer> MAPPER = (rs, i) -> {
        Timestamp completedAt = rs.getTimestamp("completed_at");
        return new Transfer(
                rs.getObject("id", UUID.class),
                SourceType.valueOf(rs.getString("source_type")),
                rs.getObject("source_id", UUID.class),
                rs.getObject("order_id", UUID.class),
                rs.getLong("amount_vnd"),
                rs.getString("provider"),
                Status.valueOf(rs.getString("status")),
                rs.getString("bank_reference"),
                rs.getTimestamp("created_at").toInstant(),
                completedAt == null ? null : completedAt.toInstant(),
                rs.getObject("completed_by", UUID.class));
    };

    private final JdbcTemplate jdbc;
    private final OutboxWriter outbox;

    public JdbcRefundTransfers(JdbcTemplate jdbc, OutboxWriter outbox) {
        this.jdbc = jdbc;
        this.outbox = outbox;
    }

    @Override
    public boolean createIfAbsent(
            SourceType type, UUID sourceId, UUID orderId, long amountVnd, RefundPayoutGateway.Initiation initiation) {
        UUID id = UUID.randomUUID();
        boolean done = initiation.status() == Status.REFUNDED;
        Instant now = Instant.now();
        int inserted = jdbc.update(
                """
                INSERT INTO refund_transfers (id, source_type, source_id, order_id, amount_vnd, status,
                                              bank_reference, completed_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (source_type, source_id) DO NOTHING
                """,
                id,
                type.name(),
                sourceId,
                orderId,
                amountVnd,
                initiation.status().name(),
                initiation.reference(),
                done ? Timestamp.from(now) : null);
        if (inserted == 0) {
            return false;
        }
        if (done) {
            publishTransferred(id, type, sourceId, orderId, amountVnd, initiation.reference(), now);
        }
        return true;
    }

    @Override
    public Optional<Transfer> findById(UUID id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM refund_transfers WHERE id = ?", MAPPER, id).stream()
                .findFirst();
    }

    @Override
    public Optional<Transfer> findBySource(SourceType type, UUID sourceId) {
        return jdbc
                .query(
                        "SELECT " + COLUMNS + " FROM refund_transfers WHERE source_type = ? AND source_id = ?",
                        MAPPER,
                        type.name(),
                        sourceId)
                .stream()
                .findFirst();
    }

    @Override
    public List<Transfer> findByStatus(Status status, int limit) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM refund_transfers WHERE status = ? ORDER BY created_at LIMIT ?",
                MAPPER,
                status.name(),
                limit);
    }

    @Override
    public boolean complete(UUID id, String bankReference, UUID adminId, Instant at) {
        // PENDING_TRANSFER → REFUNDED có điều kiện: hai admin cùng bấm "đã chuyển" thì đúng một người ghi.
        int updated = jdbc.update(
                """
                UPDATE refund_transfers
                   SET status = 'REFUNDED', bank_reference = ?, completed_at = ?, completed_by = ?
                 WHERE id = ? AND status = 'PENDING_TRANSFER'
                """,
                bankReference,
                Timestamp.from(at),
                adminId,
                id);
        if (updated == 0) {
            return false;
        }
        Transfer t = findById(id).orElseThrow();
        publishTransferred(t.id(), t.sourceType(), t.sourceId(), t.orderId(), t.amountVnd(), bankReference, at);
        return true;
    }

    private void publishTransferred(
            UUID id, SourceType type, UUID sourceId, UUID orderId, long amountVnd, String bankReference, Instant at) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("refundTransferId", id.toString());
        payload.put("sourceType", type.name());
        payload.put("sourceId", sourceId.toString());
        payload.put("orderId", orderId == null ? null : orderId.toString());
        payload.put("amountVnd", amountVnd);
        payload.put("bankReference", bankReference);
        payload.put("transferredAt", at.toString());
        outbox.append(EXCHANGE, "RefundTransfer", id, TRANSFERRED_EVENT, payload);
    }
}
