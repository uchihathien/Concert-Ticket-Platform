// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.infrastructure.http;

import com.nexaticket.kernel.refund.RefundPolicy;
import com.nexaticket.ordering.domain.port.RefundGuardsPort;
import com.nexaticket.ordering.domain.port.RemoteCallException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Anti-Corruption Layer cho ba câu hỏi chốt-từ-chối của một lần hoàn tiền (xem {@link RefundGuardsPort}).
 *
 * <p>Mọi lỗi mạng / 5xx đều thành {@link RemoteCallException}, KHÔNG BAO GIỜ thành một câu trả lời giả
 * ("không có chính sách", "không có vé đã soát"): hoàn tiền là hành động một chiều, và đoán sai ở đây nghĩa
 * là hoàn tiền cho người đã vào cửa hoặc bỏ qua chính sách mà ban tổ chức đã khai.
 */
@Component
public class RefundGuardsHttpAdapter implements RefundGuardsPort {

    private static final String AI_CHATBOX = "ai-chatbox-service";
    private static final String CATALOG = "catalog-service";
    private static final String TICKETING = "ticketing-service";

    private final RestClient aiChatbox;
    private final RestClient catalog;
    private final RestClient ticketing;

    public RefundGuardsHttpAdapter(
            @Qualifier("aiChatboxClient") RestClient aiChatbox,
            @Qualifier("catalogClient") RestClient catalog,
            @Qualifier("ticketingClient") RestClient ticketing) {
        this.aiChatbox = aiChatbox;
        this.catalog = catalog;
        this.ticketing = ticketing;
    }

    @Override
    public Optional<RefundPolicy> refundPolicyOf(UUID eventId) {
        try {
            PolicyResponse response = aiChatbox
                    .get()
                    .uri("/internal/refund-policies/{eventId}", eventId)
                    .retrieve()
                    .body(PolicyResponse.class);
            if (response == null) {
                throw new RemoteCallException(AI_CHATBOX, "Chính sách hoàn vé trả body rỗng", null);
            }
            return response.defined()
                    ? Optional.of(new RefundPolicy(response.allowed(), response.windowHours()))
                    : Optional.empty();
        } catch (RemoteCallException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new RemoteCallException(AI_CHATBOX, "Không hỏi được chính sách hoàn vé của sự kiện " + eventId, e);
        }
    }

    @Override
    public Optional<Instant> showStartsAt(UUID eventId, UUID eventSessionId) {
        try {
            List<ScheduleResponse> schedules = catalog.get()
                    .uri(uri -> uri.path("/internal/events/schedules")
                            .queryParam("eventIds", eventId)
                            .build())
                    .retrieve()
                    .body(new ParameterizedTypeReference<List<ScheduleResponse>>() {});
            if (schedules == null) {
                throw new RemoteCallException(CATALOG, "Lịch diễn trả body rỗng", null);
            }
            return schedules.stream()
                    .filter(s -> eventId.equals(s.eventId()))
                    .flatMap(s -> s.sessions() == null
                            ? java.util.stream.Stream.<SessionResponse>empty()
                            : s.sessions().stream())
                    .filter(s -> eventSessionId.equals(s.eventSessionId()))
                    .map(SessionResponse::startsAt)
                    .findFirst();
        } catch (RemoteCallException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new RemoteCallException(CATALOG, "Không hỏi được giờ diễn của suất " + eventSessionId, e);
        }
    }

    @Override
    public int checkedInTickets(UUID orderId) {
        try {
            TicketSummaryResponse response = ticketing
                    .get()
                    .uri("/internal/tickets/orders/{orderId}/summary", orderId)
                    .retrieve()
                    .body(TicketSummaryResponse.class);
            if (response == null) {
                throw new RemoteCallException(TICKETING, "Tóm tắt vé trả body rỗng", null);
            }
            return response.checkedIn();
        } catch (RemoteCallException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new RemoteCallException(TICKETING, "Không hỏi được trạng thái soát vé của đơn " + orderId, e);
        }
    }

    // --- Hình dạng JSON của các service kia: chỉ tồn tại trong lớp này ---

    /** Hợp đồng với {@code InternalRefundPolicyController} của ai-chatbox-service. */
    record PolicyResponse(boolean defined, boolean allowed, int windowHours) {}

    record ScheduleResponse(UUID eventId, List<SessionResponse> sessions) {}

    record SessionResponse(UUID eventSessionId, Instant startsAt) {}

    /** Hợp đồng với {@code InternalTicketController} của ticketing-service. */
    record TicketSummaryResponse(int valid, int checkedIn, int revoked) {}
}
