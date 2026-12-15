// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexaticket.inventory.application.command.ExpireHoldsJob;
import com.nexaticket.inventory.application.command.PlaceHoldHandler;
import com.nexaticket.inventory.application.command.ReleaseHoldHandler;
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
 * Các đường nhả chỗ phải trả lại hạn mức của khách (ADR-1014, mục "Tiêu cực phải chấp nhận").
 *
 * <p>ADR đòi <b>bốn</b> đường — khách tự bỏ, giữ chỗ hết hạn, huỷ đơn, hoàn tiền — và cả bốn đều được kiểm
 * ở đây. Hoàn tiền đi qua {@code SettleReservationHandler.refund}, kèm đường giành lại ghế cho tiền treo
 * ({@code reclaim}).
 *
 * <p>Đây là chỗ dễ hỏng âm thầm nhất của thiết kế trần mua vé: {@code holder_user_id} phải được xoá
 * ở <b>mọi</b> đường quay về {@code AVAILABLE}. Quên một đường thì khách bị khoá hạn mức mà không
 * có lỗi nào được ghi ra — họ chỉ đơn giản là không mua được nữa.
 */
class SeatReleaseIT extends InventoryTestBase {

    @Autowired
    PlaceHoldHandler placeHold;

    @Autowired
    ReleaseHoldHandler releaseHold;

    @Autowired
    ReserveSeatsHandler reserveSeats;

    @Autowired
    SettleReservationHandler settleReservation;

    @Autowired
    ExpireHoldsJob expireHolds;

    @Autowired
    InventoryFixture fixture;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    @DisplayName("Đường 1 — khách tự bỏ giữ chỗ: chỗ về AVAILABLE, hạn mức trả lại")
    void duong_1_khach_tu_bo_giu_cho() {
        var session = fixture.materialize(2, 0);
        UUID user = UUID.randomUUID();
        var hold = placeHold.handle(command(session.id(), user, session.seatIds()));

        releaseHold.handle(hold.holdId(), user);

        assertThat(fixture.countByStatus(session.id(), "AVAILABLE")).isEqualTo(2);
        assertThat(fixture.countHolders(session.id())).isZero();
        assertThat(fixture.countActiveHoldItems(session.id())).isZero();
    }

    @Test
    @DisplayName("Đường 2 — giữ chỗ hết hạn: worker nhả chỗ")
    void duong_2_giu_cho_het_han() {
        var session = fixture.materialize(2, 0);
        UUID user = UUID.randomUUID();
        var hold = placeHold.handle(command(session.id(), user, session.seatIds()));

        fixture.expireHold(hold.holdId());

        assertThat(expireHolds.runOnce()).isEqualTo(1);

        assertThat(fixture.countByStatus(session.id(), "AVAILABLE")).isEqualTo(2);
        assertThat(fixture.countHolders(session.id())).isZero();
    }

    @Test
    @DisplayName("Đường 3 — huỷ đơn (saga bù trừ): chỗ đã RESERVED quay về AVAILABLE")
    void duong_3_huy_don() {
        var session = fixture.materialize(2, 0);
        UUID user = UUID.randomUUID();
        var hold = placeHold.handle(command(session.id(), user, session.seatIds()));
        UUID orderId = UUID.randomUUID();
        reserveSeats.handle(new ReserveSeatsHandler.Command(orderId, hold.holdId(), user));
        assertThat(fixture.countByStatus(session.id(), "RESERVED")).isEqualTo(2);

        settleReservation.cancel(orderId);

        assertThat(fixture.countByStatus(session.id(), "AVAILABLE")).isEqualTo(2);
        assertThat(fixture.countHolders(session.id())).isZero();
    }

    @Test
    @DisplayName("Đường 4 — hoàn tiền: cancel() vẫn không đụng được chỗ đã SOLD, refund() mới nhả và trả hạn mức")
    void duong_4_hoan_tien() {
        var session = fixture.materialize(2, 0);
        UUID user = UUID.randomUUID();
        var hold = placeHold.handle(command(session.id(), user, session.seatIds()));
        UUID orderId = UUID.randomUUID();
        reserveSeats.handle(new ReserveSeatsHandler.Command(orderId, hold.holdId(), user));
        settleReservation.settle(orderId);
        assertThat(fixture.countByStatus(session.id(), "SOLD")).isEqualTo(2);

        // cancel() lọc WHERE status = 'RESERVED' nên với đơn đã SETTLED nó trả 0 hàng: đường huỷ đơn chưa trả
        // tiền không bao giờ được phép nhả ghế của một đơn đã thu tiền.
        settleReservation.cancel(orderId);
        assertThat(fixture.countByStatus(session.id(), "SOLD")).isEqualTo(2);
        assertThat(fixture.countHolders(session.id())).isEqualTo(2);

        // Hoàn tiền là đường riêng, và nó phải xoá holder_user_id — quên thì khách được hoàn tiền vẫn bị giữ
        // hạn mức cho suất đó (ADR-1014).
        assertThat(settleReservation.refund(orderId)).isTrue();
        assertThat(fixture.countByStatus(session.id(), "AVAILABLE")).isEqualTo(2);
        assertThat(fixture.countHolders(session.id())).isZero();
        assertThat(reservationStatus(orderId)).isEqualTo("REFUNDED");
    }

    @Test
    @DisplayName("Hoàn tiền hai lần (sự kiện giao lại): lần hai KHÔNG nhả gì — ghế đã bán cho người khác giữ nguyên")
    void hoan_tien_idempotent_khong_nha_ghe_cua_nguoi_khac() {
        var session = fixture.materialize(2, 0);
        UUID user = UUID.randomUUID();
        var hold = placeHold.handle(command(session.id(), user, session.seatIds()));
        UUID orderId = UUID.randomUUID();
        reserveSeats.handle(new ReserveSeatsHandler.Command(orderId, hold.holdId(), user));
        settleReservation.settle(orderId);
        assertThat(settleReservation.refund(orderId)).isTrue();

        // Ghế vừa nhả được một khách khác giữ ngay.
        UUID other = UUID.randomUUID();
        placeHold.handle(command(session.id(), other, session.seatIds()));
        assertThat(fixture.countByStatus(session.id(), "HELD")).isEqualTo(2);

        // order.refunded giao lại: nhả lần hai sẽ lấy mất ghế của người khác.
        assertThat(settleReservation.refund(orderId)).isFalse();

        assertThat(fixture.countByStatus(session.id(), "HELD")).isEqualTo(2);
    }

    @Test
    @DisplayName("Hoàn tiền đơn không có đặt chỗ: false, không ném (consumer message không được nổ)")
    void hoan_tien_khong_co_dat_cho() {
        assertThat(settleReservation.refund(UUID.randomUUID())).isFalse();
    }

    @Test
    @DisplayName("Hoàn tiền đơn còn RESERVED (đơn MANUAL_REVIEW giữ ghế): nhả ghế và trả hạn mức")
    void hoan_tien_don_con_reserved() {
        var session = fixture.materialize(2, 0);
        UUID user = UUID.randomUUID();
        var hold = placeHold.handle(command(session.id(), user, session.seatIds()));
        UUID orderId = UUID.randomUUID();
        reserveSeats.handle(new ReserveSeatsHandler.Command(orderId, hold.holdId(), user));

        assertThat(settleReservation.refund(orderId)).isTrue();

        assertThat(fixture.countByStatus(session.id(), "AVAILABLE")).isEqualTo(2);
        assertThat(fixture.countHolders(session.id())).isZero();
    }

    @Test
    @DisplayName("Giành lại ghế (CONFIRM_PAID tiền treo): đơn đã bị huỷ, ghế còn trống → SOLD lại, gắn đúng khách")
    void giang_lai_ghe_khi_con_trong() {
        var session = fixture.materialize(2, 0);
        UUID user = UUID.randomUUID();
        var hold = placeHold.handle(command(session.id(), user, session.seatIds()));
        UUID orderId = UUID.randomUUID();
        reserveSeats.handle(new ReserveSeatsHandler.Command(orderId, hold.holdId(), user));
        settleReservation.cancel(orderId);
        assertThat(fixture.countByStatus(session.id(), "AVAILABLE")).isEqualTo(2);

        assertThat(settleReservation.reclaim(orderId)).isEqualTo(SettleReservationHandler.Reclaim.RECLAIMED);

        assertThat(fixture.countByStatus(session.id(), "SOLD")).isEqualTo(2);
        assertThat(fixture.countHolders(session.id())).isEqualTo(2);
        assertThat(reservationStatus(orderId)).isEqualTo("SETTLED");
        // Gọi lặp: đã SETTLED, không làm gì thêm.
        assertThat(settleReservation.reclaim(orderId)).isEqualTo(SettleReservationHandler.Reclaim.ALREADY_SETTLED);
    }

    @Test
    @DisplayName("Giành lại ghế all-or-nothing: một ghế đã bị người khác giữ → 409, KHÔNG ghế nào đổi trạng thái")
    void giang_lai_ghe_thieu_mot_ghe() {
        var session = fixture.materialize(2, 0);
        UUID user = UUID.randomUUID();
        var hold = placeHold.handle(command(session.id(), user, session.seatIds()));
        UUID orderId = UUID.randomUUID();
        reserveSeats.handle(new ReserveSeatsHandler.Command(orderId, hold.holdId(), user));
        settleReservation.cancel(orderId);

        // Người khác giữ đúng một ghế trong hai ghế vừa nhả.
        UUID other = UUID.randomUUID();
        placeHold.handle(command(session.id(), other, List.of(session.seatIds().get(0))));

        assertThatThrownBy(() -> settleReservation.reclaim(orderId))
                .isInstanceOfSatisfying(
                        com.nexaticket.platform.web.error.ApiException.class,
                        e -> assertThat(e.errorCode().code()).isEqualTo("SEAT_UNAVAILABLE"));
        // Ghế còn lại (chưa ai giữ) phải vẫn AVAILABLE: reclaim không để lại nửa đơn.
        assertThat(fixture.countByStatus(session.id(), "AVAILABLE")).isEqualTo(1);
        assertThat(reservationStatus(orderId)).isEqualTo("CANCELLED");
    }

    @Test
    @DisplayName("Đặt chỗ đã REFUNDED không bao giờ được hồi sinh bằng reclaim")
    void khong_hoi_sinh_dat_cho_da_hoan() {
        var session = fixture.materialize(2, 0);
        UUID user = UUID.randomUUID();
        var hold = placeHold.handle(command(session.id(), user, session.seatIds()));
        UUID orderId = UUID.randomUUID();
        reserveSeats.handle(new ReserveSeatsHandler.Command(orderId, hold.holdId(), user));
        settleReservation.settle(orderId);
        settleReservation.refund(orderId);

        assertThatThrownBy(() -> settleReservation.reclaim(orderId))
                .isInstanceOf(com.nexaticket.platform.web.error.ApiException.class);
        assertThat(fixture.countByStatus(session.id(), "AVAILABLE")).isEqualTo(2);
    }

    @Test
    @DisplayName("Đặt chỗ hai lần cùng orderId: idempotent, không nổ và không đổi trạng thái")
    void dat_cho_idempotent_theo_order() {
        var session = fixture.materialize(2, 0);
        UUID user = UUID.randomUUID();
        var hold = placeHold.handle(command(session.id(), user, session.seatIds()));
        UUID orderId = UUID.randomUUID();

        var first = reserveSeats.handle(new ReserveSeatsHandler.Command(orderId, hold.holdId(), user));
        var second = reserveSeats.handle(new ReserveSeatsHandler.Command(orderId, hold.holdId(), user));

        // So sánh cả bản ghi chứ không chỉ id: lần gọi thứ hai phải trả về đúng GIÁ và NHÃN của
        // lần đầu, vì Ordering cộng tổng tiền từ chính những giá đó.
        assertThat(second.seats()).containsExactlyInAnyOrderElementsOf(first.seats());
        assertThat(second.organizationId()).isEqualTo(first.organizationId());
        assertThat(fixture.countByStatus(session.id(), "RESERVED")).isEqualTo(2);
    }

    @Test
    @DisplayName("Không có đặt chỗ nào: bù trừ trả false chứ không ném")
    void bu_tru_don_khong_co_dat_cho() {
        // Saga ghi cờ "đã đặt chỗ" TRƯỚC khi gọi Inventory, nên nó bù trừ được một việc chưa từng
        // xảy ra. Ném ở đây đẩy saga vào COMPENSATION_PENDING vĩnh viễn — và với consumer message
        // thì còn tệ hơn: exception qua ranh giới @Transactional lồng nhau làm transaction thành
        // rollback-only, message bị giao lại mãi.
        assertThat(settleReservation.cancel(UUID.randomUUID())).isFalse();
        assertThat(settleReservation.settle(UUID.randomUUID())).isFalse();
    }

    @Test
    @DisplayName("Xác nhận thanh toán hai lần: chỉ bán một lần")
    void settle_idempotent() {
        var session = fixture.materialize(2, 0);
        UUID user = UUID.randomUUID();
        var hold = placeHold.handle(command(session.id(), user, session.seatIds()));
        UUID orderId = UUID.randomUUID();
        reserveSeats.handle(new ReserveSeatsHandler.Command(orderId, hold.holdId(), user));

        assertThat(settleReservation.settle(orderId)).isTrue();
        assertThat(settleReservation.settle(orderId)).isFalse();

        assertThat(fixture.countByStatus(session.id(), "SOLD")).isEqualTo(2);
    }

    private String reservationStatus(UUID orderId) {
        return jdbc.queryForObject("SELECT status FROM seat_reservations WHERE order_id = ?", String.class, orderId);
    }

    private static PlaceHoldHandler.Command command(UUID sessionId, UUID user, List<UUID> seatIds) {
        return new PlaceHoldHandler.Command(sessionId, user, seatIds, List.of(), List.of());
    }
}
