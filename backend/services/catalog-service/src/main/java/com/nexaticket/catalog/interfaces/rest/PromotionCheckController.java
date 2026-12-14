// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog.interfaces.rest;

import com.nexaticket.catalog.application.query.PricingQuery;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Khách thử mã ở trang thanh toán, trước khi đặt đơn.
 *
 * <p>Chỉ là <b>xem trước</b>: số tiền giảm thật do Ordering hỏi lại Catalog lúc đặt đơn, từ tạm tính
 * nó tự cộng — {@code subtotalVnd} ở đây do trình duyệt gửi nên không đáng tin cho việc gì khác
 * ngoài hiển thị. Lượt dùng còn lại cũng chỉ được kiểm lúc đặt đơn.
 *
 * <p>Nằm dưới {@code /v1/events/**} — nhóm đường công khai đã mở sẵn ở gateway và security. Trả
 * 422 {@code PROMOTION_INVALID} kèm lý do khi mã không dùng được.
 */
@RestController
@RequestMapping("/v1/events/sessions/{eventSessionId}/promotion-check")
@Validated
public class PromotionCheckController {

    private final PricingQuery pricing;

    public PromotionCheckController(PricingQuery pricing) {
        this.pricing = pricing;
    }

    public record PromotionCheck(String code, long discountVnd) {}

    @GetMapping
    public PromotionCheck check(
            @PathVariable UUID eventSessionId,
            @RequestParam @NotBlank String code,
            @RequestParam @PositiveOrZero long subtotalVnd) {
        PricingQuery.Pricing quote = pricing.resolve(eventSessionId, code, subtotalVnd);
        return new PromotionCheck(quote.promotion().code(), quote.discountVnd());
    }
}
