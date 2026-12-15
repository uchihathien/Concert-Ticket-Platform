// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.interfaces.rest;

import com.nexaticket.ordering.application.command.RefundRequestView;
import com.nexaticket.ordering.application.command.RequestRefundHandler;
import com.nexaticket.platform.security.tenant.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Khách gửi yêu cầu hoàn tiền cho đơn của mình và theo dõi tiến độ.
 *
 * <p>Gửi yêu cầu <b>không</b> hoàn tiền: nó mở một dòng REQUESTED cho admin xem. Khách thấy trạng thái
 * ({@code REQUESTED / APPROVED / REJECTED}) và, khi bị từ chối, đúng dòng {@code adminNote} mà admin buộc phải
 * nhập. {@code POST} nằm dưới {@code /v1/orders} nên filter của starter-idempotency đã bắt buộc
 * {@code Idempotency-Key}; chính khoá đó cũng đi vào cột {@code idempotency_key}.
 */
@RestController
@RequestMapping("/v1/orders/{orderId}")
public class RefundController {

    private final RequestRefundHandler handler;

    public RefundController(RequestRefundHandler handler) {
        this.handler = handler;
    }

    public record RefundRequestBody(@NotBlank @Size(max = 1_000) String reason) {}

    @PostMapping("/refund-requests")
    @ResponseStatus(HttpStatus.CREATED)
    public CustomerRefundView request(
            @PathVariable UUID orderId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody RefundRequestBody body) {
        UUID userId = TenantContext.requireAuthenticated().userId().value();
        return CustomerRefundView.of(handler.handle(orderId, userId, body.reason(), idempotencyKey));
    }

    /** Mới nhất trước; mỗi dòng là một lần xin, kèm trạng thái và lý do từ chối nếu có. */
    @GetMapping("/refund-requests")
    public List<CustomerRefundView> history(@PathVariable UUID orderId) {
        UUID userId = TenantContext.requireAuthenticated().userId().value();
        return handler.history(orderId, userId).stream()
                .map(CustomerRefundView::of)
                .toList();
    }

    /**
     * Cố ý không có {@code decidedBy} và {@code source}: khách không cần biết admin nào quyết, và đó là dữ liệu
     * nhân sự của nền tảng.
     */
    public record CustomerRefundView(
            UUID id,
            UUID orderId,
            String status,
            String reason,
            String adminNote,
            long refundAmountVnd,
            Instant requestedAt,
            Instant decidedAt) {

        static CustomerRefundView of(RefundRequestView r) {
            return new CustomerRefundView(
                    r.id(),
                    r.orderId(),
                    r.status(),
                    r.reason(),
                    r.adminNote(),
                    r.refundAmountVnd(),
                    r.requestedAt(),
                    r.decidedAt());
        }
    }
}
