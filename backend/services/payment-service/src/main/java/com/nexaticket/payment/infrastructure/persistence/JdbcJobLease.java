// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment.infrastructure.persistence;

import com.nexaticket.payment.domain.port.JobLease;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Lease bằng một dòng trong {@code job_leases}.
 *
 * <p>{@code INSERT … ON CONFLICT DO UPDATE … WHERE locked_until <= now} là một câu lệnh nguyên tử:
 * hai instance cùng gọi thì PostgreSQL xếp thành hàng ở dòng đó, và chỉ một bên thấy điều kiện
 * {@code WHERE} còn đúng. Không đọc-rồi-ghi, nên không có cửa sổ để cả hai cùng thắng.
 */
@Repository
public class JdbcJobLease implements JobLease {

    private final JdbcTemplate jdbc;

    public JdbcJobLease(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean tryAcquire(String name, String owner, Instant now, Duration ttl) {
        int changed = jdbc.update(
                """
                INSERT INTO job_leases (name, owner, locked_until)
                VALUES (?, ?, ?)
                ON CONFLICT (name) DO UPDATE
                   SET owner = EXCLUDED.owner, locked_until = EXCLUDED.locked_until
                 WHERE job_leases.locked_until <= ?
                """,
                name,
                owner,
                Timestamp.from(now.plus(ttl)),
                Timestamp.from(now));
        return changed == 1;
    }

    @Override
    public void release(String name, String owner, Instant now) {
        // Đặt hạn về "bây giờ" thay vì xoá dòng: giữ lại vết "lần chạy gần nhất của ai", và một dòng
        // đã hết hạn thì tryAcquire lấy được ngay.
        jdbc.update(
                "UPDATE job_leases SET locked_until = ? WHERE name = ? AND owner = ?",
                Timestamp.from(now),
                name,
                owner);
    }
}
