// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.application.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nexaticket.ordering.application.OrderingErrorCode;
import com.nexaticket.ordering.application.command.FlagOrderForReviewHandler.Outcome;
import com.nexaticket.ordering.domain.model.Order;
import com.nexaticket.ordering.domain.model.OrderStatus;
import com.nexaticket.ordering.domain.port.OrderRepository;
import com.nexaticket.ordering.support.OrderFixtures;
import com.nexaticket.platform.web.error.ApiException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * payment-service báo một khoản tiền không khớp: đưa đơn vào đối soát tay, <b>không bao giờ phát vé</b>
 * và không động tới đơn đã PAID/REFUNDED.
 */
class FlagOrderForReviewHandlerTest {

    private static final Instant NOW = Instant.parse("2026-09-08T10:20:00Z");
    private static final String REASON = "Chuyển 2.999.999đ nhưng đơn cần 3.000.000đ";

    private OrderRepository orders;
    private FlagOrderForReviewHandler handler;

    @BeforeEach
    void setUp() {
        orders = mock(OrderRepository.class);
        when(orders.updateStatus(any(), any())).thenReturn(true);
        handler = new FlagOrderForReviewHandler(orders, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private Order stored(Order order) {
        when(orders.findById(order.id())).thenReturn(Optional.of(order));
        return order;
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(
            value = OrderStatus.class,
            names = {"AWAITING_PAYMENT", "EXPIRED", "CANCELLED"})
    @DisplayName(
            "Đơn chờ tiền hoặc đã đóng: FLAGGED, ghi có điều kiện theo trạng thái cũ, lý do nằm trong close_reason")
    void danh_dau_doi_soat(OrderStatus before) {
        Order order = stored(OrderFixtures.inStatus(before, UUID.randomUUID()));

        assertThat(handler.handle(order.id(), REASON)).isEqualTo(Outcome.FLAGGED);

        assertThat(order.status()).isEqualTo(OrderStatus.MANUAL_REVIEW);
        assertThat(order.paidAt()).isNull();
        assertThat(order.closedAt()).isEqualTo(NOW);
        assertThat(order.closeReason()).contains(before.name()).contains(REASON);
        // Ghi CÓ ĐIỀU KIỆN: chỉ đổi khi đơn trong DB vẫn ở trạng thái vừa đọc.
        verify(orders).updateStatus(order, before);
    }

    @Test
    @DisplayName("Đơn đã MANUAL_REVIEW (job đối soát gọi lại): ALREADY_FLAGGED, không ghi lại")
    void goi_lai_thi_khong_ghi() {
        Order order = stored(OrderFixtures.inStatus(OrderStatus.MANUAL_REVIEW, UUID.randomUUID()));

        assertThat(handler.handle(order.id(), REASON)).isEqualTo(Outcome.ALREADY_FLAGGED);

        verify(orders, never()).updateStatus(any(), any());
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(
            value = OrderStatus.class,
            names = {"PAID", "REFUNDED"})
    @DisplayName("Đơn đã PAID/REFUNDED: NOT_APPLICABLE, KHÔNG đẩy sang MANUAL_REVIEW, không ghi")
    void don_da_tra_thi_khong_dong_vao(OrderStatus status) {
        Order order = stored(OrderFixtures.inStatus(status, UUID.randomUUID()));

        assertThat(handler.handle(order.id(), REASON)).isEqualTo(Outcome.NOT_APPLICABLE);

        assertThat(order.status()).isEqualTo(status);
        verify(orders, never()).updateStatus(any(), any());
    }

    @Test
    @DisplayName("Lý do trống: vẫn đánh dấu, ghi chú nói rõ không rõ lý do thay vì null")
    void ly_do_trong() {
        Order order = stored(OrderFixtures.awaiting(UUID.randomUUID()));

        assertThat(handler.handle(order.id(), "  ")).isEqualTo(Outcome.FLAGGED);

        assertThat(order.closeReason()).contains("không rõ lý do");
    }

    @Test
    @DisplayName("Lý do dài bất thường bị cắt ở 300 ký tự — không làm vỡ cột báo cáo")
    void ly_do_qua_dai() {
        Order order = stored(OrderFixtures.awaiting(UUID.randomUUID()));

        handler.handle(order.id(), "x".repeat(5_000));

        assertThat(order.closeReason()).hasSize(300);
    }

    // ---- Cuộc đua: trạng thái đơn đổi giữa lúc đọc và lúc ghi ------------------------------

    @Test
    @DisplayName("Job hết hạn đóng đơn giữa lúc đọc và ghi: ghi 0 dòng, đọc lại EXPIRED, rồi FLAGGED từ EXPIRED")
    void thua_job_het_han() {
        Order awaiting = OrderFixtures.awaiting(UUID.randomUUID());
        Order expiredNow = OrderFixtures.inStatus(OrderStatus.EXPIRED, UUID.randomUUID());
        when(orders.findById(awaiting.id())).thenReturn(Optional.of(awaiting), Optional.of(expiredNow));
        when(orders.updateStatus(awaiting, OrderStatus.AWAITING_PAYMENT)).thenReturn(false);

        assertThat(handler.handle(awaiting.id(), REASON)).isEqualTo(Outcome.FLAGGED);

        assertThat(expiredNow.status()).isEqualTo(OrderStatus.MANUAL_REVIEW);
        verify(orders).updateStatus(expiredNow, OrderStatus.EXPIRED);
    }

    @Test
    @DisplayName("Webhook xác nhận ĐỦ tiền thắng cuộc đua (đơn thành PAID): đọc lại thấy PAID → NOT_APPLICABLE, giữ vé")
    void thua_webhook_thanh_toan_du() {
        Order awaiting = OrderFixtures.awaiting(UUID.randomUUID());
        Order paidNow = OrderFixtures.inStatus(OrderStatus.PAID, UUID.randomUUID());
        when(orders.findById(awaiting.id())).thenReturn(Optional.of(awaiting), Optional.of(paidNow));
        when(orders.updateStatus(awaiting, OrderStatus.AWAITING_PAYMENT)).thenReturn(false);

        assertThat(handler.handle(awaiting.id(), REASON)).isEqualTo(Outcome.NOT_APPLICABLE);

        // Đơn đã PAID và vé đang được phát: đánh dấu đối soát lúc này là cắt ngang chính việc đó.
        assertThat(paidNow.status()).isEqualTo(OrderStatus.PAID);
        verify(orders, times(1)).updateStatus(any(), any());
    }

    @Test
    @DisplayName("Ghi thua mãi: dừng bằng 409 ORDER_STATE_CONFLICT thay vì lặp vô hạn")
    void thua_mai_thi_409() {
        Order awaiting = OrderFixtures.awaiting(UUID.randomUUID());
        when(orders.findById(awaiting.id()))
                .thenAnswer(
                        inv -> Optional.of(OrderFixtures.inStatus(OrderStatus.AWAITING_PAYMENT, UUID.randomUUID())));
        when(orders.updateStatus(any(), any())).thenReturn(false);

        assertThatThrownBy(() -> handler.handle(awaiting.id(), REASON))
                .isInstanceOf(ApiException.class)
                .satisfies(e ->
                        assertThat(((ApiException) e).errorCode()).isEqualTo(OrderingErrorCode.ORDER_STATE_CONFLICT));
    }

    @Test
    @DisplayName("Đơn không tồn tại: 404 ORDER_NOT_FOUND")
    void don_khong_ton_tai() {
        UUID missing = UUID.randomUUID();
        when(orders.findById(missing)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> handler.handle(missing, REASON))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        e -> assertThat(((ApiException) e).errorCode()).isEqualTo(OrderingErrorCode.ORDER_NOT_FOUND));
    }
}
