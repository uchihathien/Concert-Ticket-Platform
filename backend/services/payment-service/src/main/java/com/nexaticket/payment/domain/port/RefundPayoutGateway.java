// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment.domain.port;

import java.util.UUID;

/**
 * Cổng trả tiền hoàn cho khách.
 *
 * <p>payOS trong cấu hình hiện tại không có API hoàn tiền / chi hộ, nên bản duy nhất là
 * {@code ManualRefundPayoutGateway}: nó <b>không chuyển tiền</b>, chỉ trả lời "lệnh này chờ chuyển khoản tay".
 * Khi có provider hoàn tiền thật, thêm một adapter mới có thể trả {@link Initiation#transferred} (đã trả xong
 * ngay) hoặc {@link Initiation#pending} kèm mã tham chiếu — bảng {@code refund_transfers}, handler và sổ cái
 * không đổi.
 *
 * <p>Người gọi không được gọi cổng này bên trong transaction nếu adapter gọi mạng: tạo lệnh sau khi {@link
 * #initiate} trả về.
 */
public interface RefundPayoutGateway {

    String providerName();

    /** Bắt đầu một lần trả tiền cho {@code transferKey} (idempotent theo khoá này ở phía provider). */
    Initiation initiate(UUID transferKey, long amountVnd);

    /**
     * @param status trạng thái ban đầu của lệnh
     * @param reference mã tham chiếu của provider; null với chuyển khoản tay
     */
    record Initiation(RefundTransfers.Status status, String reference) {

        public static Initiation pending(String reference) {
            return new Initiation(RefundTransfers.Status.PENDING_TRANSFER, reference);
        }

        public static Initiation transferred(String reference) {
            return new Initiation(RefundTransfers.Status.REFUNDED, reference);
        }
    }
}
