// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.domain.port;

import java.util.UUID;

/**
 * Gọi catalog-service để lấy tỷ lệ hoa hồng hiệu lực và kiểm mã khuyến mãi.
 *
 * <p>Bước này <b>không thay đổi gì</b> ở Catalog, nên hỏng ở đây không cần bù trừ (sagas.md §2,
 * bảng bù trừ dòng 3).
 */
public interface PricingPort {

    /**
     * @param promotionCode có thể null
     * @throws PromotionInvalidException khi mã khuyến mãi sai hoặc hết hạn
     * @throws RemoteCallException khi catalog-service không phản hồi trong hạn
     */
    Pricing resolve(UUID eventSessionId, String promotionCode, long subtotalVnd);

    /**
     * @param commissionBps tỷ lệ hoa hồng nền tảng tại thời điểm bán, điểm cơ bản (500 = 5%)
     * @param discountVnd tổng giảm giá áp cho đơn
     * @param promotion mã Catalog đã chấp nhận, null khi đơn không dùng mã
     */
    record Pricing(int commissionBps, long discountVnd, AppliedPromotion promotion) {

        public Pricing(int commissionBps, long discountVnd) {
            this(commissionBps, discountVnd, null);
        }
    }

    /**
     * Mã đã áp và giới hạn lượt dùng của nó. Catalog không đếm được lượt — đơn nằm ở đây — nên
     * Ordering kiểm giới hạn lúc ghi đơn.
     *
     * @param usageLimit tổng lượt, null là không giới hạn
     * @param perCustomerLimit lượt mỗi khách, null là không giới hạn
     */
    record AppliedPromotion(UUID promotionId, String code, Integer usageLimit, Integer perCustomerLimit) {}

    class PromotionInvalidException extends RuntimeException {
        public PromotionInvalidException(String message) {
            super(message);
        }
    }
}
