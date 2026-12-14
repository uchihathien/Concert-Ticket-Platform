// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog.domain.model;

import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Mã khuyến mãi của một tổ chức.
 *
 * <p>Aggregate tự kiểm luật của chính nó — loại giảm, giá trị, khung thời gian, đơn tối thiểu — và
 * tự tính số tiền giảm. Số lượt đã dùng thì không: lượt dùng là đơn hàng, và đơn hàng ở Ordering
 * (xem V0108).
 *
 * <p>Dữ liệu sai bị từ chối bằng {@link IllegalArgumentException} kèm câu tiếng Việt; advice của
 * service biến nó thành 400 có thông điệp cho màn hình quản trị.
 */
public final class Promotion {

    /** Mức trả tối thiểu sau giảm: cổng thanh toán không mở được giao dịch 0đ. */
    public static final long MIN_PAYABLE_VND = 10_000;

    private static final Pattern CODE = Pattern.compile("^[A-Z0-9_-]{3,32}$");

    public enum DiscountType {
        PERCENT,
        FIXED_AMOUNT
    }

    /** Vì sao mã không dùng được cho đơn này. Câu chữ hiện thẳng cho khách. */
    public enum Rejection {
        INACTIVE("Mã khuyến mãi đã ngừng áp dụng"),
        NOT_STARTED("Mã khuyến mãi chưa đến thời gian áp dụng"),
        EXPIRED("Mã khuyến mãi đã hết hạn"),
        WRONG_EVENT("Mã khuyến mãi không áp dụng cho sự kiện này"),
        BELOW_MINIMUM("Đơn chưa đạt giá trị tối thiểu để dùng mã"),
        NOTHING_TO_DISCOUNT("Đơn này không đủ giá trị để áp mã giảm giá");

        private final String message;

        Rejection(String message) {
            this.message = message;
        }

        public String message() {
            return message;
        }
    }

    /** Kết quả áp mã: hoặc số tiền giảm, hoặc lý do từ chối. */
    public record Application(long discountVnd, Rejection rejection) {
        public boolean accepted() {
            return rejection == null;
        }
    }

    /** Phần ban tổ chức khai — dùng chung cho tạo mới và sửa. */
    public record Terms(
            String code,
            String name,
            String description,
            DiscountType discountType,
            long discountValue,
            Long maxDiscountVnd,
            long minOrderVnd,
            UUID eventId,
            Instant startsAt,
            Instant endsAt,
            Integer usageLimit,
            Integer perCustomerLimit,
            boolean active) {

        public Terms {
            code = normalizeCode(code);
            if (!CODE.matcher(code).matches()) {
                throw new IllegalArgumentException("Mã chỉ gồm chữ, số, '-' hoặc '_', dài 3–32 ký tự");
            }
            name = name == null ? "" : name.trim();
            if (name.isEmpty() || name.length() > 200) {
                throw new IllegalArgumentException("Tên chương trình không được trống và tối đa 200 ký tự");
            }
            description = description == null || description.isBlank() ? null : description.trim();
            Objects.requireNonNull(discountType, "Thiếu loại giảm giá");
            if (discountValue <= 0) {
                throw new IllegalArgumentException("Giá trị giảm phải lớn hơn 0");
            }
            if (discountType == DiscountType.PERCENT && discountValue > 100) {
                throw new IllegalArgumentException("Giảm theo phần trăm tối đa 100%");
            }
            if (discountType == DiscountType.FIXED_AMOUNT) {
                // Trần chỉ có nghĩa với mã phần trăm; mã cố định thì giá trị đã là trần.
                maxDiscountVnd = null;
            }
            if (maxDiscountVnd != null && maxDiscountVnd <= 0) {
                throw new IllegalArgumentException("Mức giảm tối đa phải lớn hơn 0");
            }
            if (minOrderVnd < 0) {
                throw new IllegalArgumentException("Giá trị đơn tối thiểu không được âm");
            }
            if (startsAt != null && endsAt != null && !startsAt.isBefore(endsAt)) {
                throw new IllegalArgumentException("Thời điểm kết thúc phải sau thời điểm bắt đầu");
            }
            if (usageLimit != null && usageLimit <= 0) {
                throw new IllegalArgumentException("Tổng lượt dùng phải lớn hơn 0");
            }
            if (perCustomerLimit != null && perCustomerLimit <= 0) {
                throw new IllegalArgumentException("Lượt dùng mỗi khách phải lớn hơn 0");
            }
            if (usageLimit != null && perCustomerLimit != null && perCustomerLimit > usageLimit) {
                throw new IllegalArgumentException("Lượt dùng mỗi khách không được vượt tổng lượt dùng");
            }
        }
    }

    private final UUID id;
    private final UUID organizationId;
    private Terms terms;
    private final Instant createdAt;

    private Promotion(UUID id, UUID organizationId, Terms terms, Instant createdAt) {
        this.id = Objects.requireNonNull(id);
        this.organizationId = Objects.requireNonNull(organizationId);
        this.terms = Objects.requireNonNull(terms);
        this.createdAt = createdAt;
    }

    public static Promotion create(UUID organizationId, Terms terms, Instant now) {
        return new Promotion(UUID.randomUUID(), organizationId, terms, now);
    }

    public static Promotion rehydrate(UUID id, UUID organizationId, Terms terms, Instant createdAt) {
        return new Promotion(id, organizationId, terms, createdAt);
    }

    public void revise(Terms revised) {
        this.terms = Objects.requireNonNull(revised);
    }

    /** Chữ hoa, bỏ khoảng trắng hai đầu — khách gõ "giam50 " vẫn khớp mã GIAM50. */
    public static String normalizeCode(String raw) {
        return raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
    }

    /**
     * Áp mã cho một đơn.
     *
     * <p>Mức giảm bị kẹp để khách vẫn trả ít nhất {@link #MIN_PAYABLE_VND}: mã 100% hay mã cố định
     * lớn hơn giá vé không được biến đơn thành 0đ, vì cổng thanh toán không nhận giao dịch 0đ và đơn
     * sẽ kẹt ở bước mở thanh toán.
     *
     * @param eventId sự kiện của suất đang mua
     */
    public Application apply(UUID eventId, long subtotalVnd, Instant now) {
        if (!terms.active()) {
            return rejected(Rejection.INACTIVE);
        }
        if (terms.startsAt() != null && now.isBefore(terms.startsAt())) {
            return rejected(Rejection.NOT_STARTED);
        }
        if (terms.endsAt() != null && !now.isBefore(terms.endsAt())) {
            return rejected(Rejection.EXPIRED);
        }
        if (terms.eventId() != null && !terms.eventId().equals(eventId)) {
            return rejected(Rejection.WRONG_EVENT);
        }
        if (subtotalVnd < terms.minOrderVnd()) {
            return rejected(Rejection.BELOW_MINIMUM);
        }
        long raw = terms.discountType() == DiscountType.PERCENT
                ? Math.floorDiv(subtotalVnd * terms.discountValue(), 100)
                : terms.discountValue();
        if (terms.maxDiscountVnd() != null) {
            raw = Math.min(raw, terms.maxDiscountVnd());
        }
        long discount = Math.min(raw, Math.max(0, subtotalVnd - MIN_PAYABLE_VND));
        if (discount <= 0) {
            return rejected(Rejection.NOTHING_TO_DISCOUNT);
        }
        return new Application(discount, null);
    }

    private static Application rejected(Rejection reason) {
        return new Application(0, reason);
    }

    public UUID id() {
        return id;
    }

    public UUID organizationId() {
        return organizationId;
    }

    public Terms terms() {
        return terms;
    }

    public String code() {
        return terms.code();
    }

    public Instant createdAt() {
        return createdAt;
    }
}
