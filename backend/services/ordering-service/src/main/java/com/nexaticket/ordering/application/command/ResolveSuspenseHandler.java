// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.application.command;

import com.nexaticket.ordering.application.OrderingErrorCode;
import com.nexaticket.ordering.domain.model.Order;
import com.nexaticket.ordering.domain.model.OrderStatus;
import com.nexaticket.ordering.domain.port.InventoryPort;
import com.nexaticket.ordering.domain.port.OrderRepository;
import com.nexaticket.ordering.domain.port.RemoteCallException;
import com.nexaticket.platform.web.error.ApiException;
import java.time.Clock;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Phía Ordering của việc giải quyết một khoản tiền treo — payment-service gọi sau khi admin quyết định.
 *
 * <p>Hai quyết định có đơn đi kèm là việc của lớp này; quyết định REJECT (đóng treo, không hạch toán) không
 * đụng tới đơn nên không có ở đây.
 *
 * <h2>Xác nhận đã thu ({@link #confirmPaid})</h2>
 *
 * <p>Đơn đã đóng (MANUAL_REVIEW, hoặc EXPIRED/CANCELLED) → PAID. Thứ tự là cốt lõi và là lý do nó không nằm
 * trong một transaction:
 *
 * <ol>
 *   <li>Kiểm tiền khớp tổng đơn. Chỉ khớp <b>đúng</b>: thiếu thì khách chưa trả đủ, dư thì phần dư là một khoản
 *       tiền khác — cả hai là việc của hoàn tiền, không phải của "xác nhận".
 *   <li>Giành lại ghế ở Inventory (all-or-nothing). Ghế đã bán cho người khác ⇒ 409 {@code
 *       SEATS_NO_LONGER_AVAILABLE}: không thể phát vé, chỉ còn đường hoàn tiền.
 *   <li>Trong transaction: đơn → PAID có điều kiện + {@code order.paid} (outbox). Vé phát bằng đường thường.
 * </ol>
 *
 * <p>Nếu bước 3 hỏng sau bước 2 (mạng, commit), ghế đã được giành lại nhưng đơn chưa PAID. Lỗi trả về, payment
 * giữ nguyên khoản treo ở trạng thái đang xử lý và admin/job gọi lại: bước 2 idempotent, bước 3 làm nốt. Nếu thay
 * vì thế admin đổi ý sang hoàn tiền, consumer {@code order.review-refunded} của Inventory nhả ghế đã giành lại.
 *
 * <h2>Hoàn khoản treo ({@link #refundSuspense})</h2>
 *
 * <p>Chỉ đơn MANUAL_REVIEW chuyển REFUNDED. Sự kiện riêng {@code order.review-refunded}, vì đơn này chưa từng
 * PAID: không có vé để thu hồi, không bút toán N1 để đảo, và analytics chưa từng cộng nó.
 */
@Service
public class ResolveSuspenseHandler {

    private static final Logger log = LoggerFactory.getLogger(ResolveSuspenseHandler.class);

    private final OrderRepository orders;
    private final InventoryPort inventory;
    private final RefundTransactions tx;
    private final Clock clock;

    public ResolveSuspenseHandler(OrderRepository orders, InventoryPort inventory, RefundTransactions tx, Clock clock) {
        this.orders = orders;
        this.inventory = inventory;
        this.tx = tx;
        this.clock = clock;
    }

    public RefundTransactions.SuspenseOutcome confirmPaid(UUID orderId, UUID unmatchedPaymentId, long amountVnd) {
        Order order = orders.findById(orderId)
                .orElseThrow(() -> new ApiException(OrderingErrorCode.ORDER_NOT_FOUND, "Order not found"));

        if (order.status() == OrderStatus.PAID && unmatchedPaymentId.equals(order.resolvedUnmatchedId())) {
            return RefundTransactions.SuspenseOutcome.ALREADY_APPLIED;
        }
        if (order.total().amountVnd() != amountVnd) {
            throw new ApiException(
                    OrderingErrorCode.SUSPENSE_MISMATCH,
                    "Số tiền treo " + amountVnd + " đ khác tổng đơn "
                            + order.total().amountVnd()
                            + " đ — chỉ xác nhận được khoản khớp đúng, còn lại hãy hoàn tiền");
        }
        if (order.status() != OrderStatus.MANUAL_REVIEW
                && order.status() != OrderStatus.EXPIRED
                && order.status() != OrderStatus.CANCELLED) {
            throw new ApiException(
                    OrderingErrorCode.SUSPENSE_MISMATCH,
                    "Đơn đang " + order.status() + ", không thể xác nhận khoản tiền treo cho nó");
        }

        try {
            inventory.reclaimReservation(orderId);
        } catch (InventoryPort.SeatsUnavailableException e) {
            throw new ApiException(
                    OrderingErrorCode.SEATS_NO_LONGER_AVAILABLE,
                    "Ghế của đơn đã được bán cho người khác, không thể phát vé — hãy hoàn tiền");
        } catch (RemoteCallException e) {
            throw new ApiException(
                    OrderingErrorCode.CHECKOUT_UNAVAILABLE, "Chưa giành lại được ghế ở inventory-service, thử lại sau");
        }

        RefundTransactions.SuspenseOutcome outcome =
                tx.confirmFromSuspense(orderId, unmatchedPaymentId, clock.instant());
        log.warn(
                "TIỀN TREO → ĐÃ THU: đơn {} chuyển {} → PAID nhờ khoản treo {}",
                orderId,
                order.status(),
                unmatchedPaymentId);
        return outcome;
    }

    public RefundTransactions.SuspenseOutcome refundSuspense(UUID orderId, UUID unmatchedPaymentId, String reason) {
        RefundTransactions.SuspenseOutcome outcome =
                tx.refundFromSuspense(orderId, unmatchedPaymentId, reason, clock.instant());
        log.warn("TIỀN TREO → HOÀN: đơn {} kết cục {} (khoản treo {})", orderId, outcome, unmatchedPaymentId);
        return outcome;
    }
}
