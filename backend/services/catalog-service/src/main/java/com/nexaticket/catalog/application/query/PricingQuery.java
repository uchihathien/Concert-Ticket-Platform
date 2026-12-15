// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog.application.query;

import com.nexaticket.catalog.application.CatalogErrorCode;
import com.nexaticket.catalog.application.CatalogProperties;
import com.nexaticket.catalog.domain.model.Promotion;
import com.nexaticket.platform.web.error.ApiException;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Báo giá cho một lần checkout: hoa hồng nền tảng và giảm giá.
 *
 * <p>Ordering hỏi hai con số này ở bước 3 của saga, sau khi đã đặt được chỗ và trước khi ghi đơn.
 * Nó <b>không</b> hỏi giá vé — giá đã nằm trong bản sao tồn kho của Inventory và được cộng ở đó.
 * Ranh giới ấy là điều làm cho giá không can thiệp được từ phía khách: request tạo đơn chỉ mang
 * {@code holdId}, không mang tiền.
 *
 * <p><b>Chỉ báo giá cho sự kiện đang bán.</b> Sự kiện đã rút xuống hoặc đã huỷ nhận
 * {@code EVENT_NOT_ON_SALE}; ordering coi mọi lỗi 4xx khác {@code PROMOTION_INVALID} là bước 3 thất
 * bại và bù trừ — nhả chỗ, không ghi đơn. Đó là thứ làm cho nút "huỷ sự kiện" có hiệu lực ngay, chứ
 * không phải sau khi một message tới được Inventory.
 *
 * <p><b>Hoa hồng đến từ cấu hình nền tảng, không từ database.</b> Ở MVP mọi tổ chức chung một tỷ
 * lệ (custodial-funds.md §N1). Khi có hợp đồng riêng theo tổ chức thì chỗ đọc sẽ đổi, còn hợp đồng
 * với Ordering thì không — nó vẫn hỏi đúng một câu và nhận đúng hai con số.
 *
 * <p><b>Khuyến mãi</b>: mã được tìm theo tổ chức sở hữu suất diễn, nên mã của tổ chức khác không
 * bao giờ khớp. Mã sai hay không thoả điều kiện trả {@code PROMOTION_INVALID} kèm lý do tiếng Việt —
 * im lặng bỏ qua mã sẽ khiến khách tưởng đã được giảm rồi thấy tổng tiền không đổi.
 *
 * <p>Giới hạn lượt dùng <b>không</b> kiểm ở đây: Catalog không biết đã có bao nhiêu đơn. Nó trả
 * {@code promotionId} cùng hai giới hạn, và Ordering kiểm khi ghi đơn — trong cùng transaction với
 * việc ghi, dưới khoá theo mã, để hai khách cùng giành lượt cuối không cùng lọt.
 */
@Service
public class PricingQuery {

    private final CatalogQueries queries;
    private final CatalogProperties properties;
    private final PromotionLookup promotions;
    private final Clock clock;

    public PricingQuery(CatalogQueries queries, CatalogProperties properties, PromotionLookup promotions, Clock clock) {
        this.queries = queries;
        this.properties = properties;
        this.promotions = promotions;
        this.clock = clock;
    }

    /**
     * @param commissionBps điểm cơ bản, 500 = 5%
     * @param discountVnd giảm giá cho cả đơn; Ordering tự chia xuống từng dòng
     * @param promotion mã đã áp, null khi không dùng mã
     */
    public record Pricing(int commissionBps, long discountVnd, AppliedPromotion promotion) {

        public Pricing(int commissionBps, long discountVnd) {
            this(commissionBps, discountVnd, null);
        }
    }

    /** Thứ Ordering cần để kiểm lượt dùng khi ghi đơn. Giới hạn null là không giới hạn. */
    public record AppliedPromotion(UUID promotionId, String code, Integer usageLimit, Integer perCustomerLimit) {}

    public Pricing resolve(UUID eventSessionId, String promotionCode, long subtotalVnd) {
        if (subtotalVnd < 0) {
            throw new ApiException(
                    com.nexaticket.platform.web.error.ErrorCode.Common.VALIDATION_FAILED,
                    "Tạm tính không được âm: " + subtotalVnd);
        }
        if (promotionCode == null || promotionCode.isBlank()) {
            if (!queries.sessionExists(eventSessionId)) {
                throw new ApiException(CatalogErrorCode.SESSION_NOT_FOUND, "Event session not found");
            }
            requireOnSale(eventSessionId);
            return new Pricing(properties.commissionBps(), 0L);
        }
        PromotionLookup.SessionOwner owner = promotions
                .ownerOfSession(eventSessionId)
                .orElseThrow(() -> new ApiException(CatalogErrorCode.SESSION_NOT_FOUND, "Event session not found"));
        // Trước khi xét mã: sự kiện không còn bán thì mã đúng hay sai cũng không đổi được câu trả lời.
        requireOnSale(eventSessionId);
        Promotion promotion = promotions
                .findByCode(owner.organizationId(), promotionCode)
                .orElseThrow(() -> invalid("Mã khuyến mãi không tồn tại"));
        Promotion.Application applied = promotion.apply(owner.eventId(), subtotalVnd, clock.instant());
        if (!applied.accepted()) {
            throw invalid(applied.rejection().message());
        }
        Promotion.Terms terms = promotion.terms();
        return new Pricing(
                properties.commissionBps(),
                applied.discountVnd(),
                new AppliedPromotion(promotion.id(), terms.code(), terms.usageLimit(), terms.perCustomerLimit()));
    }

    /**
     * Chốt đồng bộ cho "huỷ/rút thì dừng bán". Message sang Inventory đi qua hàng đợi và có độ trễ;
     * câu hỏi giá này thì không, và ordering hỏi nó trước khi ghi đơn.
     */
    private void requireOnSale(UUID eventSessionId) {
        if (!queries.sessionOnSale(eventSessionId)) {
            throw new ApiException(CatalogErrorCode.EVENT_NOT_ON_SALE, "Event is not on sale");
        }
    }

    private static ApiException invalid(String reason) {
        return new ApiException(CatalogErrorCode.PROMOTION_INVALID, reason);
    }
}
