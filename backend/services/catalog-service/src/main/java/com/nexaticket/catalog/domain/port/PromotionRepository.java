// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog.domain.port;

import com.nexaticket.catalog.domain.model.Promotion;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Kho mã khuyến mãi. Mọi phép đọc theo tổ chức đều lọc {@code organization_id} trong SQL. */
public interface PromotionRepository {

    /** @throws DuplicateCodeException khi tổ chức đã có mã trùng */
    void insert(Promotion promotion);

    /** @throws DuplicateCodeException khi đổi sang một mã tổ chức đã có */
    void update(Promotion promotion);

    boolean delete(UUID organizationId, UUID promotionId);

    Optional<Promotion> find(UUID organizationId, UUID promotionId);

    /** Mã kèm tên sự kiện nó gói gọn (null khi áp cho mọi sự kiện), mới nhất trước. */
    List<Listed> list(UUID organizationId);

    boolean eventBelongsTo(UUID eventId, UUID organizationId);

    record Listed(Promotion promotion, String eventTitle) {}

    class DuplicateCodeException extends RuntimeException {
        public DuplicateCodeException(String code) {
            super("Mã " + code + " đã tồn tại trong tổ chức");
        }
    }
}
