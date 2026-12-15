// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment.application.command;

import com.nexaticket.payment.domain.port.UnmatchedPayments;
import java.time.Instant;
import java.util.UUID;

/**
 * Hình dạng của một khoản tiền treo khi đi ra khỏi tầng application. Tồn tại vì ArchUnit cấm {@code interfaces}
 * chạm vào {@code domain}; trạng thái và quyết định là chuỗi (tên enum) vì lý do tương tự. Cố ý không mang
 * {@code rawJson} của webhook: đó là dữ liệu thô của nhà cung cấp, không phải thứ admin cần thấy.
 */
public record UnmatchedPaymentView(
        UUID id,
        String provider,
        String providerTxnId,
        Long payosOrderCode,
        UUID orderId,
        String reference,
        long amountVnd,
        Long expectedAmountVnd,
        String reason,
        String status,
        String resolvingDecision,
        UUID resolvedBy,
        String resolutionNote,
        Instant detectedAt,
        Instant resolvedAt) {

    public static UnmatchedPaymentView of(UnmatchedPayments.Stored s) {
        return new UnmatchedPaymentView(
                s.id(),
                s.provider(),
                s.providerTxnId(),
                s.payosOrderCode(),
                s.orderId(),
                s.reference(),
                s.amountVnd(),
                s.expectedAmountVnd(),
                s.reason().name(),
                s.status().name(),
                s.resolvingDecision() == null ? null : s.resolvingDecision().name(),
                s.resolvedBy(),
                s.resolutionNote(),
                s.detectedAt(),
                s.resolvedAt());
    }
}
