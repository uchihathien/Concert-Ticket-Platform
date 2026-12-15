// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.application.command;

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
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Phía Admin của luồng hoàn tiền: hoàn chủ động, duyệt một yêu cầu của khách, từ chối có lý do.
 *
 * <p>Không {@code @Transactional}: handler hỏi ticketing (qua mạng) trước khi ghi, và lời gọi mạng không được
 * nằm trong transaction. Phần ghi nằm hết trong {@link RefundTransactions}.
 *
 * <h2>Chặn CHECKED_IN</h2>
 *
 * <p>Mọi đường hoàn đơn đã PAID đều hỏi ticketing "có vé nào đã soát chưa" và <b>từ chối</b> nếu có. Người đã
 * vào cửa thì vé không còn thu hồi được (ticketing cố ý không đụng vé CHECKED_IN), nên nếu vẫn hoàn thì
 * khách vừa giữ tiền vừa đã xem — đó là quyết định tiền bạc của người, không phải của luồng tự động.
 *
 * <p><b>Cửa sổ race còn lại, và vì sao chấp nhận:</b> giữa lúc kiểm và lúc commit, một vé có thể được soát.
 * Khi đó đơn vẫn sang REFUNDED, {@code revokeByOrder} thu hồi các vé VALID còn lại và để vé CHECKED_IN nguyên.
 * Cửa sổ này tính bằng mili-giây và chỉ xảy ra khi đúng lúc đó khách quét vé; đóng nó hẳn cần khoá phân tán
 * giữa hai service, một cái giá không tương xứng. Ledger vẫn đúng (tiền đã hoàn), và vé đã soát còn nằm lại
 * trong báo cáo vào cửa để người đối soát thấy.
 */
@Service
public class RefundDecisionHandler {

    private static final Logger log = LoggerFactory.getLogger(RefundDecisionHandler.class);

    private final OrderRepository orders;
    private final RefundRequestRepository requests;
    private final RefundGuardsPort guards;
    private final RefundTransactions tx;
    private final Clock clock;

    public RefundDecisionHandler(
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
     * Admin chủ động hoàn một đơn đã thanh toán. Nếu khách đã có yêu cầu đang mở thì <b>duyệt chính yêu cầu
     * đó</b> thay vì tạo yêu cầu thứ hai (đơn chỉ được có một yêu cầu mở).
     *
     * <p>Idempotent theo {@code idempotencyKey}: gọi lại sau timeout trả đúng kết quả lần đầu, không hoàn lần hai.
     */
    public RefundRequestView refundOrder(UUID orderId, UUID adminId, String reason, String idempotencyKey) {
        return RefundRequestView.of(refundOrderInternal(orderId, adminId, reason, idempotencyKey));
    }

    private RefundRequest refundOrderInternal(UUID orderId, UUID adminId, String reason, String idempotencyKey) {
        String key = "admin:" + idempotencyKey;

        RefundRequest previous = requests.findByIdempotencyKey(key).orElse(null);
        if (previous != null) {
            if (!previous.orderId().equals(orderId)) {
                throw new ApiException(
                        OrderingErrorCode.ORDER_STATE_CONFLICT, "Idempotency-Key này đã dùng cho một đơn khác");
            }
            return previous;
        }

        Order order = orders.findById(orderId)
                .orElseThrow(() -> new ApiException(OrderingErrorCode.ORDER_NOT_FOUND, "Order not found"));
        requirePaid(order);

        RefundRequest open = requests.findOpenByOrder(orderId).orElse(null);
        if (open != null) {
            return approveInternal(open.id(), adminId, reason);
        }

        requireNotCheckedIn(orderId);
        RefundRequest fresh = RefundRequest.open(order, RefundRequest.Source.ADMIN, reason, key, clock.instant());
        RefundRequest done = tx.approveNew(fresh, adminId, clock.instant());
        log.info("Admin {} hoàn tiền chủ động đơn {} ({} đ)", adminId, orderId, done.refundAmountVnd());
        return done;
    }

    /** Admin duyệt yêu cầu của khách. Idempotent. */
    public RefundRequestView approve(UUID requestId, UUID adminId, String note) {
        return RefundRequestView.of(approveInternal(requestId, adminId, note));
    }

    private RefundRequest approveInternal(UUID requestId, UUID adminId, String note) {
        RefundRequest request = requests.findById(requestId)
                .orElseThrow(
                        () -> new ApiException(OrderingErrorCode.REFUND_REQUEST_NOT_FOUND, "Refund request not found"));
        if (request.status() == RefundRequest.Status.APPROVED) {
            return request;
        }
        if (request.status() == RefundRequest.Status.REJECTED) {
            throw new ApiException(OrderingErrorCode.REFUND_ALREADY_DECIDED, "Yêu cầu này đã bị từ chối");
        }
        Order order = orders.findById(request.orderId())
                .orElseThrow(() -> new ApiException(OrderingErrorCode.ORDER_NOT_FOUND, "Order not found"));
        requirePaid(order);
        requireNotCheckedIn(order.id());

        RefundRequest done = tx.approveExisting(requestId, adminId, note, clock.instant());
        log.info("Admin {} duyệt yêu cầu hoàn tiền {} của đơn {}", adminId, requestId, order.id());
        return done;
    }

    /** Admin từ chối. {@code note} bắt buộc — khách đọc đúng dòng này; controller đã kiểm, đây là chốt cuối. */
    public RefundRequestView reject(UUID requestId, UUID adminId, String note) {
        if (note == null || note.isBlank()) {
            throw new IllegalArgumentException("Từ chối hoàn tiền bắt buộc phải có lý do");
        }
        return RefundRequestView.of(tx.reject(requestId, adminId, note.strip(), clock.instant()));
    }

    /** @param status tên trạng thái ({@code REQUESTED/APPROVED/REJECTED}); giá trị lạ → 400 */
    public List<RefundRequestView> queue(String status, int limit) {
        RefundRequest.Status parsed;
        try {
            parsed = RefundRequest.Status.valueOf(status);
        } catch (IllegalArgumentException e) {
            throw new ApiException(
                    com.nexaticket.platform.web.error.ErrorCode.Common.VALIDATION_FAILED,
                    "Trạng thái yêu cầu hoàn không hợp lệ: " + status);
        }
        return requests.findByStatus(parsed, Math.min(Math.max(limit, 1), 200)).stream()
                .map(RefundRequestView::of)
                .toList();
    }

    private static void requirePaid(Order order) {
        if (order.total().amountVnd() <= 0) {
            throw new ApiException(OrderingErrorCode.REFUND_NOT_ELIGIBLE, "Đơn 0 đồng không có gì để hoàn");
        }
        if (order.status() != OrderStatus.PAID) {
            throw new ApiException(
                    OrderingErrorCode.REFUND_NOT_ELIGIBLE,
                    order.status() == OrderStatus.REFUNDED
                            ? "Đơn này đã được hoàn tiền"
                            : "Chỉ hoàn được đơn đã thanh toán, đơn đang " + order.status());
        }
    }

    private void requireNotCheckedIn(UUID orderId) {
        int checkedIn;
        try {
            checkedIn = guards.checkedInTickets(orderId);
        } catch (RemoteCallException e) {
            throw new ApiException(
                    OrderingErrorCode.REFUND_CHECK_UNAVAILABLE,
                    "Không kiểm tra được trạng thái soát vé của đơn, chưa hoàn tiền — thử lại sau");
        }
        if (checkedIn > 0) {
            throw new ApiException(
                    OrderingErrorCode.REFUND_BLOCKED_CHECKED_IN,
                    "Đơn có " + checkedIn + " vé đã check-in — không hoàn tự động, cần xử lý đặc biệt");
        }
    }
}
