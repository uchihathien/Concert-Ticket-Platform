// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.application;

import com.nexaticket.platform.web.error.ErrorCode;

/** Mã lỗi nghiệp vụ của ordering. Hợp đồng ổn định — không đổi, không xoá mã đã phát hành. */
public enum OrderingErrorCode implements ErrorCode {
    ORDER_NOT_FOUND(404),

    /** Lần giữ chỗ không tồn tại, đã hết hạn, hoặc đã thành đơn khác. */
    HOLD_EXPIRED(409),

    /** Chỗ không còn ở trạng thái đang giữ — có người khác đã lấy. */
    SEAT_UNAVAILABLE(409),

    PROMOTION_INVALID(400),

    /** Đơn không ở trạng thái cho phép thao tác này. */
    ORDER_NOT_OPEN(409),

    /**
     * Trạng thái đơn đổi liên tục dưới tay handler: ghi có điều kiện thất bại và đọc lại vẫn không
     * ra một trạng thái xử lý được. Chỉ xảy ra khi có bên thứ ba đổi đơn ngoài vòng đời đã biết;
     * người gọi thử lại được, và đơn không bị đổi gì.
     */
    ORDER_STATE_CONFLICT(409),

    /**
     * Một service nội bộ không phản hồi trong hạn. Đã bù trừ xong, khách thử lại được.
     *
     * <p>503 chứ không phải 500: đây là lỗi tạm thời, và client nên hiện "thử lại" chứ không phải
     * "đã có lỗi xảy ra".
     */
    CHECKOUT_UNAVAILABLE(503),

    /**
     * Đơn không đủ điều kiện hoàn tiền: chưa trả tiền, đã hoàn, sự kiện không nhận hoàn, quá hạn kể từ lúc
     * trả tiền, hoặc suất diễn đã bắt đầu. Thông điệp nói rõ lý do nào.
     */
    REFUND_NOT_ELIGIBLE(409),

    /**
     * Có vé của đơn đã được soát. Hoàn tự động bị chặn: người đã vào cửa, và thu hồi vé hay nhả ghế ở đây
     * làm lệch trạng thái cổng check-in. Cần xử lý đặc biệt (tài chính do người quyết, ngoài luồng này).
     */
    REFUND_BLOCKED_CHECKED_IN(409),

    /** Không hỏi được chính sách / giờ diễn / vé — hoàn tiền là hành động một chiều nên không đoán. */
    REFUND_CHECK_UNAVAILABLE(503),

    REFUND_REQUEST_NOT_FOUND(404),

    /** Yêu cầu đã được người khác duyệt hoặc từ chối trước. */
    REFUND_ALREADY_DECIDED(409),

    /** Khoản tiền treo không khớp đơn: số tiền khác tổng đơn, hoặc khoản đó đã dùng cho việc khác. */
    SUSPENSE_MISMATCH(409),

    /** Ghế của đơn đã bán cho người khác: không thể xác nhận đã thu, chỉ còn đường hoàn tiền. */
    SEATS_NO_LONGER_AVAILABLE(409);

    private final int status;

    OrderingErrorCode(int status) {
        this.status = status;
    }

    @Override
    public String code() {
        return name();
    }

    @Override
    public int httpStatus() {
        return status;
    }
}
