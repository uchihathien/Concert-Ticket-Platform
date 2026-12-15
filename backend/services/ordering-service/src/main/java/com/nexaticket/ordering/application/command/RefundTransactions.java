// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.application.command;

import com.nexaticket.ordering.application.OrderingErrorCode;
import com.nexaticket.ordering.domain.model.Order;
import com.nexaticket.ordering.domain.model.OrderStatus;
import com.nexaticket.ordering.domain.model.RefundRequest;
import com.nexaticket.ordering.domain.port.OrderRepository;
import com.nexaticket.ordering.domain.port.OutboxPort;
import com.nexaticket.ordering.domain.port.RefundRequestRepository;
import com.nexaticket.platform.web.error.ApiException;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Các transaction ngắn của luồng hoàn tiền — cùng lý do tồn tại như {@link OrderTransactions}: gọi một
 * phương thức {@code @Transactional} từ bên trong cùng một bean thì không mở transaction nào, và các
 * handler gọi mạng (ticketing, ai-chatbox, catalog) trước khi ghi nên không được bao transaction ngoài.
 *
 * <p>Mỗi phương thức ở đây ghi <b>cả ba thứ cùng nhau</b> — dòng {@code refund_requests}, trạng thái đơn, và
 * sự kiện outbox — hoặc không ghi gì. Nhờ vậy không có trạng thái "đơn REFUNDED mà không ai biết để thu hồi
 * vé" hay "sự kiện hoàn tiền mà đơn vẫn PAID".
 *
 * <h2>Chống ghi kép</h2>
 *
 * <ul>
 *   <li>{@code refund_requests}: {@code UPDATE … WHERE id=? AND status='REQUESTED'} — hai admin cùng duyệt
 *       thì đúng một người thắng, người kia đọc lại và thấy kết quả của người thắng.
 *   <li>{@code orders}: {@code UPDATE … WHERE id=? AND status='PAID'} — khách đang bị thu hồi vé không thể bị
 *       hoàn lần hai, và đơn vừa bị đổi trạng thái bởi bên khác thì cả transaction rollback.
 *   <li>Cả hai index unique của {@code refund_requests} chặn dòng thứ hai kể cả khi hai transaction chạy
 *       song song mà không thấy nhau.
 * </ul>
 */
@Service
public class RefundTransactions {

    private final OrderRepository orders;
    private final RefundRequestRepository requests;
    private final OutboxPort outbox;

    public RefundTransactions(OrderRepository orders, RefundRequestRepository requests, OutboxPort outbox) {
        this.orders = orders;
        this.requests = requests;
        this.outbox = outbox;
    }

    /** Khách gửi yêu cầu: chỉ ghi một dòng REQUESTED, chưa đụng tới đơn. */
    @Transactional
    public RefundRequest open(RefundRequest request) {
        requests.insert(request);
        return request;
    }

    /** Admin duyệt một yêu cầu đang mở. Idempotent: yêu cầu đã APPROVED thì trả lại, không ghi gì. */
    @Transactional
    public RefundRequest approveExisting(UUID requestId, UUID adminId, String note, Instant now) {
        RefundRequest request = requests.findById(requestId).orElseThrow(RefundTransactions::requestNotFound);
        return settle(request, adminId, note, now);
    }

    /** Admin chủ động hoàn: tạo yêu cầu (source ADMIN) và duyệt nó trong cùng một transaction. */
    @Transactional
    public RefundRequest approveNew(RefundRequest adminRequest, UUID adminId, Instant now) {
        try {
            requests.insert(adminRequest);
        } catch (RefundRequestRepository.DuplicateRefundException e) {
            throw new ApiException(
                    OrderingErrorCode.REFUND_ALREADY_DECIDED,
                    "Một yêu cầu hoàn tiền khác của đơn này vừa được tạo hoặc duyệt — đọc lại và thử lại");
        }
        return settle(adminRequest, adminId, null, now);
    }

    /** Admin từ chối, bắt buộc có lý do. Idempotent: đã REJECTED thì trả lại, không phát sự kiện lần hai. */
    @Transactional
    public RefundRequest reject(UUID requestId, UUID adminId, String note, Instant now) {
        RefundRequest request = requests.findById(requestId).orElseThrow(RefundTransactions::requestNotFound);
        if (request.status() == RefundRequest.Status.REJECTED) {
            return request;
        }
        if (!requests.decide(requestId, RefundRequest.Status.REJECTED, note, adminId, now)) {
            RefundRequest current = requests.findById(requestId).orElseThrow(RefundTransactions::requestNotFound);
            if (current.status() == RefundRequest.Status.REJECTED) {
                return current;
            }
            throw alreadyDecided(current);
        }
        RefundRequest decided = requests.findById(requestId).orElseThrow(RefundTransactions::requestNotFound);
        Order order = orders.findById(decided.orderId())
                .orElseThrow(() -> new ApiException(OrderingErrorCode.ORDER_NOT_FOUND, "Order not found"));
        outbox.refundRejected(order, decided);
        return decided;
    }

    // --- Giải quyết tiền treo (payment-service gọi qua ResolveSuspenseHandler) ---

    public enum SuspenseOutcome {
        /** Lần gọi này đã đổi đơn. */
        APPLIED,
        /** Đã làm từ trước bằng chính khoản treo này — gọi lặp. */
        ALREADY_APPLIED,
        /** Đơn không ở trạng thái cần thao tác (hoàn từ treo chỉ áp cho MANUAL_REVIEW). */
        NOT_APPLICABLE
    }

    /**
     * Admin xác nhận khoản tiền treo là tiền của đơn: {@code MANUAL_REVIEW / EXPIRED / CANCELLED → PAID} và phát
     * {@code order.paid} (kèm {@code unmatchedPaymentId} để sổ cái ghi Nợ 2030 thay vì Nợ 1010).
     *
     * <p>Ghế đã được giành lại ở Inventory TRƯỚC khi vào đây (lời gọi mạng không nằm trong transaction).
     */
    @Transactional
    public SuspenseOutcome confirmFromSuspense(UUID orderId, UUID unmatchedPaymentId, Instant now) {
        Order order = orders.findById(orderId)
                .orElseThrow(() -> new ApiException(OrderingErrorCode.ORDER_NOT_FOUND, "Order not found"));
        OrderStatus previous = order.status();
        boolean changed;
        try {
            changed = order.markPaidFromSuspense(now, unmatchedPaymentId);
        } catch (IllegalStateException e) {
            throw new ApiException(OrderingErrorCode.SUSPENSE_MISMATCH, e.getMessage());
        }
        if (!changed) {
            return SuspenseOutcome.ALREADY_APPLIED;
        }
        if (!orders.updateStatus(order, previous)) {
            throw new ApiException(
                    OrderingErrorCode.ORDER_STATE_CONFLICT,
                    "Đơn vừa đổi trạng thái trong lúc xác nhận tiền treo, thử lại");
        }
        outbox.orderPaid(order);
        return SuspenseOutcome.APPLIED;
    }

    /**
     * Admin quyết định hoàn khoản tiền treo: đơn {@code MANUAL_REVIEW → REFUNDED} và phát
     * {@code order.review-refunded}. Đơn ở trạng thái khác không bị đụng tới — tiền treo của đơn đã PAID/EXPIRED
     * vẫn được hoàn ở payment-service, chỉ là đơn không có gì để đổi.
     */
    @Transactional
    public SuspenseOutcome refundFromSuspense(UUID orderId, UUID unmatchedPaymentId, String reason, Instant now) {
        Order order = orders.findById(orderId)
                .orElseThrow(() -> new ApiException(OrderingErrorCode.ORDER_NOT_FOUND, "Order not found"));
        if (order.status() == OrderStatus.REFUNDED) {
            return SuspenseOutcome.ALREADY_APPLIED;
        }
        if (order.status() != OrderStatus.MANUAL_REVIEW) {
            return SuspenseOutcome.NOT_APPLICABLE;
        }
        order.markRefunded(now, reason);
        if (!orders.updateStatus(order, OrderStatus.MANUAL_REVIEW)) {
            throw new ApiException(
                    OrderingErrorCode.ORDER_STATE_CONFLICT, "Đơn vừa đổi trạng thái trong lúc hoàn tiền treo, thử lại");
        }
        outbox.orderReviewRefunded(order, unmatchedPaymentId);
        return SuspenseOutcome.APPLIED;
    }

    private RefundRequest settle(RefundRequest request, UUID adminId, String note, Instant now) {
        if (request.status() == RefundRequest.Status.APPROVED) {
            return request; // gọi lặp — việc đã xong, không phát thêm sự kiện nào
        }
        if (request.status() == RefundRequest.Status.REJECTED) {
            throw alreadyDecided(request);
        }

        Order order = orders.findById(request.orderId())
                .orElseThrow(() -> new ApiException(OrderingErrorCode.ORDER_NOT_FOUND, "Order not found"));
        if (order.status() != OrderStatus.PAID) {
            // MANUAL_REVIEW cũng "hoàn được" ở mức domain, nhưng đó là đường của khoản tiền treo
            // (ResolveSuspenseHandler) — một đơn chưa từng PAID không có vé để thu hồi hay bút toán để đảo.
            throw new ApiException(
                    OrderingErrorCode.REFUND_NOT_ELIGIBLE,
                    "Chỉ hoàn được đơn đã thanh toán, đơn đang " + order.status());
        }

        // Chốt yêu cầu TRƯỚC: nó là điểm tuần tự hoá giữa hai admin. Bên đến sau chờ ở dòng này, rồi thấy 0 dòng.
        if (!requests.decide(request.id(), RefundRequest.Status.APPROVED, note, adminId, now)) {
            RefundRequest current = requests.findById(request.id()).orElseThrow(RefundTransactions::requestNotFound);
            if (current.status() == RefundRequest.Status.APPROVED) {
                return current;
            }
            throw alreadyDecided(current);
        }
        RefundRequest decided = requests.findById(request.id()).orElseThrow(RefundTransactions::requestNotFound);

        order.markRefunded(now, decided.reason());
        if (!orders.updateStatus(order, OrderStatus.PAID)) {
            // Rollback cả quyết định ở trên: đơn đã đổi trạng thái dưới tay ta (ví dụ một lần hoàn khác).
            throw new ApiException(
                    OrderingErrorCode.ORDER_STATE_CONFLICT, "Đơn vừa đổi trạng thái trong lúc hoàn tiền, thử lại");
        }
        outbox.orderRefunded(order, decided);
        return decided;
    }

    private static ApiException requestNotFound() {
        return new ApiException(OrderingErrorCode.REFUND_REQUEST_NOT_FOUND, "Refund request not found");
    }

    private static ApiException alreadyDecided(RefundRequest request) {
        return new ApiException(
                OrderingErrorCode.REFUND_ALREADY_DECIDED, "Yêu cầu hoàn tiền này đã được xử lý: " + request.status());
    }
}
