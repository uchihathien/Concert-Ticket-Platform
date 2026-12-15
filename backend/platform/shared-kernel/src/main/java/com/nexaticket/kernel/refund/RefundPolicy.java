// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.kernel.refund;

import java.time.Duration;
import java.time.Instant;

/**
 * Chính sách hoàn vé của một sự kiện, do ban tổ chức quyết và người soạn tri thức nhập vào
 * {@code event_rules}.
 *
 * <h2>Vì sao tính theo thời điểm thanh toán, không theo ngày diễn</h2>
 *
 * <p>Ở đây chỉ có dữ liệu của chính đơn hàng: {@code paidAt} đi kèm mọi đơn đã trả tiền, còn giờ
 * diễn thuộc về catalog và không tra được theo id sự kiện qua đường công khai. Một chính sách cần
 * dữ liệu không có sẵn là một chính sách luôn trả "không biết" — và lúc đó trợ lý lại chuyển hết
 * cho người, đúng thứ cả cơ chế này sinh ra để giảm.
 *
 * <p>Đây là <b>chốt từ chối</b>, không phải chốt chấp thuận: đủ điều kiện ở đây nghĩa là phiếu
 * được mở cho nhân viên xem xét, không nghĩa là tiền đã được hoàn. Hoàn tiền thật vẫn là việc của
 * người và của sổ cái.
 *
 * @param allowed sự kiện có nhận yêu cầu hoàn vé không
 * @param windowHours số giờ kể từ lúc thanh toán còn được xin hoàn; {@code 0} nghĩa là không giới
 *     hạn thời gian (chỉ có ý nghĩa khi {@code allowed})
 */
public record RefundPolicy(boolean allowed, int windowHours) {

    /** Mặc định khi sự kiện chưa khai gì: không nhận hoàn vé. Sai theo hướng an toàn. */
    public static final RefundPolicy NONE = new RefundPolicy(false, 0);

    public RefundPolicy {
        if (windowHours < 0) {
            throw new IllegalArgumentException("windowHours không được âm: " + windowHours);
        }
    }

    public enum Eligibility {
        /** Đủ điều kiện để mở phiếu cho nhân viên xem xét. */
        ELIGIBLE,
        /** Sự kiện không nhận hoàn vé. */
        NOT_ALLOWED,
        /** Đã quá thời hạn kể từ lúc thanh toán. */
        WINDOW_PASSED,
        /** Đơn chưa thanh toán — không có gì để hoàn. */
        NOT_PAID,
        /** Suất diễn đã bắt đầu — chỉ {@link #evaluate(Instant, Instant, Instant)} trả giá trị này. */
        SHOW_STARTED
    }

    /**
     * Như {@link #evaluate(Instant, Instant)} nhưng thêm chốt <b>giờ diễn</b>: khi suất đã bắt đầu thì
     * không còn nhận yêu cầu hoàn từ khách, bất kể chính sách đang cho phép hay cửa sổ kể từ lúc trả tiền
     * còn mở. Vé của suất đã diễn không còn thứ gì để trả lại.
     *
     * <p>Thứ tự kiểm: các lý do "không có gì để hoàn / không nhận hoàn" đứng trước {@code SHOW_STARTED},
     * để khách thấy đúng lý do gốc thay vì một lý do thời gian che mất nó.
     *
     * @param showStartsAt giờ bắt đầu suất diễn; {@code null} nghĩa là không biết (đơn cũ chưa có id sự
     *     kiện) và chốt này được bỏ qua — chốt từ chối nên thiếu dữ liệu không được chặn oan
     */
    public Eligibility evaluate(Instant paidAt, Instant showStartsAt, Instant now) {
        Eligibility base = evaluate(paidAt, now);
        if (base != Eligibility.ELIGIBLE) {
            return base;
        }
        if (showStartsAt != null && !now.isBefore(showStartsAt)) {
            return Eligibility.SHOW_STARTED;
        }
        return Eligibility.ELIGIBLE;
    }

    /**
     * @param paidAt lúc đơn được thanh toán; {@code null} nghĩa là chưa trả tiền
     * @param now thời điểm xét
     */
    public Eligibility evaluate(Instant paidAt, Instant now) {
        if (paidAt == null) {
            return Eligibility.NOT_PAID;
        }
        if (!allowed) {
            return Eligibility.NOT_ALLOWED;
        }
        if (windowHours > 0 && now.isAfter(paidAt.plus(Duration.ofHours(windowHours)))) {
            return Eligibility.WINDOW_PASSED;
        }
        return Eligibility.ELIGIBLE;
    }
}
