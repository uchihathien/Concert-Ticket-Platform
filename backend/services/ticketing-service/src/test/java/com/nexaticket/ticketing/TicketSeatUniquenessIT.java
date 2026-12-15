// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ticketing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexaticket.ticketing.application.command.IssueTicketsHandler;
import com.nexaticket.ticketing.application.command.IssueTicketsHandler.Command.SeatLine;
import com.nexaticket.ticketing.domain.port.TicketRepository;
import com.nexaticket.ticketing.support.TicketingTestBase;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Lớp bảo vệ cuối: một ghế không bao giờ mang hai vé còn hiệu lực ({@code uq_ticket_active_seat}).
 *
 * <p>Gọi thẳng {@link IssueTicketsHandler} chứ không qua Ordering giả: thứ cần kiểm là chính ràng
 * buộc của database, với hai dòng đơn <b>khác nhau</b> (order_item_id khác nhau nên unique của
 * {@code order_item_id} không cứu được) cùng trỏ vào một ghế. Mọi id sinh ngẫu nhiên vì container
 * được dùng lại qua nhiều lần chạy.
 */
class TicketSeatUniquenessIT extends TicketingTestBase {

    @Autowired
    IssueTicketsHandler issue;

    @Autowired
    TicketRepository tickets;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    @DisplayName("Hai đơn khác nhau cùng một ghế: đơn thứ hai bị từ chối, ghế vẫn đúng một vé")
    void hai_don_cung_mot_ghe() {
        UUID seat = UUID.randomUUID();
        UUID session = UUID.randomUUID();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();

        assertThat(issue.handle(command(first, session, seat))).isEqualTo(1);

        assertThatThrownBy(() -> issue.handle(command(second, session, seat)))
                .isInstanceOf(DuplicateKeyException.class);

        assertThat(tickets.findByOrder(first)).hasSize(1);
        assertThat(tickets.findByOrder(second)).isEmpty();
        assertThat(activeTicketsOn(seat)).isEqualTo(1);
    }

    @Test
    @DisplayName("Đơn có hai ghế mà một ghế đã bán: cả đơn rollback, ghế còn lại KHÔNG bị phát lẻ")
    void mot_ghe_trung_thi_ca_don_rollback() {
        UUID takenSeat = UUID.randomUUID();
        UUID freeSeat = UUID.randomUUID();
        UUID session = UUID.randomUUID();
        issue.handle(command(UUID.randomUUID(), session, takenSeat));

        UUID second = UUID.randomUUID();
        assertThatThrownBy(() -> issue.handle(command(second, session, freeSeat, takenSeat)))
                .isInstanceOf(DuplicateKeyException.class);

        // Phát lẻ một nửa đơn là trạng thái khó giải thích nhất khi khách khiếu nại.
        assertThat(tickets.findByOrder(second)).isEmpty();
        assertThat(activeTicketsOn(freeSeat)).isZero();
    }

    @Test
    @DisplayName("Cùng một đơn được giao lại (consumer chạy lại): vẫn bỏ qua êm, không bị tính là ghế trùng")
    void giao_lai_cung_don_khong_ban_hai_lan() {
        UUID seat = UUID.randomUUID();
        IssueTicketsHandler.Command cmd = command(UUID.randomUUID(), UUID.randomUUID(), seat);

        assertThat(issue.handle(cmd)).isEqualTo(1);
        // ON CONFLICT (order_item_id) DO NOTHING phải thắng trước unique theo ghế.
        assertThat(issue.handle(cmd)).isZero();

        assertThat(activeTicketsOn(seat)).isEqualTo(1);
    }

    @Test
    @DisplayName("Vé cũ bị thu hồi thì ghế bán lại được")
    void thu_hoi_thi_ban_lai_duoc() {
        UUID seat = UUID.randomUUID();
        UUID session = UUID.randomUUID();
        UUID first = UUID.randomUUID();
        issue.handle(command(first, session, seat));
        jdbc.update(
                "UPDATE tickets SET status = 'REVOKED', revoked_at = now(), revoke_reason = 'test' WHERE order_id = ?",
                first);

        assertThat(issue.handle(command(UUID.randomUUID(), session, seat))).isEqualTo(1);

        assertThat(activeTicketsOn(seat)).isEqualTo(1);
    }

    @Test
    @DisplayName("Vé đã CHECKED_IN vẫn chiếm ghế: không phát được vé thứ hai")
    void da_vao_cua_van_chiem_ghe() {
        UUID seat = UUID.randomUUID();
        UUID session = UUID.randomUUID();
        UUID first = UUID.randomUUID();
        issue.handle(command(first, session, seat));
        jdbc.update(
                "UPDATE tickets SET status = 'CHECKED_IN', checked_in_at = now(), inside = TRUE, entry_count = 1 "
                        + "WHERE order_id = ?",
                first);

        assertThatThrownBy(() -> issue.handle(command(UUID.randomUUID(), session, seat)))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    @DisplayName("Hai luồng cùng phát vé cho một ghế từ hai đơn: đúng một thắng, đúng một vé hiệu lực")
    void hai_luong_cung_mot_ghe() throws Exception {
        for (int round = 0; round < 10; round++) {
            UUID seat = UUID.randomUUID();
            UUID session = UUID.randomUUID();

            List<Throwable> failures = raceTwo(
                    () -> issue.handle(command(UUID.randomUUID(), session, seat)),
                    () -> issue.handle(command(UUID.randomUUID(), session, seat)));

            assertThat(failures).as("vòng %d: đúng một bên thua", round).hasSize(1);
            assertThat(failures.get(0)).isInstanceOf(DuplicateKeyException.class);
            assertThat(activeTicketsOn(seat)).as("vòng %d", round).isEqualTo(1);
        }
    }

    private int activeTicketsOn(UUID seat) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM tickets WHERE session_seat_id = ? AND status <> 'REVOKED'", Integer.class, seat);
        return n == null ? 0 : n;
    }

    /** Một đơn một dòng cho mỗi ghế; order_item_id luôn mới nên chỉ unique theo ghế mới chặn được. */
    private static IssueTicketsHandler.Command command(UUID orderId, UUID session, UUID... seats) {
        List<SeatLine> lines = new ArrayList<>();
        int i = 0;
        for (UUID seat : seats) {
            lines.add(new SeatLine(UUID.randomUUID(), seat, "S-" + (++i), "A", "SEATED", String.valueOf(i), "Ve ngoi"));
        }
        return new IssueTicketsHandler.Command(
                orderId, session, UUID.randomUUID(), UUID.randomUUID(), "Nguoi Mua", lines);
    }

    /** Chạy hai việc xuất phát cùng lúc; trả về các ngoại lệ gốc của bên nào thất bại. */
    private static List<Throwable> raceTwo(Callable<?> first, Callable<?> second) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<?>> futures = new ArrayList<>();
            for (Callable<?> work : List.of(first, second)) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return work.call();
                }));
            }
            ready.await(10, TimeUnit.SECONDS);
            go.countDown();

            List<Throwable> failures = new ArrayList<>();
            for (Future<?> f : futures) {
                try {
                    f.get(30, TimeUnit.SECONDS);
                } catch (ExecutionException e) {
                    failures.add(e.getCause());
                }
            }
            return failures;
        } finally {
            pool.shutdownNow();
        }
    }
}
