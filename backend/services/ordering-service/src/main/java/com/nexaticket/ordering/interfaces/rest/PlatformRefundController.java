// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.interfaces.rest;

import com.nexaticket.ordering.application.command.RefundDecisionHandler;
import com.nexaticket.ordering.application.command.RefundRequestView;
import com.nexaticket.platform.security.tenant.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin nền tảng: hoàn tiền chủ động, duyệt / từ chối yêu cầu của khách, xem hàng đợi.
 *
 * <p>{@code requireSuperAdmin()} ở <b>từng</b> phương thức (cùng quy ước với {@code PlatformPayoutController}):
 * thêm một endpoint mà quên dòng đó thì test quyền phải bắt được, chứ không để nó mặc định mở.
 *
 * <p>Đường dẫn là {@code /v1/platform/...} theo quy ước thực tế của gateway, không phải {@code /admin/...} như
 * mô tả cũ trong {@code docs/04-operations/refunds.md}.
 */
@RestController
@RequestMapping("/v1/platform")
public class PlatformRefundController {

    private final RefundDecisionHandler handler;

    public PlatformRefundController(RefundDecisionHandler handler) {
        this.handler = handler;
    }

    public record RefundOrderBody(@NotBlank @Size(max = 1_000) String reason) {}

    public record DecisionBody(@Size(max = 1_000) String note) {}

    public record RejectBody(@NotBlank @Size(max = 1_000) String note) {}

    /**
     * Hoàn chủ động, hoặc duyệt yêu cầu đang mở của đơn. {@code Idempotency-Key} bắt buộc: gọi lại sau
     * timeout trả đúng kết quả lần đầu, không hoàn lần hai.
     */
    @PostMapping("/orders/{orderId}/refund")
    public RefundRequestView refund(
            @PathVariable UUID orderId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody RefundOrderBody body) {
        TenantContext.requireSuperAdmin();
        UUID adminId = TenantContext.requireAuthenticated().userId().value();
        return handler.refundOrder(orderId, adminId, body.reason(), idempotencyKey);
    }

    @PostMapping("/refund-requests/{requestId}/approve")
    public RefundRequestView approve(@PathVariable UUID requestId, @Valid @RequestBody DecisionBody body) {
        TenantContext.requireSuperAdmin();
        UUID adminId = TenantContext.requireAuthenticated().userId().value();
        return handler.approve(requestId, adminId, body == null ? null : body.note());
    }

    /** Lý do bắt buộc — khách đọc đúng dòng này ở màn hình theo dõi. */
    @PostMapping("/refund-requests/{requestId}/reject")
    public RefundRequestView reject(@PathVariable UUID requestId, @Valid @RequestBody RejectBody body) {
        TenantContext.requireSuperAdmin();
        UUID adminId = TenantContext.requireAuthenticated().userId().value();
        return handler.reject(requestId, adminId, body.note());
    }

    /** Hàng đợi, cũ nhất trước. Mặc định REQUESTED. */
    @GetMapping("/refund-requests")
    public List<RefundRequestView> queue(
            @RequestParam(defaultValue = "REQUESTED") String status, @RequestParam(defaultValue = "50") int limit) {
        TenantContext.requireSuperAdmin();
        return handler.queue(status, limit);
    }
}
