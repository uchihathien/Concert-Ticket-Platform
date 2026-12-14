// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.identity.infrastructure.persistence;

import com.nexaticket.identity.domain.port.SavedEventRepository;
import com.nexaticket.kernel.id.UserId;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcSavedEventRepository implements SavedEventRepository {

    private final JdbcTemplate jdbc;

    public JdbcSavedEventRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<String> list(UserId user, int limit) {
        return jdbc.queryForList(
                """
                SELECT event_slug FROM saved_events
                 WHERE user_id = ?
                 ORDER BY saved_at DESC, event_slug
                 LIMIT ?
                """,
                String.class,
                user.value(),
                limit);
    }

    @Override
    public void save(UserId user, String slug) {
        jdbc.update(
                """
                INSERT INTO saved_events (user_id, event_slug, saved_at) VALUES (?, ?, now())
                ON CONFLICT (user_id, event_slug) DO UPDATE SET saved_at = now()
                """,
                user.value(),
                slug);
    }

    @Override
    public void remove(UserId user, String slug) {
        jdbc.update("DELETE FROM saved_events WHERE user_id = ? AND event_slug = ?", user.value(), slug);
    }

    @Override
    public void addMissing(UserId user, List<String> slugsNewestFirst) {
        if (slugsNewestFirst.isEmpty()) {
            return;
        }
        // Xếp cả nhóm ngay SAU slug cũ nhất đang có trên server (hoặc sau "bây giờ" nếu chưa có
        // gì), mỗi slug lùi thêm 1 ms theo vị trí: giữ đúng thứ tự client gửi, và thứ vừa lưu ở
        // thiết bị khác không bị đẩy xuống dưới danh sách cũ trên máy này.
        Timestamp oldest = jdbc.queryForObject(
                "SELECT COALESCE(MIN(saved_at), now()) FROM saved_events WHERE user_id = ?",
                Timestamp.class,
                user.value());
        Instant base = oldest.toInstant();
        List<Object[]> rows = new ArrayList<>(slugsNewestFirst.size());
        for (int i = 0; i < slugsNewestFirst.size(); i++) {
            rows.add(new Object[] {user.value(), slugsNewestFirst.get(i), Timestamp.from(base.minusMillis(i + 1L))});
        }
        jdbc.batchUpdate(
                """
                INSERT INTO saved_events (user_id, event_slug, saved_at) VALUES (?, ?, ?)
                ON CONFLICT (user_id, event_slug) DO NOTHING
                """,
                rows);
    }

    @Override
    public void trim(UserId user, int keep) {
        jdbc.update(
                """
                DELETE FROM saved_events
                 WHERE user_id = ?
                   AND event_slug NOT IN (
                       SELECT event_slug FROM saved_events
                        WHERE user_id = ?
                        ORDER BY saved_at DESC, event_slug
                        LIMIT ?)
                """,
                user.value(),
                user.value(),
                keep);
    }
}
