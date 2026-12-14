// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog.application.promotion;

import com.nexaticket.catalog.application.CatalogAccess;
import com.nexaticket.catalog.application.CatalogErrorCode;
import com.nexaticket.catalog.domain.model.Promotion;
import com.nexaticket.catalog.domain.port.PromotionRepository;
import com.nexaticket.platform.web.error.ApiException;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ban tổ chức quản lý mã khuyến mãi của mình.
 *
 * <p>Quyền là {@code CATALOG_MANAGE} — cùng quyền dựng và mở bán sự kiện. Mã giảm giá là một phần
 * của việc bán vé, không phải việc động tới tiền của tổ chức như tài khoản ngân hàng.
 */
@Service
public class PromotionService {

    private final PromotionRepository promotions;
    private final CatalogAccess access;
    private final Clock clock;

    public PromotionService(PromotionRepository promotions, CatalogAccess access, Clock clock) {
        this.promotions = promotions;
        this.access = access;
        this.clock = clock;
    }

    public List<PromotionView> list(UUID organizationId) {
        access.requireCatalogManager(organizationId);
        return promotions.list(organizationId).stream()
                .map(l -> PromotionView.of(l.promotion(), l.eventTitle()))
                .toList();
    }

    @Transactional
    public PromotionView create(UUID organizationId, PromotionView.Input input) {
        access.requireCatalogManager(organizationId);
        Promotion.Terms terms = input.toTerms();
        requireOwnEvent(organizationId, terms);
        Promotion promotion = Promotion.create(organizationId, terms, clock.instant());
        try {
            promotions.insert(promotion);
        } catch (PromotionRepository.DuplicateCodeException e) {
            throw codeTaken(terms.code());
        }
        return PromotionView.of(promotion, null);
    }

    @Transactional
    public PromotionView update(UUID organizationId, UUID promotionId, PromotionView.Input input) {
        access.requireCatalogManager(organizationId);
        Promotion.Terms terms = input.toTerms();
        requireOwnEvent(organizationId, terms);
        Promotion promotion = promotions.find(organizationId, promotionId).orElseThrow(PromotionService::notFound);
        promotion.revise(terms);
        try {
            promotions.update(promotion);
        } catch (PromotionRepository.DuplicateCodeException e) {
            throw codeTaken(terms.code());
        }
        return PromotionView.of(promotion, null);
    }

    @Transactional
    public void delete(UUID organizationId, UUID promotionId) {
        access.requireCatalogManager(organizationId);
        if (!promotions.delete(organizationId, promotionId)) {
            throw notFound();
        }
    }

    /**
     * Gói mã vào một sự kiện của tổ chức khác thì mã ấy vô dụng — Pricing tìm mã theo tổ chức của
     * suất diễn — nhưng vẫn để lại một tham chiếu chéo tổ chức trong database. Từ chối từ đầu.
     */
    private void requireOwnEvent(UUID organizationId, Promotion.Terms terms) {
        if (terms.eventId() != null && !promotions.eventBelongsTo(terms.eventId(), organizationId)) {
            throw new ApiException(CatalogErrorCode.EVENT_NOT_FOUND, "Sự kiện không thuộc tổ chức này");
        }
    }

    private static ApiException notFound() {
        return new ApiException(CatalogErrorCode.PROMOTION_NOT_FOUND, "Không tìm thấy mã khuyến mãi");
    }

    private static ApiException codeTaken(String code) {
        return new ApiException(CatalogErrorCode.PROMOTION_CODE_TAKEN, "Mã " + code + " đã tồn tại");
    }
}
