// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment.application.command;

import com.nexaticket.payment.domain.port.RefundTransfers;
import java.time.Instant;
import java.util.UUID;

/** Lệnh chuyển khoản hoàn khi đi ra khỏi tầng application (xem {@link UnmatchedPaymentView} về lý do). */
public record RefundTransferView(
        UUID id,
        String sourceType,
        UUID sourceId,
        UUID orderId,
        long amountVnd,
        String provider,
        String status,
        String bankReference,
        Instant createdAt,
        Instant completedAt) {

    public static RefundTransferView of(RefundTransfers.Transfer t) {
        return new RefundTransferView(
                t.id(),
                t.sourceType().name(),
                t.sourceId(),
                t.orderId(),
                t.amountVnd(),
                t.provider(),
                t.status().name(),
                t.bankReference(),
                t.createdAt(),
                t.completedAt());
    }
}
