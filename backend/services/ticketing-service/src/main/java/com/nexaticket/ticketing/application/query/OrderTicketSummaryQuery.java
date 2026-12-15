// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ticketing.application.query;

import com.nexaticket.ticketing.domain.port.TicketRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Số vé của một đơn theo trạng thái, cho dịch vụ nội bộ — hiện là Ordering, gọi trước khi hoàn tiền để chặn đơn
 * có vé đã soát ({@code CHECKED_IN}).
 *
 * <p>Tồn tại như một lớp riêng vì ArchUnit cấm {@code interfaces} chạm {@code domain}: controller không được
 * cầm {@link TicketRepository}. Không đi qua {@link TicketQueries} vì đó là truy vấn của <i>khách</i> (vé có
 * ký, lọc theo người sở hữu), còn đây là bộ đếm không kèm dữ liệu vé nào.
 */
@Service
public class OrderTicketSummaryQuery {

    /** Đơn không có vé nào cho 0/0/0 — "không có vé đã soát" là câu trả lời đúng với người hỏi, không phải 404. */
    public record Summary(int valid, int checkedIn, int revoked) {}

    private final TicketRepository tickets;

    public OrderTicketSummaryQuery(TicketRepository tickets) {
        this.tickets = tickets;
    }

    public Summary of(UUID orderId) {
        var counts = tickets.countByOrder(orderId);
        return new Summary(counts.valid(), counts.checkedIn(), counts.revoked());
    }
}
