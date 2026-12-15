// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.domain.port;

import com.nexaticket.ordering.domain.model.RefundRequest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RefundRequestRepository {

    /**
     * @throws DuplicateRefundException khi đơn đã có yêu cầu đang mở / đã duyệt, hoặc khoá idempotency
     *     đã dùng — hai unique index của bảng là chốt chặn cuối cùng, không phải phép kiểm ở Java
     */
    void insert(RefundRequest request);

    Optional<RefundRequest> findById(UUID id);

    Optional<RefundRequest> findByIdempotencyKey(String key);

    /** Mới nhất trước. */
    List<RefundRequest> findByOrder(UUID orderId);

    Optional<RefundRequest> findOpenByOrder(UUID orderId);

    List<RefundRequest> findByStatus(RefundRequest.Status status, int limit);

    /**
     * Chốt quyết định, <b>chỉ khi</b> yêu cầu vẫn đang REQUESTED.
     *
     * @return {@code false} nếu đã có người quyết trước — người gọi phải đọc lại và rẽ nhánh
     */
    boolean decide(UUID id, RefundRequest.Status newStatus, String adminNote, UUID decidedBy, Instant at);

    class DuplicateRefundException extends RuntimeException {
        public DuplicateRefundException(Throwable cause) {
            super("Đơn này đã có yêu cầu hoàn tiền đang mở hoặc đã được duyệt", cause);
        }
    }
}
