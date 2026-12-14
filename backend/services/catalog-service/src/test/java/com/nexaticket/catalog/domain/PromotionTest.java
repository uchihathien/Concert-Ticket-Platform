// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexaticket.catalog.domain.model.Promotion;
import com.nexaticket.catalog.domain.model.Promotion.DiscountType;
import com.nexaticket.catalog.domain.model.Promotion.Rejection;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PromotionTest {

    private static final Instant NOW = Instant.parse("2026-12-14T05:00:00Z");
    private static final UUID EVENT = UUID.randomUUID();

    private static Promotion.Terms terms(DiscountType type, long value, Long cap, long minOrder) {
        return new Promotion.Terms(
                "giam10 ", "Giảm giá", null, type, value, cap, minOrder, null, null, null, null, null, true);
    }

    private static Promotion promo(Promotion.Terms terms) {
        return Promotion.create(UUID.randomUUID(), terms, NOW);
    }

    @Nested
    @DisplayName("Tính tiền giảm")
    class TinhTien {

        @Test
        @DisplayName("phần trăm làm tròn xuống")
        void phan_tram() {
            var applied = promo(terms(DiscountType.PERCENT, 15, null, 0)).apply(EVENT, 333_333, NOW);
            assertThat(applied.discountVnd()).isEqualTo(49_999);
        }

        @Test
        @DisplayName("phần trăm bị kẹp bởi mức giảm tối đa")
        void tran_giam() {
            var applied = promo(terms(DiscountType.PERCENT, 50, 200_000L, 0)).apply(EVENT, 2_000_000, NOW);
            assertThat(applied.discountVnd()).isEqualTo(200_000);
        }

        @Test
        @DisplayName("số tiền cố định")
        void co_dinh() {
            var applied =
                    promo(terms(DiscountType.FIXED_AMOUNT, 50_000, null, 0)).apply(EVENT, 500_000, NOW);
            assertThat(applied.discountVnd()).isEqualTo(50_000);
        }

        @Test
        @DisplayName("không bao giờ giảm xuống dưới mức trả tối thiểu — cổng thanh toán không nhận 0đ")
        void giu_muc_tra_toi_thieu() {
            var full = promo(terms(DiscountType.PERCENT, 100, null, 0)).apply(EVENT, 300_000, NOW);
            assertThat(full.discountVnd()).isEqualTo(300_000 - Promotion.MIN_PAYABLE_VND);

            var big =
                    promo(terms(DiscountType.FIXED_AMOUNT, 1_000_000, null, 0)).apply(EVENT, 300_000, NOW);
            assertThat(big.discountVnd()).isEqualTo(300_000 - Promotion.MIN_PAYABLE_VND);
        }

        @Test
        @DisplayName("đơn quá nhỏ để giảm: từ chối thay vì giảm 0đ âm thầm")
        void don_qua_nho() {
            var applied =
                    promo(terms(DiscountType.FIXED_AMOUNT, 5_000, null, 0)).apply(EVENT, 8_000, NOW);
            assertThat(applied.rejection()).isEqualTo(Rejection.NOTHING_TO_DISCOUNT);
        }
    }

    @Nested
    @DisplayName("Điều kiện áp dụng")
    class DieuKien {

        @Test
        @DisplayName("đơn chưa đạt tối thiểu")
        void duoi_toi_thieu() {
            var applied =
                    promo(terms(DiscountType.PERCENT, 10, null, 1_000_000)).apply(EVENT, 999_999, NOW);
            assertThat(applied.rejection()).isEqualTo(Rejection.BELOW_MINIMUM);
        }

        @Test
        @DisplayName("ngừng áp dụng, chưa bắt đầu, đã hết hạn (mốc kết thúc không tính)")
        void thoi_gian_va_trang_thai() {
            var inactive = new Promotion.Terms(
                    "OFF", "Tắt", null, DiscountType.PERCENT, 10, null, 0, null, null, null, null, null, false);
            assertThat(promo(inactive).apply(EVENT, 500_000, NOW).rejection()).isEqualTo(Rejection.INACTIVE);

            var future = new Promotion.Terms(
                    "SAP",
                    "Sắp",
                    null,
                    DiscountType.PERCENT,
                    10,
                    null,
                    0,
                    null,
                    NOW.plusSeconds(1),
                    null,
                    null,
                    null,
                    true);
            assertThat(promo(future).apply(EVENT, 500_000, NOW).rejection()).isEqualTo(Rejection.NOT_STARTED);

            var ended = new Promotion.Terms(
                    "HET", "Hết", null, DiscountType.PERCENT, 10, null, 0, null, null, NOW, null, null, true);
            assertThat(promo(ended).apply(EVENT, 500_000, NOW).rejection()).isEqualTo(Rejection.EXPIRED);
        }

        @Test
        @DisplayName("mã gói trong một sự kiện không giảm được vé sự kiện khác")
        void sai_su_kien() {
            var scoped = new Promotion.Terms(
                    "RIENG", "Riêng", null, DiscountType.PERCENT, 10, null, 0, EVENT, null, null, null, null, true);
            assertThat(promo(scoped).apply(UUID.randomUUID(), 500_000, NOW).rejection())
                    .isEqualTo(Rejection.WRONG_EVENT);
            assertThat(promo(scoped).apply(EVENT, 500_000, NOW).accepted()).isTrue();
        }
    }

    @Nested
    @DisplayName("Kiểm dữ liệu khai báo")
    class KiemDuLieu {

        @Test
        @DisplayName("mã được chuẩn hoá chữ hoa, bỏ khoảng trắng")
        void chuan_hoa_ma() {
            assertThat(terms(DiscountType.PERCENT, 10, null, 0).code()).isEqualTo("GIAM10");
        }

        @ParameterizedTest(name = "\"{0}\"")
        @ValueSource(strings = {"", "AB", "CÓ DẤU", "A B C", "QUA_DAI_QUA_DAI_QUA_DAI_QUA_DAI_123"})
        @DisplayName("mã sai định dạng bị từ chối")
        void ma_sai(String code) {
            assertThatThrownBy(() -> new Promotion.Terms(
                            code, "x", null, DiscountType.PERCENT, 10, null, 0, null, null, null, null, null, true))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        @DisplayName("phần trăm quá 100, giá trị ≤ 0, khung giờ ngược, lượt mỗi khách vượt tổng")
        void luat_khac() {
            assertThatThrownBy(() -> terms(DiscountType.PERCENT, 101, null, 0))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> terms(DiscountType.FIXED_AMOUNT, 0, null, 0))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new Promotion.Terms(
                            "NGUOC", "x", null, DiscountType.PERCENT, 10, null, 0, null, NOW, NOW, null, null, true))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new Promotion.Terms(
                            "LUOT", "x", null, DiscountType.PERCENT, 10, null, 0, null, null, null, 5, 6, true))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        @DisplayName("mức giảm tối đa bị bỏ với mã cố định")
        void bo_tran_voi_ma_co_dinh() {
            assertThat(terms(DiscountType.FIXED_AMOUNT, 50_000, 10_000L, 0).maxDiscountVnd())
                    .isNull();
        }
    }
}
