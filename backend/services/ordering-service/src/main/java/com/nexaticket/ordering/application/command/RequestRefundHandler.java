// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.application.command;

import com.nexaticket.kernel.refund.RefundPolicy;
import com.nexaticket.ordering.application.OrderingErrorCode;
import com.nexaticket.ordering.domain.model.Order;
import com.nexaticket.ordering.domain.model.OrderStatus;
import com.nexaticket.ordering.domain.model.RefundRequest;
import com.nexaticket.ordering.domain.port.OrderRepository;
import com.nexaticket.ordering.domain.port.RefundGuardsPort;
import com.nexaticket.ordering.domain.port.RefundRequestRepository;
import com.nexaticket.ordering.domain.port.RemoteCallException;
import com.nexaticket.platform.web.error.ApiException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Khách gửi yêu cầu hoàn tiền và xem tiến độ.
 *
 * <p>Đây là <b>chốt từ chối</b>, không phải chốt chấp thuận: qua được các kiểm tra ở đây chỉ nghĩa là một dòng
 * {@code REQUESTED} được mở cho admin xem. Tiền chưa đi đâu, đơn vẫn PAID, vé vẫn dùng được cho tới khi admin duyệt.
 *
 * <p>Thứ tự kiểm cố ý đi từ rẻ tới đắt và từ "không bao giờ đúng" tới "có thể đổi": đơn của người khác (404) →
 * trạng thái đơn → yêu cầu đang mở (trả lại chính nó, idempotent) → chính sách + giờ diễn (qua mạng) → vé đã
 * soát (qua mạng).
 *
 * <p>Chính sách lấy từ {@link RefundPolicy} dùng chung với trợ lý ai-chatbox — một luật, hai nơi dùng, không
 * thể lệch nhau. Sự kiện chưa khai chính sách thì mở yêu cầu cho admin xem (cùng hành vi với chatbox), nhưng chốt
 * giờ diễn và chốt vé đã soát vẫn áp.
 */
@Service
public class RequestRefundHandler {

    private final OrderRepository orders;
    private final RefundRequestRepository requests;
    private final RefundGuardsPort guards;
    private final RefundTransactions tx;
    private final Clock clock;

    public RequestRefundHandler(
            OrderRepository orders,
            RefundRequestRepository requests,
            RefundGuardsPort guards,
            RefundTransactions tx,
            Clock clock) {
        this.orders = orders;
        this.requests = requests;
        this.guards = guards;
        this.tx = tx;
        this.clock = clock;
    }

    /**
     * @param idempotencyKey khoá của client; gọi lại cùng khoá trả đúng yêu cầu đã tạo
     * @throws ApiException 404 đơn không phải của người này; 409 {@code REFUND_NOT_ELIGIBLE} /
     *     {@code REFUND_BLOCKED_CHECKED_IN}; 503 {@code REFUND_CHECK_UNAVAILABLE} khi không hỏi được service khác
     */
    public RefundRequestView handle(UUID orderId, UUID userId, String reason, String idempotencyKey) {
        return RefundRequestView.of(process(orderId, userId, reason, idempotencyKey));
    }

    private RefundRequest process(UUID orderId, UUID userId, String reason, String idempotencyKey) {
        String key = "user:" + userId + ":" + idempotencyKey;
        RefundRequest previous = requests.findByIdempotencyKey(key).orElse(null);
        if (previous != null) {
            return previous;
        }

        Order order = orders.findById(orderId)
                .filter(o -> o.isOwnedBy(userId))
                .orElseThrow(() -> new ApiException(OrderingErrorCode.ORDER_NOT_FOUND, "Order not found"));

        if (order.status() == OrderStatus.REFUNDED) {
            throw new ApiException(OrderingErrorCode.REFUND_NOT_ELIGIBLE, "Đơn này đã được hoàn tiền");
        }
        if (order.status() != OrderStatus.PAID) {
            throw new ApiException(
                    OrderingErrorCode.REFUND_NOT_ELIGIBLE, "Chỉ gửi được yêu cầu hoàn tiền cho đơn đã thanh toán");
        }
        if (order.total().amountVnd() <= 0) {
            throw new ApiException(OrderingErrorCode.REFUND_NOT_ELIGIBLE, "Đơn 0 đồng không có gì để hoàn");
        }

        // Đã có yêu cầu đang mở: trả chính nó. Khách bấm hai lần (hoặc gửi lại từ thiết bị khác) không bị lỗi.
        RefundRequest open = requests.findOpenByOrder(orderId).orElse(null);
        if (open != null) {
            return open;
        }

        Instant now = clock.instant();
        try {
            // Đơn tạo trước V0102 không mang eventId: không có sự kiện để hỏi chính sách / giờ diễn, nên cả hai
            // chốt đó được bỏ qua (chốt từ chối không được chặn oan vì thiếu dữ liệu). Chốt vé đã soát vẫn áp.
            RefundPolicy policy = order.eventId() == null
                    ? new RefundPolicy(true, 0)
                    : guards.refundPolicyOf(order.eventId()).orElse(new RefundPolicy(true, 0));
            Instant showStartsAt = order.eventId() == null
                    ? null
                    : guards.showStartsAt(order.eventId(), order.eventSessionId())
                            .orElse(null);
            reject(policy.evaluate(order.paidAt(), showStartsAt, now), policy);

            int checkedIn = guards.checkedInTickets(orderId);
            if (checkedIn > 0) {
                throw new ApiException(
                        OrderingErrorCode.REFUND_BLOCKED_CHECKED_IN,
                        "Vé của đơn này đã được check-in nên không thể gửi yêu cầu hoàn tiền");
            }
        } catch (RemoteCallException e) {
            throw new ApiException(
                    OrderingErrorCode.REFUND_CHECK_UNAVAILABLE,
                    "Chưa kiểm tra được điều kiện hoàn tiền, vui lòng thử lại sau");
        }

        try {
            return tx.open(RefundRequest.open(order, RefundRequest.Source.USER, reason, key, now));
        } catch (RefundRequestRepository.DuplicateRefundException e) {
            // Hai yêu cầu song song: index unique chặn cái thứ hai. Trả cái đã thắng.
            return requests.findByIdempotencyKey(key)
                    .or(() -> requests.findOpenByOrder(orderId))
                    .orElseThrow(() ->
                            new ApiException(OrderingErrorCode.REFUND_NOT_ELIGIBLE, "Đơn này đã có yêu cầu hoàn tiền"));
        }
    }

    /** Lịch sử yêu cầu của đơn — mới nhất trước. Đơn của người khác trả 404, không phải 403. */
    public List<RefundRequestView> history(UUID orderId, UUID userId) {
        orders.findById(orderId)
                .filter(o -> o.isOwnedBy(userId))
                .orElseThrow(() -> new ApiException(OrderingErrorCode.ORDER_NOT_FOUND, "Order not found"));
        return requests.findByOrder(orderId).stream().map(RefundRequestView::of).toList();
    }

    private static void reject(RefundPolicy.Eligibility eligibility, RefundPolicy policy) {
        String message =
                switch (eligibility) {
                    case ELIGIBLE -> null;
                    case NOT_ALLOWED -> "Sự kiện này không nhận hoàn vé";
                    case WINDOW_PASSED -> "Đã quá " + policy.windowHours()
                            + " giờ kể từ lúc thanh toán, không còn nhận hoàn vé";
                    case NOT_PAID -> "Đơn chưa thanh toán";
                    case SHOW_STARTED -> "Suất diễn đã bắt đầu, không còn nhận hoàn vé";
                };
        if (message != null) {
            throw new ApiException(OrderingErrorCode.REFUND_NOT_ELIGIBLE, message);
        }
    }
}
