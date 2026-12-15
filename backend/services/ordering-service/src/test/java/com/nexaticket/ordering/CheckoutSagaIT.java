// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexaticket.ordering.application.command.CompensationSweeper;
import com.nexaticket.ordering.application.command.OrderTransactions;
import com.nexaticket.ordering.application.command.PlaceOrderHandler;
import com.nexaticket.ordering.domain.model.CheckoutSaga;
import com.nexaticket.ordering.domain.model.SagaStatus;
import com.nexaticket.ordering.domain.port.CheckoutSagaRepository;
import com.nexaticket.ordering.domain.port.OrderRepository;
import com.nexaticket.ordering.support.FakeRemoteServices;
import com.nexaticket.ordering.support.OrderingTestBase;
import com.nexaticket.platform.web.error.ApiException;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Saga checkout và ba lớp bù trừ (sagas.md §2).
 *
 * <p>Phần đáng test nhất của service này không phải đường thành công — nó chỉ là bốn lời gọi nối
 * nhau. Đáng test là <b>các đường hỏng</b>: mỗi lần một service ngoài không trả lời, ghế phải quay
 * về trạng thái bán được, nếu không mỗi sự cố mạng sẽ ăn mất một ít tồn kho vĩnh viễn.
 */
class CheckoutSagaIT extends OrderingTestBase {

    @Autowired
    PlaceOrderHandler placeOrder;

    @Autowired
    CompensationSweeper sweeper;

    @Autowired
    OrderRepository orders;

    @Autowired
    CheckoutSagaRepository sagas;

    @Autowired
    FakeRemoteServices.FakeInventory inventory;

    @Autowired
    FakeRemoteServices.FakePayment payment;

    @Autowired
    FakeRemoteServices.FakePricing pricing;

    @Autowired
    org.springframework.jdbc.core.JdbcTemplate jdbc;

    @BeforeEach
    void resetFakes() {
        // Container Postgres được dùng lại giữa các lần chạy, và claimCompensationPending chỉ lấy 50
        // saga cũ nhất: saga treo do các ca trước (hay lần chạy trước) để lại sẽ đẩy saga của ca hiện
        // tại ra khỏi lô, khiến test đỏ chập chờn theo số lần đã chạy. Chỉ dọn hai trạng thái "chưa xong".
        jdbc.update("DELETE FROM checkout_sagas WHERE status IN ('STARTED', 'COMPENSATION_PENDING')");
        inventory.reserveTimesOut = false;
        inventory.refuseWithCode = null;
        inventory.cancelFails = false;
        inventory.cancelledOrders.clear();
        inventory.reserveCalls.set(0);
        inventory.seatCount = 2;
        inventory.seatPriceVnd = 1_500_000L;
        payment.openFails = false;
        payment.cancelledIntents.clear();
        pricing.commissionBps = 500;
        pricing.discountVnd = 0;
        pricing.promotionInvalid = false;
        pricing.timesOut = false;
    }

    @Test
    @DisplayName("Đường thành công: đơn 2 vé × 1.500.000, hoa hồng 5% = 150.000")
    void duong_thanh_cong() {
        var result = placeOrder.handle(new PlaceOrderHandler.Command(UUID.randomUUID(), UUID.randomUUID(), null));

        assertThat(result.totalVnd()).isEqualTo(3_000_000);
        assertThat(result.paymentReference()).startsWith("NT");
        assertThat(result.vietQrPayload()).isNotBlank();
        // Đường chính để khách trả tiền (ADR-0016). Thiếu nó thì màn hình thanh toán chỉ còn mã QR, và
        // phần lớn khách không đi tiếp được — một lỗi im lặng ở đúng bước cuối của luồng mua vé.
        assertThat(result.checkoutUrl()).startsWith("https://pay.payos.vn/");

        var order = orders.findById(result.orderId()).orElseThrow();
        // Đọc lại từ database, không chỉ từ Result: cột checkout_url của V0101 phải thật sự được ghi và
        // đọc lại được. Một tên cột sai chỉ đổ ở runtime.
        assertThat(order.checkoutUrl()).isEqualTo(result.checkoutUrl());
        assertThat(order.items()).hasSize(2);
        assertThat(order.commission().amountVnd()).isEqualTo(150_000);
        assertThat(sagas.findByOrderId(result.orderId()).orElseThrow().status()).isEqualTo(SagaStatus.COMPLETED);
    }

    @Test
    @DisplayName("Payment không phản hồi: chỗ đã đặt phải được nhả, saga COMPENSATED")
    void payment_hong_thi_nha_cho() {
        payment.openFails = true;

        assertThat(codeOf(() ->
                        placeOrder.handle(new PlaceOrderHandler.Command(UUID.randomUUID(), UUID.randomUUID(), null))))
                .isEqualTo("CHECKOUT_UNAVAILABLE");

        assertThat(inventory.cancelledOrders).hasSize(1);
        var saga = sagas.findByOrderId(inventory.cancelledOrders.get(0)).orElseThrow();
        assertThat(saga.status()).isEqualTo(SagaStatus.COMPENSATED);
    }

    @Test
    @DisplayName("Inventory từ chối vì nghiệp vụ: KHÔNG bù trừ, vì nó chưa đổi gì")
    void inventory_tu_choi_thi_khong_bu_tru() {
        inventory.refuseWithCode = "HOLD_EXPIRED";

        assertThat(codeOf(() ->
                        placeOrder.handle(new PlaceOrderHandler.Command(UUID.randomUUID(), UUID.randomUUID(), null))))
                .isEqualTo("HOLD_EXPIRED");

        // Gọi cancelReservation ở đây là thừa và có thể nhả nhầm chỗ của đơn khác.
        assertThat(inventory.cancelledOrders).isEmpty();
    }

    @Test
    @DisplayName("Mã khuyến mãi sai: nhả chỗ đã đặt rồi mới trả lỗi")
    void khuyen_mai_sai_thi_van_nha_cho() {
        pricing.promotionInvalid = true;

        assertThat(codeOf(() ->
                        placeOrder.handle(new PlaceOrderHandler.Command(UUID.randomUUID(), UUID.randomUUID(), "SAI"))))
                .isEqualTo("PROMOTION_INVALID");

        // Chỗ đã RESERVED ở bước trước, nên lần này BẮT BUỘC phải bù trừ.
        assertThat(inventory.cancelledOrders).hasSize(1);
    }

    @Test
    @DisplayName("Bù trừ cũng hỏng: saga vào COMPENSATION_PENDING, job quét dọn nốt")
    void bu_tru_hong_thi_job_quet_don_not() {
        payment.openFails = true;
        inventory.cancelFails = true;
        UUID holdId = UUID.randomUUID();

        assertThatThrownBy(() -> placeOrder.handle(new PlaceOrderHandler.Command(holdId, UUID.randomUUID(), null)))
                .isInstanceOf(ApiException.class);

        // Lưới thứ nhất hỏng — saga chờ lưới thứ hai.
        // Lọc theo holdId vì các lớp test dùng chung một database: đếm toàn cục sẽ vô tình
        // đụng saga do test khác để lại và biến test này thành phụ thuộc thứ tự chạy.
        var mine = sagas.claimCompensationPending(java.time.Instant.now(), 50).stream()
                .filter(saga -> saga.holdId().equals(holdId))
                .toList();
        assertThat(mine).hasSize(1);
        assertThat(mine.get(0).status()).isEqualTo(SagaStatus.COMPENSATION_PENDING);

        // Đẩy lùi updated_at để vượt backoff 30 giây, thay vì thật sự chờ 30 giây trong test.
        // Chính backoff đó là thứ test kế bên khẳng định, nên không thể bỏ nó đi cho tiện.
        jdbc.update(
                "UPDATE checkout_sagas SET updated_at = now() - interval '5 minutes' WHERE order_id = ?",
                mine.get(0).orderId());

        // Inventory sống lại, job quét bù trừ thành công.
        inventory.cancelFails = false;
        sweeper.runOnce();

        assertThat(inventory.cancelledOrders).contains(mine.get(0).orderId());
        assertThat(sagas.findByOrderId(mine.get(0).orderId()).orElseThrow().status())
                .isEqualTo(SagaStatus.COMPENSATED);
    }

    @Test
    @DisplayName("Job quét chờ một nhịp trước khi thử lại, không đập liên tục vào service đang hỏng")
    void job_quet_cho_mot_nhip() {
        payment.openFails = true;
        inventory.cancelFails = true;
        UUID holdId = UUID.randomUUID();
        assertThatThrownBy(() -> placeOrder.handle(new PlaceOrderHandler.Command(holdId, UUID.randomUUID(), null)))
                .isInstanceOf(ApiException.class);

        // Mọi saga đang chờ đều vừa hỏng trong vài giây qua, chưa cái nào đủ backoff 30 giây.
        assertThat(sweeper.runOnce()).isZero();
        assertThat(sagas.claimCompensationPending(java.time.Instant.now(), 50))
                .anyMatch(saga -> saga.holdId().equals(holdId));
    }

    @Test
    @DisplayName("Bấm thanh toán hai lần cùng một lần giữ chỗ: chỉ một đơn, trả lại đúng mã QR cũ")
    void bam_hai_lan_chi_mot_don() {
        UUID holdId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        var first = placeOrder.handle(new PlaceOrderHandler.Command(holdId, userId, null));
        var second = placeOrder.handle(new PlaceOrderHandler.Command(holdId, userId, null));

        assertThat(second.orderId()).isEqualTo(first.orderId());
        assertThat(second.vietQrPayload()).isEqualTo(first.vietQrPayload());
        // Link payOS cũng phải là link CŨ, không phải link mới. Với payOS mỗi link có một tài khoản ảo
        // riêng, nên sinh lại không chỉ đổi URL mà đổi cả tài khoản nhận tiền — và tiền đã chuyển vào
        // tài khoản cũ sẽ không khớp đơn nào.
        assertThat(second.checkoutUrl()).isEqualTo(first.checkoutUrl());
        // Lần thứ hai không được gọi lại Inventory: nó sẽ đặt chỗ thêm một lần nữa.
        assertThat(inventory.reserveCalls.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("Giảm giá chia xuống dòng, phần dư dồn vào dòng cuối để tổng không lệch")
    void giam_gia_chia_xuong_dong_khong_lech_dong_nao() {
        inventory.seatCount = 3;
        inventory.seatPriceVnd = 1_000_000L;
        pricing.discountVnd = 10_000L; // 10.000 chia 3 không hết

        var result = placeOrder.handle(new PlaceOrderHandler.Command(UUID.randomUUID(), UUID.randomUUID(), "GIAM"));
        var order = orders.findById(result.orderId()).orElseThrow();

        assertThat(order.discount().amountVnd()).isEqualTo(10_000);
        assertThat(result.totalVnd()).isEqualTo(3_000_000 - 10_000);
    }

    // ---------------------------------------------------------------------------------------------
    // G2 — saga kẹt ở STARTED: tiến trình chết giữa "ghế đã RESERVED" và "đơn đã được ghi"
    // ---------------------------------------------------------------------------------------------

    @Autowired
    OrderTransactions orderTx;

    /** Một saga mà tiến trình đã chết ngay sau bước đặt chỗ: cờ ghế đã bật, chưa có đơn nào. */
    private UUID deadSaga(boolean seatsReserved, boolean intentOpen, String idleFor) {
        UUID orderId = UUID.randomUUID();
        CheckoutSaga saga = CheckoutSaga.start(orderId, UUID.randomUUID(), UUID.randomUUID());
        sagas.save(saga);
        if (seatsReserved) {
            saga.seatsReserved();
        }
        if (intentOpen) {
            saga.paymentIntentOpened();
        }
        sagas.update(saga);
        // Cho nó "nằm yên" lâu, thay vì thật sự chờ.
        jdbc.update(
                "UPDATE checkout_sagas SET updated_at = now() - CAST(? AS interval) WHERE order_id = ?",
                idleFor,
                orderId);
        return orderId;
    }

    @Test
    @DisplayName("G2: saga STARTED nằm yên quá hạn bị nhận, ghế và intent được nhả, saga COMPENSATED")
    void saga_started_qua_han_duoc_don() {
        UUID dead = deadSaga(true, true, "10 minutes");

        sweeper.runOnce();

        assertThat(inventory.cancelledOrders).contains(dead);
        assertThat(payment.cancelledIntents).contains(dead);
        assertThat(sagas.findByOrderId(dead).orElseThrow().status()).isEqualTo(SagaStatus.COMPENSATED);
    }

    @Test
    @DisplayName("G2: saga STARTED còn mới (tiến trình khác đang chạy) KHÔNG bị đụng tới")
    void saga_started_con_moi_khong_bi_dung() {
        UUID alive = deadSaga(true, true, "5 seconds");

        sweeper.runOnce();

        assertThat(inventory.cancelledOrders).doesNotContain(alive);
        assertThat(sagas.findByOrderId(alive).orElseThrow().status()).isEqualTo(SagaStatus.STARTED);
    }

    @Test
    @DisplayName("G2: inventory chết lúc quét thì saga ở COMPENSATION_PENDING, lượt sau dọn nốt")
    void saga_started_inventory_chet_thi_lan_sau_don_not() {
        UUID dead = deadSaga(true, false, "10 minutes");
        inventory.cancelFails = true;

        sweeper.runOnce();

        assertThat(sagas.findByOrderId(dead).orElseThrow().status()).isEqualTo(SagaStatus.COMPENSATION_PENDING);

        inventory.cancelFails = false;
        jdbc.update("UPDATE checkout_sagas SET updated_at = now() - interval '5 minutes' WHERE order_id = ?", dead);
        sweeper.runOnce();

        assertThat(inventory.cancelledOrders).contains(dead);
        assertThat(sagas.findByOrderId(dead).orElseThrow().status()).isEqualTo(SagaStatus.COMPENSATED);
    }

    @Test
    @DisplayName("G2: nhận saga là nguyên tử — nhận hai lần liên tiếp, lần hai không thấy lại saga đó")
    void nhan_saga_la_nguyen_tu() {
        UUID dead = deadSaga(true, false, "10 minutes");

        var first = sagas.claimStaleStarted(java.time.Instant.now().minusSeconds(120), 50, "test");
        var second = sagas.claimStaleStarted(java.time.Instant.now().minusSeconds(120), 50, "test");

        assertThat(first).extracting(CheckoutSaga::orderId).contains(dead);
        assertThat(first).allSatisfy(s -> assertThat(s.status()).isEqualTo(SagaStatus.COMPENSATION_PENDING));
        assertThat(second).extracting(CheckoutSaga::orderId).doesNotContain(dead);
    }

    @Test
    @DisplayName("G2: tiến trình gốc đến muộn sau khi job quét đã nhận saga KHÔNG ghi được đơn (rollback)")
    void tien_trinh_den_muon_khong_ghi_duoc_don() {
        UUID orderId = UUID.randomUUID();
        CheckoutSaga lateSaga = CheckoutSaga.start(orderId, UUID.randomUUID(), UUID.randomUUID());
        sagas.save(lateSaga);
        lateSaga.seatsReserved();
        sagas.update(lateSaga);
        jdbc.update("UPDATE checkout_sagas SET updated_at = now() - interval '10 minutes' WHERE order_id = ?", orderId);

        // Job quét nhận saga (coi như đã chết) — database giờ là COMPENSATION_PENDING.
        sweeper.runOnce();

        // Tiến trình gốc, chỉ chậm chứ chưa chết, tới bước ghi đơn.
        var late = com.nexaticket.ordering.support.OrderFixtures.awaiting(UUID.randomUUID());
        assertThatThrownBy(() -> orderTx.persistOrder(late, lateSaga))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("không còn ở STARTED");

        // Transaction rollback: không có đơn nào nằm trên ghế đã bị nhả.
        assertThat(orders.findById(late.id())).isEmpty();
        assertThat(sagas.findByOrderId(orderId).orElseThrow().status()).isNotEqualTo(SagaStatus.COMPLETED);
    }

    private static String codeOf(Runnable action) {
        try {
            action.run();
            return null;
        } catch (ApiException e) {
            return e.errorCode().code();
        }
    }
}
