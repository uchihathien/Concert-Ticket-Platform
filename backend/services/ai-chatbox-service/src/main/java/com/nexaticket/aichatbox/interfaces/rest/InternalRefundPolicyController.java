// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.aichatbox.interfaces.rest;

import com.nexaticket.aichatbox.application.knowledge.KnowledgeBaseUseCase;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Chính sách hoàn vé của một sự kiện — <b>chỉ service nội bộ gọi được</b>.
 *
 * <p>Đây là chỗ ordering-service lấy quy tắc hoàn tiền. Nguồn sự thật vẫn là bảng {@code event_rules} mà
 * người soạn tri thức nhập (không có bản sao thứ hai nào ở ordering), và luật đánh giá là một class duy nhất
 * trong shared-kernel ({@code RefundPolicy}) mà chatbox cũng dùng — nên trợ lý nói "được hoàn" thì nút hoàn
 * tiền của trang đơn hàng cũng nói như vậy.
 *
 * <p>Sự kiện <b>chưa có quy định</b> trả {@code defined=false} chứ không phải 404 hay {@code allowed=false}:
 * bên gọi cần phân biệt "chưa ai khai" (chatbox mở phiếu cho người xem xét) với "đã khai là không hoàn".
 */
@RestController
@RequestMapping("/internal/refund-policies")
public class InternalRefundPolicyController {

    private final KnowledgeBaseUseCase knowledge;

    public InternalRefundPolicyController(KnowledgeBaseUseCase knowledge) {
        this.knowledge = knowledge;
    }

    /** Tên field là hợp đồng với {@code RefundPolicyHttpAdapter} của ordering-service. */
    public record PolicyResponse(boolean defined, boolean allowed, int windowHours) {}

    @GetMapping("/{eventId}")
    public PolicyResponse get(@PathVariable UUID eventId) {
        return knowledge
                .publishedRefundPolicy(eventId)
                .map(p -> new PolicyResponse(true, p.allowed(), p.windowHours()))
                .orElseGet(() -> new PolicyResponse(false, false, 0));
    }
}
