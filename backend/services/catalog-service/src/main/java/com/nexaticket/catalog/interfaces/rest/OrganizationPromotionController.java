// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog.interfaces.rest;

import com.nexaticket.catalog.application.promotion.PromotionService;
import com.nexaticket.catalog.application.promotion.PromotionView;
import com.nexaticket.kernel.access.Permission;
import com.nexaticket.platform.security.annotation.RequiresPermission;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Ban tổ chức quản lý mã khuyến mãi.
 *
 * <p>TenantFilter đã kiểm người gọi thuộc tổ chức trên đường dẫn; {@code CATALOG_MANAGE} loại nhân
 * viên soát vé. Luật nghiệp vụ (định dạng mã, phần trăm ≤ 100, khung giờ…) nằm ở domain và trả 400
 * kèm câu tiếng Việt.
 */
@RestController
@RequestMapping("/v1/organizations/{organizationId}/promotions")
@RequiresPermission(Permission.CATALOG_MANAGE)
public class OrganizationPromotionController {

    private final PromotionService promotions;

    public OrganizationPromotionController(PromotionService promotions) {
        this.promotions = promotions;
    }

    public record PromotionRequest(
            @NotBlank String code,
            @NotBlank String name,
            String description,
            @NotBlank String discountType,
            long discountValue,
            Long maxDiscountVnd,
            Long minOrderVnd,
            UUID eventId,
            Instant startsAt,
            Instant endsAt,
            Integer usageLimit,
            Integer perCustomerLimit,
            Boolean active) {

        PromotionView.Input toInput() {
            return new PromotionView.Input(
                    code,
                    name,
                    description,
                    discountType,
                    discountValue,
                    maxDiscountVnd,
                    minOrderVnd,
                    eventId,
                    startsAt,
                    endsAt,
                    usageLimit,
                    perCustomerLimit,
                    active);
        }
    }

    @GetMapping
    public List<PromotionView> list(@PathVariable UUID organizationId) {
        return promotions.list(organizationId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PromotionView create(@PathVariable UUID organizationId, @Valid @RequestBody PromotionRequest request) {
        return promotions.create(organizationId, request.toInput());
    }

    @PutMapping("/{promotionId}")
    public PromotionView update(
            @PathVariable UUID organizationId,
            @PathVariable UUID promotionId,
            @Valid @RequestBody PromotionRequest request) {
        return promotions.update(organizationId, promotionId, request.toInput());
    }

    @DeleteMapping("/{promotionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID organizationId, @PathVariable UUID promotionId) {
        promotions.delete(organizationId, promotionId);
    }
}
