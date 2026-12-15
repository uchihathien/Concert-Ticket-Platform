// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.domain.model;

import java.time.Instant;
import java.util.UUID;

/**
 * Một yêu cầu hoàn tiền của một đơn — của khách xin, hoặc của admin chủ động.
 *
 * <p>Bất biến, và mọi chuyển trạng thái đi qua {@code RefundRequestRepository.decide} (ghi có điều kiện
 * {@code WHERE status = 'REQUESTED'}) chứ không phải đổi field rồi ghi đè: hai admin cùng duyệt một yêu cầu
 * thì đúng một người thắng.
 */
public record RefundRequest(
        UUID id,
        UUID orderId,
        UUID userId,
        Source source,
        String reason,
        Status status,
        String adminNote,
        long refundAmountVnd,
        String idempotencyKey,
        UUID decidedBy,
        Instant requestedAt,
        Instant decidedAt) {

    public enum Source {
        USER,
        ADMIN
    }

    public enum Status {
        REQUESTED,
        APPROVED,
        REJECTED
    }

    public RefundRequest {
        if (refundAmountVnd <= 0) {
            throw new IllegalArgumentException("Số tiền hoàn phải dương: " + refundAmountVnd);
        }
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Yêu cầu hoàn tiền phải có lý do");
        }
    }

    /** Yêu cầu mới, chưa ai quyết. */
    public static RefundRequest open(Order order, Source source, String reason, String idempotencyKey, Instant now) {
        return new RefundRequest(
                UUID.randomUUID(),
                order.id(),
                order.userId(),
                source,
                reason.strip(),
                Status.REQUESTED,
                null,
                order.total().amountVnd(),
                idempotencyKey,
                null,
                now,
                null);
    }

    public boolean isOpen() {
        return status == Status.REQUESTED;
    }
}
