// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment.interfaces.rest;

import com.nexaticket.payment.application.command.RefundTransferHandlers;
import com.nexaticket.payment.application.command.RefundTransferView;
import com.nexaticket.payment.application.command.ResolveUnmatchedPaymentHandler;
import com.nexaticket.payment.application.command.UnmatchedPaymentView;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin nền tảng: hàng đợi tiền treo + giải quyết, và lệnh chuyển khoản hoàn tiền.
 *
 * <p>{@code requireSuperAdmin()} ở <b>từng</b> phương thức, cùng quy ước với {@code PlatformPayoutController}.
 * Đường dẫn {@code /v1/platform/...} theo quy ước thực tế của gateway (doc cũ ghi {@code /admin/...}).
 *
 * <p>Controller chỉ biết các view của tầng application (ArchUnit cấm {@code interfaces} chạm {@code domain}); giá
 * trị enum đi vào dưới dạng chuỗi và được kiểm ở handler — sai thì 400 {@code VALIDATION_FAILED}.
 */
@RestController
@RequestMapping("/v1/platform")
public class PlatformPaymentController {

    private final ResolveUnmatchedPaymentHandler resolve;
    private final RefundTransferHandlers refundTransfers;

    public PlatformPaymentController(ResolveUnmatchedPaymentHandler resolve, RefundTransferHandlers refundTransfers) {
        this.resolve = resolve;
        this.refundTransfers = refundTransfers;
    }

    // --- Tiền treo ---

    @GetMapping("/payments/unmatched")
    public List<UnmatchedPaymentView> unmatched(
            @RequestParam(defaultValue = "PENDING") String status, @RequestParam(defaultValue = "50") int limit) {
        TenantContext.requireSuperAdmin();
        return resolve.queueView(status, limit);
    }

    /**
     * Ba quyết định: {@code CONFIRM_PAID}, {@code REFUND}, {@code REJECT}. {@code note} bắt buộc với REJECT
     * (đóng khoản treo mà không nói lý do là cách tiền biến mất khỏi tầm nhìn). Idempotent theo khoản treo: gọi
     * lại cùng quyết định trả kết quả cũ; quyết định khác với đã chốt → 409.
     */
    @PostMapping("/payments/unmatched/{id}/resolve")
    public UnmatchedPaymentView resolve(@PathVariable UUID id, @Valid @RequestBody ResolveRequest body) {
        TenantContext.requireSuperAdmin();
        UUID adminId = TenantContext.requireAuthenticated().userId().value();
        return resolve.resolve(id, body.decision(), body.note(), adminId);
    }

    public record ResolveRequest(@NotBlank String decision, @Size(max = 1_000) String note) {}

    // --- Lệnh chuyển khoản hoàn ---

    @GetMapping("/refund-transfers")
    public List<RefundTransferView> transfers(
            @RequestParam(defaultValue = "PENDING_TRANSFER") String status,
            @RequestParam(defaultValue = "50") int limit) {
        TenantContext.requireSuperAdmin();
        return refundTransfers.queueView(status, limit);
    }

    /** Admin đã chuyển tiền cho khách; {@code bankReference} (mã giao dịch ngân hàng) bắt buộc. Idempotent. */
    @PostMapping("/refund-transfers/{id}/complete")
    public RefundTransferView complete(@PathVariable UUID id, @Valid @RequestBody CompleteRequest body) {
        TenantContext.requireSuperAdmin();
        UUID adminId = TenantContext.requireAuthenticated().userId().value();
        return refundTransfers.completeView(id, body.bankReference(), adminId);
    }

    public record CompleteRequest(@NotBlank @Size(max = 200) String bankReference) {}
}
