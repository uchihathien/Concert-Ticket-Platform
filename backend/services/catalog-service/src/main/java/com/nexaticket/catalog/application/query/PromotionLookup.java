// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog.application.query;

import com.nexaticket.catalog.domain.model.Promotion;
import java.util.Optional;
import java.util.UUID;

/** Hai phép đọc mà báo giá cần: suất thuộc ai, và mã của tổ chức đó. */
public interface PromotionLookup {

    Optional<SessionOwner> ownerOfSession(UUID eventSessionId);

    /** Mã được chuẩn hoá (chữ hoa, bỏ khoảng trắng) trước khi tìm. */
    Optional<Promotion> findByCode(UUID organizationId, String code);

    record SessionOwner(UUID eventId, UUID organizationId) {}
}
