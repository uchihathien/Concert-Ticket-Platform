// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ticketing.interfaces.rest;

import com.nexaticket.ticketing.application.command.IssueTicketsHandler;
import com.nexaticket.ticketing.application.query.OrderTicketSummaryQuery;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Open Host Service — chỉ service nội bộ gọi được.
 *
 * <p>Đây là đường phát hành vé. Để lọt ra internet nghĩa là ai cũng tự in vé cho mình.
 */
@RestController
@RequestMapping("/internal/tickets")
public class InternalTicketController {

    private final IssueTicketsHandler issueTickets;
    private final OrderTicketSummaryQuery orderSummary;

    public InternalTicketController(IssueTicketsHandler issueTickets, OrderTicketSummaryQuery orderSummary) {
        this.issueTickets = issueTickets;
        this.orderSummary = orderSummary;
    }

    public record IssueRequest(
            @NotNull UUID orderId,
            @NotNull UUID eventSessionId,
            @NotNull UUID organizationId,
            @NotNull UUID userId,
            @NotEmpty List<SeatLine> seats) {

        public record SeatLine(
                UUID orderItemId,
                UUID sessionSeatId,
                String seatCode,
                String zoneCode,
                String admissionType,
                String seatLabel,
                String ticketTypeName) {}
    }

    /**
     * @param issued số vé thực sự phát mới; 0 nghĩa là lần gọi lặp, không phải lỗi
     */
    public record IssueResponse(int issued) {}

    /**
     * Số vé của một đơn theo trạng thái — ordering gọi trước khi hoàn tiền để chặn đơn có vé đã check-in.
     * Đơn không có vé nào trả 0/0/0 (chưa phát vé hoặc đơn chưa PAID), không phải 404: với người hỏi, "không có
     * vé đã soát" là câu trả lời đúng.
     */
    @GetMapping("/orders/{orderId}/summary")
    public SummaryResponse summary(@PathVariable UUID orderId) {
        var counts = orderSummary.of(orderId);
        return new SummaryResponse(counts.valid(), counts.checkedIn(), counts.revoked());
    }

    /** Hợp đồng với {@code RefundGuardsHttpAdapter.TicketSummaryResponse} của ordering-service. */
    public record SummaryResponse(int valid, int checkedIn, int revoked) {}

    @PostMapping
    public IssueResponse issue(@Valid @RequestBody IssueRequest request) {
        return new IssueResponse(issueTickets.handle(new IssueTicketsHandler.Command(
                request.orderId(),
                request.eventSessionId(),
                request.organizationId(),
                request.userId(),
                // Đường nội bộ này không tra tên người mua: nó tồn tại cho test và cho việc phát
                // lại thủ công, còn đường thật là IssueTicketsForOrderHandler — nơi tên được chụp.
                // Thêm một lời gọi sang identity ở đây là thêm một chỗ nữa để nó lệch.
                null,
                request.seats().stream()
                        .map(s -> new IssueTicketsHandler.Command.SeatLine(
                                s.orderItemId(),
                                s.sessionSeatId(),
                                s.seatCode(),
                                s.zoneCode(),
                                s.admissionType(),
                                s.seatLabel(),
                                s.ticketTypeName()))
                        .toList())));
    }
}
