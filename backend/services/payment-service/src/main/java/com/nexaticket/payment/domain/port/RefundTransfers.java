// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment.domain.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Sổ lệnh chuyển khoản hoàn tiền cho khách.
 *
 * <p>Hai cam kết mà mọi nơi gọi dựa vào:
 *
 * <ul>
 *   <li>{@link #createIfAbsent}: mỗi nguồn ({@code source_type, source_id}) chỉ có <b>một</b> lệnh, dù sự kiện
 *       {@code order.refunded} giao lại bao nhiêu lần hay admin bấm "hoàn" hai lần.
 *   <li>{@link #complete}: chuyển {@code PENDING_TRANSFER → REFUNDED} có điều kiện, đúng một lần, và phát
 *       {@code payment.refund-transferred} cho sổ cái trong cùng transaction.
 * </ul>
 */
public interface RefundTransfers {

    enum SourceType {
        /** Hoàn đơn đã PAID; {@code sourceId} là id yêu cầu hoàn tiền của ordering. */
        ORDER_REFUND,
        /** Hoàn một khoản tiền treo; {@code sourceId} là id khoản treo. */
        SUSPENSE_REFUND
    }

    enum Status {
        PENDING_TRANSFER,
        REFUNDED
    }

    record Transfer(
            UUID id,
            SourceType sourceType,
            UUID sourceId,
            UUID orderId,
            long amountVnd,
            String provider,
            Status status,
            String bankReference,
            Instant createdAt,
            Instant completedAt,
            UUID completedBy) {}

    /**
     * Tạo lệnh với trạng thái ban đầu do {@link RefundPayoutGateway} quyết định.
     *
     * @return true nếu đây là lần đầu nguồn này có lệnh; false nếu đã có từ trước (không ghi, không phát gì)
     */
    boolean createIfAbsent(
            SourceType type, UUID sourceId, UUID orderId, long amountVnd, RefundPayoutGateway.Initiation initiation);

    Optional<Transfer> findById(UUID id);

    Optional<Transfer> findBySource(SourceType type, UUID sourceId);

    List<Transfer> findByStatus(Status status, int limit);

    /**
     * Admin xác nhận đã chuyển tiền cho khách.
     *
     * @return false nếu lệnh đã REFUNDED từ trước (gọi lặp) — không phát sự kiện lần hai
     */
    boolean complete(UUID id, String bankReference, UUID adminId, Instant at);
}
