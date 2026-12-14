// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog.application.promotion;

import com.nexaticket.catalog.domain.model.Promotion;
import java.time.Instant;
import java.util.UUID;

/** Mã khuyến mãi như màn hình quản trị thấy. {@code discountType}: PERCENT hoặc FIXED_AMOUNT. */
public record PromotionView(
        UUID id,
        String code,
        String name,
        String description,
        String discountType,
        long discountValue,
        Long maxDiscountVnd,
        long minOrderVnd,
        UUID eventId,
        String eventTitle,
        Instant startsAt,
        Instant endsAt,
        Integer usageLimit,
        Integer perCustomerLimit,
        boolean active,
        Instant createdAt) {

    static PromotionView of(Promotion p, String eventTitle) {
        Promotion.Terms t = p.terms();
        return new PromotionView(
                p.id(),
                t.code(),
                t.name(),
                t.description(),
                t.discountType().name(),
                t.discountValue(),
                t.maxDiscountVnd(),
                t.minOrderVnd(),
                t.eventId(),
                eventTitle,
                t.startsAt(),
                t.endsAt(),
                t.usageLimit(),
                t.perCustomerLimit(),
                t.active(),
                p.createdAt());
    }

    /** Thứ ban tổ chức gửi lên khi tạo hay sửa. Luật nằm ở {@link Promotion.Terms}. */
    public record Input(
            String code,
            String name,
            String description,
            String discountType,
            long discountValue,
            Long maxDiscountVnd,
            Long minOrderVnd,
            UUID eventId,
            Instant startsAt,
            Instant endsAt,
            Integer usageLimit,
            Integer perCustomerLimit,
            Boolean active) {

        Promotion.Terms toTerms() {
            Promotion.DiscountType type;
            try {
                type = Promotion.DiscountType.valueOf(discountType == null ? "" : discountType.trim());
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Loại giảm giá phải là PERCENT hoặc FIXED_AMOUNT");
            }
            return new Promotion.Terms(
                    code,
                    name,
                    description,
                    type,
                    discountValue,
                    maxDiscountVnd,
                    minOrderVnd == null ? 0 : minOrderVnd,
                    eventId,
                    startsAt,
                    endsAt,
                    usageLimit,
                    perCustomerLimit,
                    active == null || active);
        }
    }
}
