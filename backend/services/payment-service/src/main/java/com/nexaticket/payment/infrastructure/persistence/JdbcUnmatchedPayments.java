// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment.infrastructure.persistence;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexaticket.payment.domain.port.UnmatchedPayments;
import com.nexaticket.platform.outbox.OutboxWriter;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Ghi tiền chưa khớp và báo sổ cái trong cùng một transaction.
 *
 * <p>Phải gọi bên trong một transaction — {@link OutboxWriter} từ chối chạy ngoài transaction, và
 * đó là điều ta muốn: dòng {@code unmatched_payments} và sự kiện {@code payment.unmatched} sống hoặc
 * chết cùng nhau. Có dòng mà không có sự kiện là một khoản tiền chưa vào sổ; có sự kiện mà không có
 * dòng là một bút toán treo không ai tra được nguồn.
 */
@Repository
public class JdbcUnmatchedPayments implements UnmatchedPayments {

    static final String EXCHANGE = "nexaticket.payment";
    static final String EVENT_TYPE = "payment.unmatched";

    private final JdbcTemplate jdbc;
    private final OutboxWriter outbox;
    private final ObjectMapper json;

    public JdbcUnmatchedPayments(JdbcTemplate jdbc, OutboxWriter outbox, ObjectMapper json) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.json = json;
    }

    @Override
    public boolean recordIfAbsent(Unmatched p) {
        int inserted = jdbc.update(
                """
                INSERT INTO unmatched_payments (
                    id, provider, provider_txn_id, payos_order_code, order_id, reference,
                    amount_vnd, expected_amount_vnd, reason, order_flagged, raw_payload, note, detected_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?)
                ON CONFLICT (provider, provider_txn_id) DO NOTHING
                """,
                p.id(),
                p.provider(),
                p.providerTxnId(),
                p.payosOrderCode(),
                p.orderId(),
                p.reference(),
                p.amountVnd(),
                p.expectedAmountVnd(),
                p.reason().name(),
                p.orderAlreadyFlagged(),
                jsonOrEmpty(p.rawJson()),
                p.note(),
                Timestamp.from(p.detectedAt()));
        if (inserted == 0) {
            return false;
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("unmatchedPaymentId", p.id().toString());
        payload.put("provider", p.provider());
        payload.put("providerTxnId", p.providerTxnId());
        payload.put("payosOrderCode", p.payosOrderCode());
        payload.put("orderId", p.orderId() == null ? null : p.orderId().toString());
        payload.put("amountVnd", p.amountVnd());
        payload.put("reason", p.reason().name());
        payload.put("receivedAt", p.detectedAt().toString());
        outbox.append(EXCHANGE, "UnmatchedPayment", p.id(), EVENT_TYPE, payload);
        return true;
    }

    @Override
    public void markOrderFlagged(UUID id) {
        jdbc.update("UPDATE unmatched_payments SET order_flagged = TRUE WHERE id = ?", id);
    }

    @Override
    public List<Unmatched> findAwaitingOrderFlag(int batchSize) {
        return jdbc.query(
                """
                SELECT id, provider, provider_txn_id, payos_order_code, order_id, reference,
                       amount_vnd, expected_amount_vnd, reason, note, detected_at
                  FROM unmatched_payments
                 WHERE status = 'PENDING' AND order_id IS NOT NULL AND NOT order_flagged
                 ORDER BY detected_at
                 LIMIT ?
                """,
                (rs, i) -> new Unmatched(
                        rs.getObject("id", UUID.class),
                        rs.getString("provider"),
                        rs.getString("provider_txn_id"),
                        rs.getObject("payos_order_code", Long.class),
                        rs.getObject("order_id", UUID.class),
                        rs.getString("reference"),
                        rs.getLong("amount_vnd"),
                        rs.getObject("expected_amount_vnd", Long.class),
                        Reason.valueOf(rs.getString("reason")),
                        false,
                        null,
                        rs.getString("note"),
                        rs.getTimestamp("detected_at").toInstant()),
                batchSize);
    }

    // --- Giải quyết (V0103) ---

    static final String RESOLVED_EVENT_TYPE = "payment.unmatched-resolved";

    private static final String STORED_COLUMNS =
            """
            id, provider, provider_txn_id, payos_order_code, order_id, reference, amount_vnd,
            expected_amount_vnd, reason, status, resolving_decision, resolved_by, resolution_note,
            order_flagged, detected_at, resolved_at
            """;

    @Override
    public Optional<Stored> findById(UUID id) {
        return jdbc.query("SELECT " + STORED_COLUMNS + " FROM unmatched_payments WHERE id = ?", STORED, id).stream()
                .findFirst();
    }

    @Override
    public List<Stored> findByStatus(Status status, int limit) {
        return jdbc.query(
                "SELECT " + STORED_COLUMNS + " FROM unmatched_payments WHERE status = ? ORDER BY detected_at LIMIT ?",
                STORED,
                status.name(),
                limit);
    }

    @Override
    public boolean claim(UUID id, Decision decision) {
        // Một câu UPDATE có điều kiện là toàn bộ cơ chế loại trừ: hai quyết định khác nhau xếp hàng ở dòng này
        // và chỉ quyết định đến trước thấy resolving_decision IS NULL.
        return jdbc.update(
                        """
                        UPDATE unmatched_payments SET resolving_decision = ?
                         WHERE id = ? AND status = 'PENDING'
                           AND (resolving_decision IS NULL OR resolving_decision = ?)
                        """,
                        decision.name(),
                        id,
                        decision.name())
                == 1;
    }

    @Override
    public void releaseClaim(UUID id, Decision decision) {
        jdbc.update(
                "UPDATE unmatched_payments SET resolving_decision = NULL"
                        + " WHERE id = ? AND status = 'PENDING' AND resolving_decision = ?",
                id,
                decision.name());
    }

    @Override
    public boolean resolve(UUID id, Status finalStatus, Decision decision, UUID adminId, String note, Instant at) {
        return jdbc.update(
                        """
                        UPDATE unmatched_payments
                           SET status = ?, resolved_by = ?, resolution_note = ?, resolved_at = ?
                         WHERE id = ? AND status = 'PENDING' AND resolving_decision = ?
                        """,
                        finalStatus.name(),
                        adminId,
                        note,
                        Timestamp.from(at),
                        id,
                        decision.name())
                == 1;
    }

    @Override
    public void publishResolved(Stored before, Status finalStatus, Decision decision, UUID adminId, Instant at) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("unmatchedPaymentId", before.id().toString());
        payload.put(
                "orderId", before.orderId() == null ? null : before.orderId().toString());
        payload.put("amountVnd", before.amountVnd());
        payload.put("decision", decision.name());
        payload.put("status", finalStatus.name());
        payload.put("resolvedBy", adminId.toString());
        payload.put("resolvedAt", at.toString());
        outbox.append(EXCHANGE, "UnmatchedPayment", before.id(), RESOLVED_EVENT_TYPE, payload);
    }

    private static final org.springframework.jdbc.core.RowMapper<Stored> STORED = (rs, i) -> {
        String decision = rs.getString("resolving_decision");
        java.sql.Timestamp resolvedAt = rs.getTimestamp("resolved_at");
        return new Stored(
                rs.getObject("id", UUID.class),
                rs.getString("provider"),
                rs.getString("provider_txn_id"),
                rs.getObject("payos_order_code", Long.class),
                rs.getObject("order_id", UUID.class),
                rs.getString("reference"),
                rs.getLong("amount_vnd"),
                rs.getObject("expected_amount_vnd", Long.class),
                Reason.valueOf(rs.getString("reason")),
                Status.valueOf(rs.getString("status")),
                decision == null ? null : Decision.valueOf(decision),
                rs.getObject("resolved_by", UUID.class),
                rs.getString("resolution_note"),
                rs.getBoolean("order_flagged"),
                rs.getTimestamp("detected_at").toInstant(),
                resolvedAt == null ? null : resolvedAt.toInstant());
    };

    /**
     * Cột là jsonb: một chuỗi không phải JSON làm vỡ cả câu INSERT, và vỡ ở đây nghĩa là MẤT dòng ghi
     * nhận của một khoản tiền thật. Payload thô của webhook đã được payOS ký nên thường là JSON hợp
     * lệ, nhưng đường đối soát tự dựng chuỗi — đây là lưới cuối cho cả hai.
     */
    private String jsonOrEmpty(String raw) {
        if (raw == null || raw.isBlank()) {
            return "{}";
        }
        try {
            json.readTree(raw);
            return raw;
        } catch (Exception e) {
            return "{}";
        }
    }
}
