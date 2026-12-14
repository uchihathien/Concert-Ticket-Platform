// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog.infrastructure.persistence;

import com.nexaticket.catalog.application.query.PromotionLookup;
import com.nexaticket.catalog.domain.model.Promotion;
import com.nexaticket.catalog.domain.port.PromotionRepository;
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
public class JdbcPromotionRepository implements PromotionRepository, PromotionLookup {

    private static final String COLUMNS =
            """
            p.id, p.organization_id, p.code, p.name, p.description, p.discount_type, p.discount_value,
            p.max_discount_vnd, p.min_order_vnd, p.event_id, p.starts_at, p.ends_at, p.usage_limit,
            p.per_customer_limit, p.active, p.created_at
            """;

    private final JdbcTemplate jdbc;

    public JdbcPromotionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(Promotion promotion) {
        Promotion.Terms t = promotion.terms();
        try {
            jdbc.update(
                    """
                    INSERT INTO promotions (id, organization_id, code, name, description, discount_type,
                                            discount_value, max_discount_vnd, min_order_vnd, event_id,
                                            starts_at, ends_at, usage_limit, per_customer_limit, active,
                                            created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    promotion.id(),
                    promotion.organizationId(),
                    t.code(),
                    t.name(),
                    t.description(),
                    t.discountType().name(),
                    t.discountValue(),
                    t.maxDiscountVnd(),
                    t.minOrderVnd(),
                    t.eventId(),
                    ts(t.startsAt()),
                    ts(t.endsAt()),
                    t.usageLimit(),
                    t.perCustomerLimit(),
                    t.active(),
                    ts(promotion.createdAt()),
                    ts(promotion.createdAt()));
        } catch (DuplicateKeyException e) {
            throw new DuplicateCodeException(t.code());
        }
    }

    @Override
    public void update(Promotion promotion) {
        Promotion.Terms t = promotion.terms();
        try {
            jdbc.update(
                    """
                    UPDATE promotions
                       SET code = ?, name = ?, description = ?, discount_type = ?, discount_value = ?,
                           max_discount_vnd = ?, min_order_vnd = ?, event_id = ?, starts_at = ?, ends_at = ?,
                           usage_limit = ?, per_customer_limit = ?, active = ?, updated_at = now()
                     WHERE id = ? AND organization_id = ?
                    """,
                    t.code(),
                    t.name(),
                    t.description(),
                    t.discountType().name(),
                    t.discountValue(),
                    t.maxDiscountVnd(),
                    t.minOrderVnd(),
                    t.eventId(),
                    ts(t.startsAt()),
                    ts(t.endsAt()),
                    t.usageLimit(),
                    t.perCustomerLimit(),
                    t.active(),
                    promotion.id(),
                    promotion.organizationId());
        } catch (DuplicateKeyException e) {
            throw new DuplicateCodeException(t.code());
        }
    }

    @Override
    public boolean delete(UUID organizationId, UUID promotionId) {
        return jdbc.update("DELETE FROM promotions WHERE id = ? AND organization_id = ?", promotionId, organizationId)
                > 0;
    }

    @Override
    public Optional<Promotion> find(UUID organizationId, UUID promotionId) {
        return jdbc
                .query(
                        "SELECT " + COLUMNS + " FROM promotions p WHERE p.id = ? AND p.organization_id = ?",
                        (rs, i) -> map(rs),
                        promotionId,
                        organizationId)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<Promotion> findByCode(UUID organizationId, String code) {
        return jdbc
                .query(
                        "SELECT " + COLUMNS + " FROM promotions p WHERE p.organization_id = ? AND p.code = ?",
                        (rs, i) -> map(rs),
                        organizationId,
                        Promotion.normalizeCode(code))
                .stream()
                .findFirst();
    }

    @Override
    public List<Listed> list(UUID organizationId) {
        return jdbc.query(
                "SELECT " + COLUMNS
                        + """
                        , e.title AS event_title
                          FROM promotions p
                          LEFT JOIN events e ON e.id = p.event_id
                         WHERE p.organization_id = ?
                         ORDER BY p.created_at DESC, p.id
                         LIMIT 500
                        """,
                (rs, i) -> new Listed(map(rs), rs.getString("event_title")),
                organizationId);
    }

    @Override
    public Optional<SessionOwner> ownerOfSession(UUID eventSessionId) {
        return jdbc
                .query(
                        """
                        SELECT e.id AS event_id, e.organization_id
                          FROM event_sessions s JOIN events e ON e.id = s.event_id
                         WHERE s.id = ?
                        """,
                        (rs, i) -> new SessionOwner(
                                rs.getObject("event_id", UUID.class), rs.getObject("organization_id", UUID.class)),
                        eventSessionId)
                .stream()
                .findFirst();
    }

    @Override
    public boolean eventBelongsTo(UUID eventId, UUID organizationId) {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM events WHERE id = ? AND organization_id = ?",
                Integer.class,
                eventId,
                organizationId);
        return count != null && count > 0;
    }

    private static Promotion map(ResultSet rs) throws SQLException {
        Promotion.Terms terms = new Promotion.Terms(
                rs.getString("code"),
                rs.getString("name"),
                rs.getString("description"),
                Promotion.DiscountType.valueOf(rs.getString("discount_type")),
                rs.getLong("discount_value"),
                rs.getObject("max_discount_vnd", Long.class),
                rs.getLong("min_order_vnd"),
                rs.getObject("event_id", UUID.class),
                instant(rs.getTimestamp("starts_at")),
                instant(rs.getTimestamp("ends_at")),
                rs.getObject("usage_limit", Integer.class),
                rs.getObject("per_customer_limit", Integer.class),
                rs.getBoolean("active"));
        return Promotion.rehydrate(
                rs.getObject("id", UUID.class),
                rs.getObject("organization_id", UUID.class),
                terms,
                instant(rs.getTimestamp("created_at")));
    }

    private static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
