// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexaticket.inventory.application.command.ExpireReservationsJob;
import com.nexaticket.inventory.application.command.PlaceHoldHandler;
import com.nexaticket.inventory.application.command.ReserveSeatsHandler;
import com.nexaticket.inventory.application.command.SettleReservationHandler;
import com.nexaticket.inventory.support.InventoryFixture;
import com.nexaticket.inventory.support.InventoryTestBase;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * G2 — đặt chỗ có hạn: Ordering chết giữa "ghế đã RESERVED" và "đơn đã được ghi" không còn để ghế
 * kẹt vĩnh viễn. Chạy với PostgreSQL thật vì thứ cần chứng minh nằm ở câu SQL ({@code expires_at},
 * điều kiện {@code status = 'RESERVED'}) và ràng buộc CHECK của {@code EXPIRED}.
 */
class ReservationExpiryIT extends InventoryTestBase {

    @Autowired
    PlaceHoldHandler placeHold;

    @Autowired
    ReserveSeatsHandler reserveSeats;

    @Autowired
    SettleReservationHandler settle;

    @Autowired
    ExpireReservationsJob expireReservations;

    @Autowired
    InventoryFixture fixture;

    @Autowired
    JdbcTemplate jdbc;

    /** Giữ chỗ rồi đặt chỗ — đúng điểm mà Ordering "chết" ngay sau đó. */
    private UUID reserve(InventoryFixture.Session session, UUID user) {
        var hold = placeHold.handle(
                new PlaceHoldHandler.Command(session.id(), user, session.seatIds(), List.of(), List.of()));
        UUID orderId = UUID.randomUUID();
        reserveSeats.handle(new ReserveSeatsHandler.Command(orderId, hold.holdId(), user));
        return orderId;
    }

    private void makeOverdue(UUID orderId) {
        jdbc.update(
                "UPDATE seat_reservations SET expires_at = now() - interval '1 minute' WHERE order_id = ?", orderId);
    }

    private String statusOf(UUID orderId) {
        return jdbc.queryForObject("SELECT status FROM seat_reservations WHERE order_id = ?", String.class, orderId);
    }

    @Test
    @DisplayName("Đặt chỗ mới luôn mang hạn trong tương lai — không còn RESERVED vĩnh viễn")
    void dat_cho_moi_co_han() {
        var session = fixture.materialize(2, 0);
        UUID orderId = reserve(session, UUID.randomUUID());

        Boolean hasFutureExpiry = jdbc.queryForObject(
                "SELECT expires_at > now() FROM seat_reservations WHERE order_id = ?", Boolean.class, orderId);

        assertThat(hasFutureExpiry).isTrue();
    }

    @Test
    @DisplayName("Quá hạn mà vẫn RESERVED: ghế về AVAILABLE, hạn mức của khách được trả, trạng thái EXPIRED")
    void qua_han_thi_nha_ghe() {
        var session = fixture.materialize(2, 0);
        UUID orderId = reserve(session, UUID.randomUUID());
        assertThat(fixture.countByStatus(session.id(), "RESERVED")).isEqualTo(2);
        makeOverdue(orderId);

        assertThat(expireReservations.runOnce()).isGreaterThanOrEqualTo(1);

        assertThat(statusOf(orderId)).isEqualTo("EXPIRED");
        assertThat(fixture.countByStatus(session.id(), "AVAILABLE")).isEqualTo(2);
        assertThat(fixture.countByStatus(session.id(), "RESERVED")).isZero();
        assertThat(fixture.countHolders(session.id())).isZero();
    }

    @Test
    @DisplayName("Chưa tới hạn: không đụng tới")
    void chua_toi_han_thi_giu_nguyen() {
        var session = fixture.materialize(2, 0);
        UUID orderId = reserve(session, UUID.randomUUID());

        expireReservations.runOnce();

        assertThat(statusOf(orderId)).isEqualTo("RESERVED");
        assertThat(fixture.countByStatus(session.id(), "RESERVED")).isEqualTo(2);
    }

    @Test
    @DisplayName("Đã chốt bán (SETTLED) thì quá hạn cũng KHÔNG nhả: ghế đã bán không được quay lại kho")
    void da_ban_thi_khong_nha() {
        var session = fixture.materialize(2, 0);
        UUID orderId = reserve(session, UUID.randomUUID());
        assertThat(settle.settle(orderId)).isTrue();
        makeOverdue(orderId);

        expireReservations.runOnce();

        assertThat(statusOf(orderId)).isEqualTo("SETTLED");
        assertThat(fixture.countByStatus(session.id(), "SOLD")).isEqualTo(2);
    }

    @Test
    @DisplayName("Chạy hai lần liên tiếp: lần hai không làm gì (idempotent)")
    void chay_hai_lan_la_idempotent() {
        var session = fixture.materialize(2, 0);
        UUID orderId = reserve(session, UUID.randomUUID());
        makeOverdue(orderId);

        expireReservations.runOnce();
        int second = expireReservations.runOnce();

        assertThat(second).isZero();
        assertThat(statusOf(orderId)).isEqualTo("EXPIRED");
        assertThat(fixture.countByStatus(session.id(), "AVAILABLE")).isEqualTo(2);
    }
}
