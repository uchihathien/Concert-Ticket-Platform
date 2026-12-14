// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.infrastructure.persistence;

import com.nexaticket.ordering.application.query.PromotionUsage;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcPromotionUsageReader implements PromotionUsage.Reader {

    private final JdbcTemplate jdbc;

    public JdbcPromotionUsageReader(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<PromotionUsage> ofOrganization(UUID organizationId) {
        return jdbc.query(
                """
                SELECT promotion_id,
                       max(promotion_code) AS code,
                       count(*) FILTER (WHERE status IN ('AWAITING_PAYMENT', 'PAID', 'MANUAL_REVIEW')) AS used_count,
                       count(*) FILTER (WHERE status = 'PAID') AS paid_orders,
                       coalesce(sum(discount_vnd) FILTER (WHERE status = 'PAID'), 0) AS discount_vnd,
                       coalesce(sum(total_vnd) FILTER (WHERE status = 'PAID'), 0) AS revenue_vnd
                  FROM orders
                 WHERE organization_id = ? AND promotion_id IS NOT NULL
                 GROUP BY promotion_id
                 ORDER BY paid_orders DESC, code
                """,
                (rs, i) -> new PromotionUsage(
                        rs.getObject("promotion_id", UUID.class),
                        rs.getString("code"),
                        rs.getLong("used_count"),
                        rs.getLong("paid_orders"),
                        rs.getLong("discount_vnd"),
                        rs.getLong("revenue_vnd")),
                organizationId);
    }
}
