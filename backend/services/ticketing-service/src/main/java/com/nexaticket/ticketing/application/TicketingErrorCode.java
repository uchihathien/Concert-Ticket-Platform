// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ticketing.application;

import com.nexaticket.platform.web.error.ErrorCode;

/** Mã lỗi nghiệp vụ của ticketing. Hợp đồng ổn định — không đổi, không xoá mã đã phát hành. */
public enum TicketingErrorCode implements ErrorCode {
    TICKET_NOT_FOUND(404),

    /** Nhân viên soát vé không thuộc tổ chức sở hữu vé. */
    NOT_YOUR_EVENT(403),

    /**
     * Có phân công cho sự kiện này nhưng đã hết hạn: suất cuối đã kết thúc quá 6 giờ. Tách khỏi
     * {@link #NOT_YOUR_EVENT} để app nói đúng chuyện — "phân công đã hết hạn, liên hệ ban tổ chức nếu
     * cần gán lại" thay vì "bạn chưa được gán".
     */
    CHECKIN_ASSIGNMENT_EXPIRED(403),

    /** Lệnh gán chứa sự kiện không thuộc tổ chức, hoặc suất không thuộc sự kiện đó. */
    EVENT_NOT_IN_ORGANIZATION(400),

    /** catalog-service không trả lời nên không kiểm được sự kiện hay lịch suất. Người gọi thử lại được. */
    CATALOG_UNAVAILABLE(503),

    /** Cho vào thủ công mà không khai lý do. Lý do là thứ duy nhất giải thích được lần ghi đè đó về sau. */
    OVERRIDE_REASON_REQUIRED(400),

    /** Chưa cấu hình khoá ký nào — không phát hành được vé. */
    /** Lượt xuất vượt trần số dòng; người dùng phải thu hẹp theo sự kiện hoặc suất. */
    EXPORT_TOO_LARGE(400),

    /** Không ghi được nhật ký nên không cho xuất dữ liệu cá nhân. */
    AUDIT_UNAVAILABLE(503),

    NO_SIGNING_KEY(500),

    /**
     * Nhân viên soát vé quét khi không có ca đang mở của đúng suất này (chưa bấm "Bắt đầu ca", ca
     * chưa tới giờ hay đã hết giờ). Người quản lý sự kiện không bao giờ nhận mã này.
     */
    SHIFT_NOT_ACTIVE(403),

    SHIFT_NOT_FOUND(404),

    /** Ca không hợp lệ: giờ ngược, suất không thuộc sự kiện của cổng, nhân viên chưa được gán. */
    SHIFT_INVALID(400),

    GATE_NOT_FOUND(404),

    GATE_NAME_TAKEN(409),

    /** Cổng còn ca trực — không xoá. */
    GATE_IN_USE(409),

    /** Lô đồng bộ offline quá lớn. */
    SYNC_BATCH_TOO_LARGE(400),

    /** Cho vào bằng tra cứu mà chưa đánh dấu "đã đối chiếu giấy tờ tuỳ thân". */
    LOOKUP_IDENTITY_REQUIRED(400);

    private final int status;

    TicketingErrorCode(int status) {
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
