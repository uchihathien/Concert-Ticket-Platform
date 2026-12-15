// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment.domain.port;

import java.util.UUID;

/**
 * Báo sang ordering-service rằng tiền đã vào.
 *
 * <p>Đồng bộ chứ không qua message, và đó là lựa chọn có chủ đích: bên kia là một endpoint
 * idempotent, còn ở đây ta đang đứng trong một webhook mà ngân hàng sẽ giao lại nếu ta không trả
 * 2xx. Nghĩa là ta đã có sẵn một cơ chế retry tốt hơn outbox — của chính nhà cung cấp.
 */
public interface OrderingPort {

    /**
     * @return Ordering đã làm gì với khoản tiền này
     * @throws OrderingUnavailableException khi không gọi được; người gọi phải trả 5xx để được giao
     *     lại
     */
    Confirmation confirmPayment(UUID orderId);

    /**
     * Đưa đơn vào đối soát tay vì có một khoản tiền <b>không khớp</b> với nó (tới muộn, tới thiếu).
     *
     * <p>Khác {@link #confirmPayment}: không bao giờ chuyển đơn sang PAID, và không bao giờ phát vé.
     * Tiền không đủ điều kiện để mua vé; việc của lời gọi này chỉ là để đơn không nằm yên ở trạng
     * thái cũ trong khi nền tảng đang giữ tiền của khách.
     *
     * <p>Idempotent: đơn đã ở MANUAL_REVIEW thì trả {@link ReviewFlag#ALREADY_FLAGGED}.
     *
     * @throws OrderingUnavailableException khi không gọi được hoặc Ordering từ chối; người gọi
     *     <b>không</b> được mất khoản tiền vì thế — khoản đã nằm trong {@code unmatched_payments}
     *     và job đối soát sẽ gọi lại
     */
    ReviewFlag flagForReview(UUID orderId, String reason);

    /** Kết cục của {@link #flagForReview}. Cả ba đều là câu trả lời cuối cùng. */
    /**
     * Admin xác nhận khoản tiền treo là tiền của đơn: đơn đã đóng → PAID. Idempotent theo
     * {@code unmatchedPaymentId}.
     *
     * @throws OrderingRejectedException Ordering từ chối dứt khoát (tiền không khớp, ghế đã bán…) — chưa đổi gì
     * @throws OrderingUnavailableException chưa biết kết cục; gọi lại cùng quyết định là an toàn
     */
    SuspenseResolution confirmResolved(UUID orderId, UUID unmatchedPaymentId, long amountVnd);

    /** Admin hoàn khoản tiền treo: đơn MANUAL_REVIEW → REFUNDED (đơn khác không đổi). Idempotent. */
    SuspenseResolution refundResolved(UUID orderId, UUID unmatchedPaymentId, String reason);

    enum SuspenseResolution {
        APPLIED,
        ALREADY_APPLIED,
        NOT_APPLICABLE
    }

    /** Ordering trả lời dứt khoát là KHÔNG, kèm mã nghiệp vụ của nó. Khác hẳn "không liên lạc được". */
    class OrderingRejectedException extends RuntimeException {
        private final String code;

        public OrderingRejectedException(String code, String message) {
            super(message);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    enum ReviewFlag {
        /** Lần gọi này chuyển đơn sang MANUAL_REVIEW. */
        FLAGGED,
        /** Đơn đã ở MANUAL_REVIEW từ trước. */
        ALREADY_FLAGGED,
        /** Đơn đã PAID (hoặc đã hoàn tiền): trạng thái đơn đúng rồi, chỉ riêng khoản tiền cần xử lý. */
        NOT_APPLICABLE
    }

    /**
     * Câu trả lời của Ordering.
     *
     * <p>Cả ba đều là câu trả lời <b>cuối cùng</b> — không giá trị nào nghĩa là "thử lại". Lỗi tạm
     * thời đi bằng {@link OrderingUnavailableException}, và đó là lúc duy nhất việc giao lại có
     * ích.
     */
    enum Confirmation {
        /** Đơn vừa chuyển sang PAID; vé sẽ được phát. */
        PAID,
        /** Đơn đã PAID từ trước — webhook trùng, chuyện thường ngày. */
        ALREADY_PAID,
        /**
         * Tiền vào một đơn đã đóng.
         *
         * <p>Đơn sang MANUAL_REVIEW và <b>không</b> có vé nào được phát: ghế đã nhả lúc đóng đơn
         * và có thể đã bán cho người khác. Khoản tiền này cần một con người xử lý.
         */
        MANUAL_REVIEW
    }

    class OrderingUnavailableException extends RuntimeException {
        public OrderingUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
