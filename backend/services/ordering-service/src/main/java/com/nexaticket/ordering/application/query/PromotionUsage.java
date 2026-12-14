// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.application.query;

import java.util.List;
import java.util.UUID;

/**
 * Hiệu quả của từng mã khuyến mãi trong một tổ chức, tính trên toàn bộ đơn từ trước tới nay.
 *
 * @param usedCount số lượt đang bị giữ — chính con số Ordering so với giới hạn khi ghi đơn
 * @param paidOrders số đơn đã thanh toán có dùng mã
 * @param discountVnd tổng tiền đã giảm trên đơn đã thanh toán
 * @param revenueVnd doanh thu (sau giảm) của đơn đã thanh toán
 */
public record PromotionUsage(
        UUID promotionId, String code, long usedCount, long paidOrders, long discountVnd, long revenueVnd) {

    public interface Reader {
        List<PromotionUsage> ofOrganization(UUID organizationId);
    }
}
