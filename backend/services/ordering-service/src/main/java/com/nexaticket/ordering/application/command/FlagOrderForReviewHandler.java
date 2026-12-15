// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.application.command;

import com.nexaticket.ordering.application.OrderingErrorCode;
import com.nexaticket.ordering.domain.model.Order;
import com.nexaticket.ordering.domain.model.OrderStatus;
import com.nexaticket.ordering.domain.port.OrderRepository;
import com.nexaticket.platform.web.error.ApiException;
import java.time.Clock;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Đưa đơn vào đối soát tay vì payment-service nhận một khoản tiền <b>không khớp</b> với nó.
 *
 * <p>Khác {@link ConfirmPaymentHandler}: đường kia xử lý tiền <i>đủ</i> (đơn sang PAID, hoặc sang
 * MANUAL_REVIEW nếu đơn đã đóng). Đường này xử lý tiền <i>không đủ điều kiện để mua vé</i> — trả thiếu,
 * hoặc tới sau khi intent đã đóng — và <b>không bao giờ phát vé</b>.
 *
 * <p>Cái nó sửa là một khoảng trống cụ thể: trước đây khoản trả thiếu chỉ để lại một dòng nhật ký ở
 * payment-service, còn đơn vẫn hiện "chờ thanh toán" rồi bị job hết hạn đóng như chưa từng có tiền
 * vào. Nền tảng giữ tiền của khách, đơn thì nói ngược lại, và không ai được báo.
 *
 * <p><b>Idempotent</b>: payment-service gọi lại khi lần đầu hỏng (job đối soát thử lại), nên đơn đã
 * ở MANUAL_REVIEW chỉ trả {@link Outcome#ALREADY_FLAGGED}. Đơn đã PAID hoặc REFUNDED <b>không bị
 * động tới</b> ({@link Outcome#NOT_APPLICABLE}): trạng thái đó đúng với số tiền đã nhận, và đẩy nó
 * sang MANUAL_REVIEW sẽ cắt ngang việc phát vé hoặc hoàn tiền đang chạy — khoản dư là việc của sổ
 * cái, không phải của đơn.
 *
 * <p>Ghi có điều kiện trạng thái, cùng kiểu và cùng lý do với {@link ConfirmPaymentHandler}: job hết
 * hạn hoặc khách huỷ có thể vừa đóng đơn giữa lúc đọc và lúc ghi.
 *
 * <p><b>Ghế không bị nhả ở đây.</b> Đơn đang chờ tiền chuyển sang MANUAL_REVIEW giữ nguyên chỗ cho tới
 * khi hạn đặt chỗ của Inventory kết thúc — đủ thời gian để người đối soát quyết định (ví dụ nhận
 * thêm phần thiếu rồi giữ nguyên đơn) mà không phải tranh với việc ghế vừa được bán cho người khác.
 */
@Service
public class FlagOrderForReviewHandler {

    private static final Logger log = LoggerFactory.getLogger(FlagOrderForReviewHandler.class);

    /** Cùng lý lẽ với {@code ConfirmPaymentHandler.MAX_ATTEMPTS}: vòng đời chỉ đi tiến. */
    private static final int MAX_ATTEMPTS = 3;

    /** Ghi chú nằm trong {@code orders.close_reason}; cắt để một lý do dài không làm vỡ báo cáo. */
    private static final int MAX_REASON_LENGTH = 300;

    private final OrderRepository orders;
    private final Clock clock;

    public FlagOrderForReviewHandler(OrderRepository orders, Clock clock) {
        this.orders = orders;
        this.clock = clock;
    }

    /** Kết cục cuối cùng; không giá trị nào nghĩa là "thử lại". */
    public enum Outcome {
        /** Lần gọi này chuyển đơn sang MANUAL_REVIEW. */
        FLAGGED,
        /** Đơn đã ở MANUAL_REVIEW từ trước. */
        ALREADY_FLAGGED,
        /** Đơn đã PAID hoặc REFUNDED — không đổi gì. */
        NOT_APPLICABLE
    }

    @Transactional
    public Outcome handle(UUID orderId, String reason) {
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            Order order = orders.findById(orderId)
                    .orElseThrow(() -> new ApiException(OrderingErrorCode.ORDER_NOT_FOUND, "Order not found"));

            OrderStatus previous = order.status();
            if (previous == OrderStatus.PAID || previous == OrderStatus.REFUNDED) {
                log.warn(
                        "Đơn {} đang {} nhưng payment-service báo có khoản tiền không khớp — giữ nguyên đơn, khoản"
                                + " tiền nằm ở tài khoản treo",
                        orderId,
                        previous);
                return Outcome.NOT_APPLICABLE;
            }

            if (!order.holdForManualReview(clock.instant(), note(previous, reason))) {
                log.info("Đơn {} đã ở MANUAL_REVIEW, bỏ qua yêu cầu đánh dấu trùng", orderId);
                return Outcome.ALREADY_FLAGGED;
            }
            if (orders.updateStatus(order, previous)) {
                log.error(
                        "ĐỐI SOÁT TAY: đơn {} ({}) chuyển {} → MANUAL_REVIEW vì có khoản tiền không khớp: {}",
                        order.id(),
                        order.orderNumber().value(),
                        previous,
                        reason);
                return Outcome.FLAGGED;
            }
            log.warn("Đơn {} đổi trạng thái giữa lúc đọc và ghi MANUAL_REVIEW (lần {}), đọc lại", orderId, attempt);
        }
        throw new ApiException(
                OrderingErrorCode.ORDER_STATE_CONFLICT, "Order status kept changing while flagging for review");
    }

    private static String note(OrderStatus previous, String reason) {
        String detail = reason == null || reason.isBlank() ? "không rõ lý do" : reason.strip();
        String note = "Tiền không khớp khi đơn " + previous + ": " + detail;
        return note.length() <= MAX_REASON_LENGTH ? note : note.substring(0, MAX_REASON_LENGTH);
    }
}
