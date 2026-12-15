// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.domain.port;

import com.nexaticket.kernel.refund.RefundPolicy;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Ba câu hỏi mà một lần hoàn tiền phải trả lời trước khi đụng vào đơn, mỗi câu thuộc về một service khác.
 *
 * <p>Gom vào một port vì chúng cùng một mục đích (chốt từ chối trước khi hoàn) và cùng một cách hỏng: mọi
 * lỗi mạng đều là {@link RemoteCallException}, và người gọi <b>không được đoán</b> — hoàn tiền là hành động
 * một chiều, nên không trả lời được nghĩa là không làm.
 */
public interface RefundGuardsPort {

    /**
     * Chính sách hoàn vé của sự kiện — nguồn sự thật là {@code event_rules} của ai-chatbox-service, luật
     * đánh giá là {@link RefundPolicy} dùng chung ở shared-kernel.
     *
     * @return rỗng khi chưa ai khai quy định cho sự kiện (chatbox coi đó là "mở phiếu cho người xem xét")
     */
    Optional<RefundPolicy> refundPolicyOf(UUID eventId) throws RemoteCallException;

    /**
     * Giờ bắt đầu suất diễn.
     *
     * @return rỗng khi catalog không biết suất này
     */
    Optional<Instant> showStartsAt(UUID eventId, UUID eventSessionId) throws RemoteCallException;

    /** Số vé của đơn đã được soát (CHECKED_IN) — hoàn tự động bị chặn khi con số này khác 0. */
    int checkedInTickets(UUID orderId) throws RemoteCallException;
}
