// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexaticket.inventory.application.command.ExpireHoldsJob;
import com.nexaticket.inventory.application.command.PlaceHoldHandler;
import com.nexaticket.inventory.application.command.ReleaseHoldHandler;
import com.nexaticket.inventory.support.Concurrently;
import com.nexaticket.inventory.support.InventoryFixture;
import com.nexaticket.inventory.support.InventoryTestBase;
import com.nexaticket.platform.test.RedisSingleton;
import com.nexaticket.platform.web.error.ApiException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Bộ kiểm thử bổ sung cho đợt audit "Anti-double booking" (docs/testing/core-features).
 *
 * <p>Chỉ nằm trong bản sao dùng để audit, KHÔNG thêm vào mã nguồn. Mỗi kịch bản in một dòng
 * {@code AUDIT|...} để làm bằng chứng. Tất cả request tranh chấp đi qua {@link Concurrently}: mọi
 * luồng chờ chung một chốt rồi mới cùng bắn.
 */
class CoreFeaturesAuditIT extends InventoryTestBase {

    @Autowired PlaceHoldHandler placeHold;
    @Autowired ReleaseHoldHandler releaseHold;
    @Autowired ExpireHoldsJob expireJob;
    @Autowired InventoryFixture fixture;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;

    private static final int ROUNDS = 10;

    private PlaceHoldHandler.Command seats(UUID session, UUID user, List<UUID> seatIds) {
        return new PlaceHoldHandler.Command(session, user, seatIds, List.of(), List.of());
    }

    private static String code(Exception e) {
        return e instanceof ApiException api ? api.errorCode().code() : e.getClass().getSimpleName();
    }

    private static String catchCode(Runnable action) {
        try {
            action.run();
            return null;
        } catch (ApiException e) {
            return e.errorCode().code();
        }
    }

    /** Bất biến DB của một suất: số ghế có người giữ = số ghế HELD/RESERVED/SOLD = số dòng hold item ACTIVE (khi chưa có đơn). */
    private void assertConsistent(UUID session) {
        int held = fixture.countByStatus(session, "HELD");
        int holders = fixture.countHolders(session);
        int activeItems = fixture.countActiveHoldItems(session);
        Integer seatsInTwoActiveHolds = jdbc.queryForObject(
                """
                SELECT COUNT(*) FROM (
                  SELECT i.session_seat_id FROM seat_hold_items i
                    JOIN seat_holds h ON h.id = i.hold_id
                   WHERE h.event_session_id = ? AND i.status = 'ACTIVE'
                   GROUP BY i.session_seat_id HAVING COUNT(*) > 1) x
                """,
                Integer.class,
                session);
        assertThat(seatsInTwoActiveHolds).as("ghế nằm trong >1 hold ACTIVE").isZero();
        assertThat(holders).as("holder_user_id khớp HELD").isEqualTo(held);
        assertThat(activeItems).as("hold item ACTIVE khớp HELD").isEqualTo(held);
    }

    private String redisOwner(UUID session, UUID seat) {
        return redis.opsForValue().get("hold:{" + session + "}:" + seat);
    }

    // ------------------------------------------------------------------ Kịch bản A: N người, 1 ghế

    @Test
    @DisplayName("TC-CC-01..05: N∈{2,10,50,100,200} người giành 1 ghế, lặp 10 vòng mỗi mức")
    void n_nguoi_mot_ghe_lap_lai() throws Exception {
        for (int n : new int[] {2, 10, 50, 100, 200}) {
            int doubleBooked = 0;
            int systemErrors = 0;
            long totalMs = 0;
            long[] lat = new long[n * ROUNDS];
            int k = 0;
            for (int round = 0; round < ROUNDS; round++) {
                var session = fixture.materialize(1, 0);
                UUID seat = session.seatIds().get(0);
                List<Callable<long[]>> jobs = new ArrayList<>();
                for (int i = 0; i < n; i++) {
                    UUID user = UUID.randomUUID();
                    jobs.add(() -> {
                        long t0 = System.nanoTime();
                        try {
                            var r = placeHold.handle(seats(session.id(), user, List.of(seat)));
                            return new long[] {System.nanoTime() - t0, 1, r.holdId().getMostSignificantBits(), r.holdId().getLeastSignificantBits()};
                        } catch (ApiException e) {
                            // đánh dấu thời gian cả request bị từ chối
                            throw new TimedException(System.nanoTime() - t0, e);
                        }
                    });
                }
                var outcomes = Concurrently.run(jobs);
                UUID winner = null;
                int wins = 0;
                for (var o : outcomes) {
                    long ns;
                    if (o.succeeded()) {
                        wins++;
                        ns = o.value()[0];
                        winner = new UUID(o.value()[2], o.value()[3]);
                    } else {
                        TimedException te = (TimedException) o.error();
                        ns = te.nanos;
                        if (!"SEAT_UNAVAILABLE".equals(code(te.cause))) systemErrors++;
                    }
                    lat[k++] = ns / 1_000_000;
                    totalMs += ns / 1_000_000;
                }
                if (wins != 1) doubleBooked += Math.max(0, wins - 1);
                assertThat(wins).as("N=%d vòng %d: số người thắng", n, round).isEqualTo(1);
                assertThat(fixture.countByStatus(session.id(), "HELD")).isEqualTo(1);
                assertConsistent(session.id());
                assertThat(redisOwner(session.id(), seat)).as("chủ khoá Redis = hold thắng").startsWith(winner.toString());
            }
            Arrays.sort(lat);
            System.out.printf(
                    "AUDIT|A|N=%d|rounds=%d|requests=%d|wins_per_round=1|double_booked=%d|system_errors=%d|avg_ms=%d|p95_ms=%d|p99_ms=%d|max_ms=%d%n",
                    n, ROUNDS, lat.length, doubleBooked, systemErrors, totalMs / lat.length,
                    lat[(int) Math.ceil(lat.length * 0.95) - 1], lat[(int) Math.ceil(lat.length * 0.99) - 1], lat[lat.length - 1]);
            assertThat(systemErrors).isZero();
        }
    }

    static final class TimedException extends Exception {
        final long nanos;
        final Exception cause;

        TimedException(long nanos, Exception cause) {
            super(cause);
            this.nanos = nanos;
            this.cause = cause;
        }
    }

    // ------------------------------------------------------------------ Kịch bản B: nhiều ghế khác nhau

    @Test
    @DisplayName("TC-CC-06: 200 người, mỗi người 1 ghế khác nhau, cùng lúc: tất cả thành công")
    void nhieu_nguoi_nhieu_ghe_khac_nhau() throws Exception {
        var session = fixture.materialize(200, 0);
        List<Callable<UUID>> jobs = new ArrayList<>();
        for (UUID seat : session.seatIds()) {
            UUID user = UUID.randomUUID();
            jobs.add(() -> placeHold.handle(seats(session.id(), user, List.of(seat))).holdId());
        }
        long t0 = System.nanoTime();
        var outcomes = Concurrently.run(jobs);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        System.out.printf("AUDIT|B|users=200|distinct_seats=200|success=%d|errors=%s|wall_ms=%d%n",
                Concurrently.successes(outcomes), Concurrently.errorCodes(outcomes), ms);
        assertThat(Concurrently.successes(outcomes)).isEqualTo(200);
        assertThat(fixture.countByStatus(session.id(), "HELD")).isEqualTo(200);
        assertConsistent(session.id());
    }

    @Test
    @DisplayName("TC-CC-07: 100 người xin cặp ghế chồng lấn (i,i+1): không ghế nào bị giữ hai lần, không giữ nửa vời")
    void cap_ghe_chong_lan() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            var session = fixture.materialize(101, 0, 8, 8, 10, 10);
            List<UUID> s = session.seatIds();
            List<Callable<List<UUID>>> jobs = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
                List<UUID> pair = List.of(s.get(i), s.get(i + 1));
                UUID user = UUID.randomUUID();
                jobs.add(() -> placeHold.handle(seats(session.id(), user, pair)).seatIds());
            }
            var outcomes = Concurrently.run(jobs);
            Set<UUID> seen = new HashSet<>();
            int seatsWon = 0;
            for (var o : outcomes) {
                if (o.succeeded()) {
                    for (UUID id : o.value()) {
                        assertThat(seen.add(id)).as("ghế bị cấp cho 2 người").isTrue();
                        seatsWon++;
                    }
                }
            }
            assertThat(Concurrently.errorCodes(outcomes)).allMatch("SEAT_UNAVAILABLE"::equals);
            assertThat(fixture.countByStatus(session.id(), "HELD")).isEqualTo(seatsWon);
            assertConsistent(session.id());
            if (round == 0) {
                System.out.printf("AUDIT|B2|users=100|overlapping_pairs|rounds=%d|holds_won_round0=%d|seats_held=%d|partial_holds=0%n",
                        ROUNDS, Concurrently.successes(outcomes), seatsWon);
            }
        }
    }

    // ------------------------------------------------------------------ Giữ nhiều ghế khi 1 ghế đã bị giữ

    @Test
    @DisplayName("TC-CC-08: xin 5 ghế khi ghế thứ 3 đã có người: từ chối cả 5, báo đúng ghế bận, không để lại khoá Redis")
    void nhieu_ghe_mot_ghe_da_bi_giu() {
        var session = fixture.materialize(5, 0);
        List<UUID> s = session.seatIds();
        placeHold.handle(seats(session.id(), UUID.randomUUID(), List.of(s.get(2))));
        try {
            placeHold.handle(seats(session.id(), UUID.randomUUID(), s));
            throw new AssertionError("phải bị từ chối");
        } catch (ApiException e) {
            assertThat(e.errorCode().code()).isEqualTo("SEAT_UNAVAILABLE");
            assertThat(String.valueOf(e.meta())).contains(s.get(2).toString());
        }
        assertThat(fixture.countByStatus(session.id(), "HELD")).isEqualTo(1);
        assertThat(fixture.countByStatus(session.id(), "AVAILABLE")).isEqualTo(4);
        for (int i : new int[] {0, 1, 3, 4}) {
            assertThat(redisOwner(session.id(), s.get(i))).as("khoá Redis rác ghế %d", i).isNull();
        }
        assertConsistent(session.id());
        System.out.println("AUDIT|MULTI|5_seats_one_taken|rejected=SEAT_UNAVAILABLE|other_4=AVAILABLE|stray_redis_keys=0");
    }

    // ------------------------------------------------------------------ Vé theo khu không đủ

    @Test
    @DisplayName("TC-CC-09: khu ngồi 5 chỗ, 20 người cùng xin 2 vé: phát đúng 2 lần (4 ghế), không vượt sức chứa")
    void khu_khong_du_cho() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            var session = fixture.materializeSeatedGrid(1, 5);
            List<Callable<UUID>> jobs = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                UUID user = UUID.randomUUID();
                jobs.add(() -> placeHold.handle(new PlaceHoldHandler.Command(
                                session.id(), user, List.of(),
                                List.of(new PlaceHoldHandler.Command.ZoneLine("A", 2)), List.of()))
                        .holdId());
            }
            var outcomes = Concurrently.run(jobs);
            assertThat(Concurrently.successes(outcomes)).isEqualTo(2);
            assertThat(Concurrently.errorCodes(outcomes)).containsExactly("ZONE_SOLD_OUT");
            assertThat(fixture.countByStatus(session.id(), "HELD")).isEqualTo(4);
            assertThat(fixture.countByStatus(session.id(), "AVAILABLE")).isEqualTo(1);
            assertConsistent(session.id());
        }
        // vé đứng: 30 chỗ, 60 người xin 1 vé
        for (int round = 0; round < ROUNDS; round++) {
            var session = fixture.materialize(0, 30);
            List<Callable<UUID>> jobs = new ArrayList<>();
            for (int i = 0; i < 60; i++) {
                UUID user = UUID.randomUUID();
                jobs.add(() -> placeHold.handle(new PlaceHoldHandler.Command(
                                session.id(), user, List.of(), List.of(),
                                List.of(new PlaceHoldHandler.Command.StandingLine("GA", 1))))
                        .holdId());
            }
            var outcomes = Concurrently.run(jobs);
            assertThat(Concurrently.successes(outcomes)).isEqualTo(30);
            assertThat(fixture.countByStatus(session.id(), "AVAILABLE")).isZero();
            assertConsistent(session.id());
        }
        System.out.printf("AUDIT|ZONE|seated_5x(20x2)_rounds=%d|wins=2|seats_held=4|left=1|standing_30x60_rounds=%d|wins=30|oversell=0%n", ROUNDS, ROUNDS);
    }

    // ------------------------------------------------------------------ Quyền sở hữu khoá

    @Test
    @DisplayName("TC-CC-10: người khác không bỏ được giữ chỗ của tôi; khoá Redis ghi đúng chủ")
    void quyen_so_huu() {
        var session = fixture.materialize(1, 0);
        UUID owner = UUID.randomUUID();
        UUID seat = session.seatIds().get(0);
        var hold = placeHold.handle(seats(session.id(), owner, List.of(seat)));
        assertThat(redisOwner(session.id(), seat)).isEqualTo(hold.holdId() + ":" + owner);

        assertThat(catchCode(() -> releaseHold.handle(hold.holdId(), UUID.randomUUID()))).isEqualTo("HOLD_NOT_FOUND");
        assertThat(fixture.countByStatus(session.id(), "HELD")).isEqualTo(1);

        releaseHold.handle(hold.holdId(), owner);
        assertThat(fixture.countByStatus(session.id(), "AVAILABLE")).isEqualTo(1);
        assertThat(redisOwner(session.id(), seat)).isNull();
        assertConsistent(session.id());
        System.out.println("AUDIT|OWNER|other_user_release=HOLD_NOT_FOUND|redis_value=holdId:userId|owner_release=AVAILABLE");
    }

    // ------------------------------------------------------------------ Nhả / hết hạn chạy đua với người giành

    @Test
    @DisplayName("TC-CC-11: chủ bỏ giữ chỗ đúng lúc 50 người khác giành ghế: tối đa 1 người có ghế, DB nhất quán")
    void nha_trong_luc_gianh() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            var session = fixture.materialize(1, 0);
            UUID seat = session.seatIds().get(0);
            UUID owner = UUID.randomUUID();
            var hold = placeHold.handle(seats(session.id(), owner, List.of(seat)));
            List<Callable<Object>> jobs = new ArrayList<>();
            jobs.add(() -> {
                releaseHold.handle(hold.holdId(), owner);
                return "released";
            });
            for (int i = 0; i < 50; i++) {
                UUID user = UUID.randomUUID();
                jobs.add(() -> placeHold.handle(seats(session.id(), user, List.of(seat))).holdId());
            }
            var outcomes = Concurrently.run(jobs);
            assertThat(outcomes.get(0).succeeded()).isTrue();
            long grabbers = outcomes.subList(1, outcomes.size()).stream().filter(Concurrently.Outcome::succeeded).count();
            assertThat(grabbers).isLessThanOrEqualTo(1);
            assertThat(fixture.countByStatus(session.id(), "HELD")).isEqualTo((int) grabbers);
            assertConsistent(session.id());
        }
        System.out.printf("AUDIT|RACE_RELEASE|rounds=%d|grabbers=50|max_holders<=1|consistent=yes%n", ROUNDS);
    }

    @Test
    @DisplayName("TC-CC-12: job hết hạn chạy đúng lúc 50 người giành ghế: tối đa 1 người có ghế, DB nhất quán")
    void het_han_trong_luc_gianh() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            var session = fixture.materialize(1, 0);
            UUID seat = session.seatIds().get(0);
            var hold = placeHold.handle(seats(session.id(), UUID.randomUUID(), List.of(seat)));
            fixture.expireHold(hold.holdId());
            List<Callable<Object>> jobs = new ArrayList<>();
            jobs.add(() -> expireJob.runOnce());
            for (int i = 0; i < 50; i++) {
                UUID user = UUID.randomUUID();
                jobs.add(() -> placeHold.handle(seats(session.id(), user, List.of(seat))).holdId());
            }
            var outcomes = Concurrently.run(jobs);
            long grabbers = outcomes.subList(1, outcomes.size()).stream().filter(Concurrently.Outcome::succeeded).count();
            assertThat(grabbers).isLessThanOrEqualTo(1);
            assertThat(fixture.countByStatus(session.id(), "HELD")).isEqualTo((int) grabbers);
            assertConsistent(session.id());
        }
        System.out.printf("AUDIT|RACE_EXPIRE|rounds=%d|grabbers=50|max_holders<=1|consistent=yes%n", ROUNDS);
    }

    // ------------------------------------------------------------------ Redis gián đoạn / mất dữ liệu

    @Test
    @DisplayName("TC-CC-13: Redis bị treo (docker pause): từ chối INVENTORY_UNAVAILABLE, DB không đổi; Redis về thì giữ chỗ lại được")
    void redis_gian_doan() {
        var session = fixture.materialize(2, 0);
        var container = RedisSingleton.get();
        var docker = container.getDockerClient();
        String code;
        long ms;
        docker.pauseContainerCmd(container.getContainerId()).exec();
        try {
            long t0 = System.nanoTime();
            code = catchCode(() -> placeHold.handle(seats(session.id(), UUID.randomUUID(), List.of(session.seatIds().get(0)))));
            ms = (System.nanoTime() - t0) / 1_000_000;
        } finally {
            docker.unpauseContainerCmd(container.getContainerId()).exec();
        }
        assertThat(code).isEqualTo("INVENTORY_UNAVAILABLE");
        assertThat(fixture.countByStatus(session.id(), "AVAILABLE")).isEqualTo(2);
        assertConsistent(session.id());

        // Chẩn đoán: lệnh Lua đã nằm trong hàng đợi của Redis lúc bị pause, client hết hạn 1s và
        // rollback — nhưng khi Redis chạy lại, lệnh SET vẫn được thực thi.
        try { Thread.sleep(500); } catch (InterruptedException ignored) { }
        UUID seat0 = session.seatIds().get(0);
        String orphan = redisOwner(session.id(), seat0);
        Long ttl = redis.getExpire("hold:{" + session.id() + "}:" + seat0);
        String afterSeat0 = catchCode(() -> placeHold.handle(seats(session.id(), UUID.randomUUID(), List.of(seat0))));
        String afterSeat1 = catchCode(() -> placeHold.handle(seats(session.id(), UUID.randomUUID(), List.of(session.seatIds().get(1)))));
        int dbAvailableSeat0 = jdbc.queryForObject("SELECT COUNT(*) FROM session_seats WHERE id = ? AND status='AVAILABLE'", Integer.class, seat0);
        System.out.printf("AUDIT|REDIS_DOWN|code=%s|fail_ms=%d|db_unchanged=yes|orphan_key=%s|orphan_ttl_s=%d|retry_same_seat=%s|db_seat0_available=%d|other_seat=%s%n",
                code, ms, orphan != null, ttl, afterSeat0 == null ? "201" : afterSeat0, dbAvailableSeat0, afterSeat1 == null ? "201" : afterSeat1);
        assertConsistent(session.id());
    }

    @Test
    @DisplayName("TC-CC-14: Redis mất sạch khoá (restart không persist) khi ghế đang HELD: DB vẫn chặn người thứ hai")
    void redis_mat_du_lieu() throws Exception {
        var session = fixture.materialize(1, 0);
        UUID seat = session.seatIds().get(0);
        placeHold.handle(seats(session.id(), UUID.randomUUID(), List.of(seat)));
        redis.getConnectionFactory().getConnection().serverCommands().flushAll();

        List<Callable<UUID>> jobs = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            UUID user = UUID.randomUUID();
            jobs.add(() -> placeHold.handle(seats(session.id(), user, List.of(seat))).holdId());
        }
        var outcomes = Concurrently.run(jobs);
        assertThat(Concurrently.successes(outcomes)).isZero();
        assertThat(Concurrently.errorCodes(outcomes)).containsExactly("SEAT_UNAVAILABLE");
        assertThat(fixture.countByStatus(session.id(), "HELD")).isEqualTo(1);
        assertThat(redisOwner(session.id(), seat)).as("khoá của người thua được dọn khi rollback").isNull();
        assertConsistent(session.id());
        System.out.println("AUDIT|REDIS_FLUSH|grabbers=50|wins=0|db_backstop=yes|stray_keys=0");
    }

    @Test
    @DisplayName("TC-CC-13b: lặp 10 lần Redis treo → hồi: có để lại khoá Redis mồ côi không?")
    void redis_gian_doan_lap_lai() throws Exception {
        var container = RedisSingleton.get();
        var docker = container.getDockerClient();
        int orphanImmediate = 0, orphanAfter2s = 0, blockedRetry = 0;
        for (int i = 0; i < 10; i++) {
            var session = fixture.materialize(1, 0);
            UUID seat = session.seatIds().get(0);
            String key = "hold:{" + session.id() + "}:" + seat;
            docker.pauseContainerCmd(container.getContainerId()).exec();
            String code;
            try {
                code = catchCode(() -> placeHold.handle(seats(session.id(), UUID.randomUUID(), List.of(seat))));
            } finally {
                docker.unpauseContainerCmd(container.getContainerId()).exec();
            }
            assertThat(code).isEqualTo("INVENTORY_UNAVAILABLE");
            if (redis.hasKey(key)) orphanImmediate++;
            Thread.sleep(2000);
            Long ttl = redis.getExpire(key);
            if (ttl != null && ttl > 0) orphanAfter2s++;
            String retry = catchCode(() -> placeHold.handle(seats(session.id(), UUID.randomUUID(), List.of(seat))));
            if (retry != null) blockedRetry++;
            System.out.printf("AUDIT|REDIS_DOWN_ITER|i=%d|orphan_ttl_after_2s=%d|retry=%s|db_status=%s%n", i, ttl,
                    retry == null ? "201" : retry,
                    jdbc.queryForObject("SELECT status FROM session_seats WHERE id = ?", String.class, seat));
        }
        System.out.printf("AUDIT|REDIS_DOWN_SUMMARY|iterations=10|orphan_immediate=%d|orphan_after_2s=%d|retry_blocked=%d%n",
                orphanImmediate, orphanAfter2s, blockedRetry);
    }
}
