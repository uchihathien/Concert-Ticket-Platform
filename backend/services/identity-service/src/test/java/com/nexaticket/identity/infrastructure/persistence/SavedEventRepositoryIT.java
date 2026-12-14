// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.identity.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexaticket.identity.domain.port.SavedEventRepository;
import com.nexaticket.identity.support.PostgresTestBase;
import com.nexaticket.kernel.id.UserId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

class SavedEventRepositoryIT extends PostgresTestBase {

    @Autowired
    SavedEventRepository repo;

    @Autowired
    JdbcTemplate jdbc;

    private UserId me;
    private UserId other;

    @BeforeEach
    void users() {
        me = insertUser();
        other = insertUser();
    }

    private UserId insertUser() {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO users (id, idp_subject, email, analytics_subject_id) VALUES (?, ?, ?, ?)",
                id,
                "sub-" + id,
                id + "@example.com",
                UUID.randomUUID());
        return UserId.of(id);
    }

    @Test
    @DisplayName("lưu lại slug đã có thì đưa nó lên đầu; mỗi người một danh sách")
    void luu_lai_len_dau() throws Exception {
        repo.save(me, "a");
        Thread.sleep(5);
        repo.save(me, "b");
        Thread.sleep(5);
        repo.save(me, "a");
        repo.save(other, "z");

        assertThat(repo.list(me, 60)).containsExactly("a", "b");
        assertThat(repo.list(other, 60)).containsExactly("z");

        repo.remove(me, "a");
        assertThat(repo.list(me, 60)).containsExactly("b");
    }

    @Test
    @DisplayName("gộp: giữ thứ tự client gửi, không đè slug đã có, đặt sau những gì đã lưu trên server")
    void gop() {
        repo.save(me, "tren-server");
        repo.addMissing(me, List.of("x", "y", "tren-server", "z"));

        assertThat(repo.list(me, 60)).containsExactly("tren-server", "x", "y", "z");
    }

    @Test
    @DisplayName("cắt: chỉ giữ N slug mới nhất")
    void cat() {
        repo.addMissing(me, List.of("a", "b", "c", "d"));
        repo.trim(me, 2);
        assertThat(repo.list(me, 60)).containsExactly("a", "b");
    }

    @Test
    @DisplayName("database tự chặn slug sai định dạng")
    void rang_buoc_slug() {
        assertThatThrownBy(() -> repo.save(me, "Sai Dinh Dang")).isInstanceOf(DataIntegrityViolationException.class);
    }
}
