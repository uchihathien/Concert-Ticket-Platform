// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.domain;

import static com.nexaticket.ordering.support.OrderFixtures.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexaticket.ordering.domain.model.Order;
import com.nexaticket.ordering.domain.model.OrderStatus;
import com.nexaticket.ordering.support.OrderFixtures;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Hai chuyển trạng thái mới của epic hoàn tiền: {@code markRefunded} và {@code markPaidFromSuspense}.
 *
 * <p>Hai câu hỏi mà mỗi test ở đây trả lời: trạng thái nào được vào, và gọi lặp có làm đổi gì không. Lần gọi
 * lặp trả {@code false} là thứ chặn một sự kiện {@code order.refunded} thứ hai phát ra từ cùng một đơn.
 */
class OrderRefundStateTest {

    private static final UUID USER = UUID.randomUUID();
    private static final Instant LATER = NOW.plusSeconds(3_600);
    private static final Instant MUCH_LATER = NOW.plusSeconds(7_200);

    @Nested
    @DisplayName("Hoàn tiền (markRefunded)")
    class MarkRefunded {

        @Test
        @DisplayName("Đơn PAID → REFUNDED: ghi mốc + lý do, GIỮ NGUYÊN paidAt (sổ cái tham chiếu mốc đó)")
        void paid_sang_refunded() {
            Order order = OrderFixtures.inStatus(OrderStatus.PAID, USER);
            Instant paidAt = order.paidAt();

            assertThat(order.markRefunded(LATER, "Không đi được")).isTrue();

            assertThat(order.status()).isEqualTo(OrderStatus.REFUNDED);
            assertThat(order.refundedAt()).isEqualTo(LATER);
            assertThat(order.refundReason()).isEqualTo("Không đi được");
            assertThat(order.paidAt()).isEqualTo(paidAt);
        }

        @Test
        @DisplayName("Đơn MANUAL_REVIEW → REFUNDED: tiền vào đơn đã đóng được trả lại")
        void manual_review_sang_refunded() {
            Order order = OrderFixtures.inStatus(OrderStatus.MANUAL_REVIEW, USER);

            assertThat(order.markRefunded(LATER, "Thu nhầm")).isTrue();

            assertThat(order.status()).isEqualTo(OrderStatus.REFUNDED);
        }

        @Test
        @DisplayName("Gọi lặp: trả false, mốc và lý do của lần đầu giữ nguyên")
        void goi_lap_khong_doi_gi() {
            Order order = OrderFixtures.inStatus(OrderStatus.PAID, USER);
            order.markRefunded(LATER, "lần đầu");

            assertThat(order.markRefunded(MUCH_LATER, "lần hai")).isFalse();

            assertThat(order.refundedAt()).isEqualTo(LATER);
            assertThat(order.refundReason()).isEqualTo("lần đầu");
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(
                value = OrderStatus.class,
                names = {"AWAITING_PAYMENT", "EXPIRED", "CANCELLED"})
        @DisplayName("Đơn chưa từng thu tiền không thể hoàn — ném và giữ nguyên trạng thái")
        void don_chua_thu_tien(OrderStatus status) {
            Order order = OrderFixtures.inStatus(status, USER);

            assertThatThrownBy(() -> order.markRefunded(LATER, "x")).isInstanceOf(IllegalStateException.class);

            assertThat(order.status()).isEqualTo(status);
            assertThat(order.refundedAt()).isNull();
        }
    }

    @Nested
    @DisplayName("Xác nhận tiền treo (markPaidFromSuspense)")
    class MarkPaidFromSuspense {

        @ParameterizedTest(name = "{0}")
        @EnumSource(
                value = OrderStatus.class,
                names = {"MANUAL_REVIEW", "EXPIRED", "CANCELLED"})
        @DisplayName("Đơn đã đóng → PAID: ghi paidAt mới, xoá dấu vết đóng, nhớ khoản treo đã xác nhận")
        void dong_sang_paid(OrderStatus status) {
            Order order = OrderFixtures.inStatus(status, USER);
            UUID unmatched = UUID.randomUUID();

            assertThat(order.markPaidFromSuspense(LATER, unmatched)).isTrue();

            assertThat(order.status()).isEqualTo(OrderStatus.PAID);
            assertThat(order.paidAt()).isEqualTo(LATER);
            assertThat(order.closedAt()).isNull();
            assertThat(order.closeReason()).isNull();
            assertThat(order.resolvedUnmatchedId()).isEqualTo(unmatched);
        }

        @Test
        @DisplayName("Gọi lặp với CÙNG khoản treo: trả false, paidAt giữ nguyên (idempotent)")
        void goi_lap_cung_khoan() {
            Order order = OrderFixtures.inStatus(OrderStatus.MANUAL_REVIEW, USER);
            UUID unmatched = UUID.randomUUID();
            order.markPaidFromSuspense(LATER, unmatched);

            assertThat(order.markPaidFromSuspense(MUCH_LATER, unmatched)).isFalse();

            assertThat(order.paidAt()).isEqualTo(LATER);
        }

        @Test
        @DisplayName("Đơn đã PAID nhờ khoản treo này, nay nhận khoản KHÁC: ném — không để hai khoản cùng 'trả' một đơn")
        void khoan_khac_cho_don_da_paid() {
            Order order = OrderFixtures.inStatus(OrderStatus.MANUAL_REVIEW, USER);
            order.markPaidFromSuspense(LATER, UUID.randomUUID());

            assertThatThrownBy(() -> order.markPaidFromSuspense(MUCH_LATER, UUID.randomUUID()))
                    .isInstanceOf(IllegalStateException.class);
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(
                value = OrderStatus.class,
                names = {"AWAITING_PAYMENT", "REFUNDED"})
        @DisplayName("Đơn còn chờ thanh toán (đi đường webhook thường) hoặc đã hoàn: ném, giữ nguyên")
        void trang_thai_khong_hop_le(OrderStatus status) {
            Order order = OrderFixtures.inStatus(status, USER);

            assertThatThrownBy(() -> order.markPaidFromSuspense(LATER, UUID.randomUUID()))
                    .isInstanceOf(IllegalStateException.class);

            assertThat(order.status()).isEqualTo(status);
        }
    }
}
