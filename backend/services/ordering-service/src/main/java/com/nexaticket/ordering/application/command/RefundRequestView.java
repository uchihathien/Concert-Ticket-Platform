// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.application.command;

import com.nexaticket.ordering.domain.model.RefundRequest;
import java.time.Instant;
import java.util.UUID;

/**
 * Hình dạng của một yêu cầu hoàn tiền khi đi ra khỏi tầng application.
 *
 * <p>Tồn tại vì ArchUnit cấm {@code interfaces} chạm vào {@code domain}: controller nhận view này chứ không nhận
 * {@link RefundRequest}, nên thêm một trường vào domain không tự động lộ ra ngoài API. Trạng thái và nguồn là
 * chuỗi (tên enum) vì lý do tương tự.
 */
public record RefundRequestView(
        UUID id,
        UUID orderId,
        UUID userId,
        String source,
        String status,
        String reason,
        String adminNote,
        long refundAmountVnd,
        UUID decidedBy,
        Instant requestedAt,
        Instant decidedAt) {

    public static RefundRequestView of(RefundRequest r) {
        return new RefundRequestView(
                r.id(),
                r.orderId(),
                r.userId(),
                r.source().name(),
                r.status().name(),
                r.reason(),
                r.adminNote(),
                r.refundAmountVnd(),
                r.decidedBy(),
                r.requestedAt(),
                r.decidedAt());
    }
}
