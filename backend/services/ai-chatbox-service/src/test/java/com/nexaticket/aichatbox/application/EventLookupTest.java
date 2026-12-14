// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.aichatbox.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexaticket.aichatbox.application.agent.EventLookup;
import com.nexaticket.aichatbox.domain.model.EventBrief;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class EventLookupTest {

    private static EventBrief event(String slug, String title, String city, String category, String isoStart) {
        return new EventBrief(slug, title, category, city, "Nhà hát", Instant.parse(isoStart), 380_000L, 1);
    }

    private static final List<EventBrief> CATALOG = List.of(
            event("dem-nhac-trinh-mua-dong", "Đêm nhạc Trịnh — Mùa Đông", "Huế", "nhac-song", "2026-12-20T12:30:00Z"),
            event(
                    "dem-nhac-trinh",
                    "Đêm nhạc Trịnh · Ru Đời Đi Nhé",
                    "TP. Hồ Chí Minh",
                    "nhac-song",
                    "2027-01-09T12:30:00Z"),
            event("live-10-nam", "Live Concert: 10 Năm Một Hành Trình", "Hà Nội", "nhac-song", "2027-01-30T12:30:00Z"),
            event("bigbang-my-dinh", "BIGBANG World Tour · XX : COSMOS", "Hà Nội", "nhac-song", "2027-01-23T12:30:00Z"),
            event("night-run", "Đà Nẵng Night Run — Cầu Rồng", "Đà Nẵng", "the-thao", "2026-12-19T12:00:00Z"),
            event(
                    "ctf",
                    "Workshop An Ninh Mạng: Thực Hành CTF Cho Người Mới",
                    "Hà Nội",
                    "hoi-thao",
                    "2026-12-21T02:00:00Z"),
            event(
                    "cuoi-xuyen-viet",
                    "Stand-up Comedy Tour: Cười Xuyên Việt",
                    "Đà Nẵng",
                    "san-khau",
                    "2026-12-26T12:00:00Z"),
            event("hanoi-marathon", "Hanoi Lakeside Marathon", "Hà Nội", "the-thao", "2027-02-06T21:30:00Z"));

    @Test
    void ten_nhac_toi_thi_khop_dung_su_kien_khong_khop_tu_le() {
        List<EventBrief> found = EventLookup.mentionedByName("Đêm nhạc Trịnh giá vé bao nhiêu?", CATALOG);
        assertThat(found).extracting(EventBrief::slug).containsExactly("dem-nhac-trinh-mua-dong", "dem-nhac-trinh");
    }

    @Test
    void mot_tu_rieng_du_dai_cung_khop() {
        assertThat(EventLookup.mentionedByName("BIGBANG diễn ngày nào, ở đâu?", CATALOG))
                .extracting(EventBrief::slug)
                .containsExactly("bigbang-my-dinh");
    }

    @Test
    void cau_hoi_thu_tuc_thanh_toan_khong_khop_su_kien_co_chu_thanh_toan() {
        List<EventBrief> catalog = List.of(event(
                "hoi-thao-cong-nghe", "Hội thảo Công nghệ & Thanh toán", "Hà Nội", "hoi-thao", "2026-12-21T02:00:00Z"));
        assertThat(EventLookup.mentionedByName("Giữ chỗ được bao lâu thì phải thanh toán?", catalog))
                .isEmpty();
        assertThat(EventLookup.mentionedByName("Hội thảo công nghệ giá bao nhiêu?", catalog))
                .extracting(EventBrief::slug)
                .containsExactly("hoi-thao-cong-nghe");
    }

    @Test
    void tu_chung_va_ten_thanh_pho_khong_phai_ten_su_kien() {
        assertThat(EventLookup.mentionedByName("Cuối tuần này ở Hà Nội có concert gì hay không?", CATALOG))
                .isEmpty();
        assertThat(EventLookup.mentionedByName("Có show của Sơn Tùng M-TP không?", CATALOG))
                .isEmpty();
    }

    @Test
    void cuoi_tuan_nay_tinh_tu_hom_nay() {
        LocalDate sunday = LocalDate.of(2026, 12, 13);
        EventLookup.DateWindow w =
                EventLookup.dateWindow("cuối tuần này có gì", sunday).orElseThrow();
        assertThat(w.from()).isEqualTo(sunday);
        assertThat(w.to()).isEqualTo(sunday);

        LocalDate wednesday = LocalDate.of(2026, 12, 16);
        EventLookup.DateWindow mid =
                EventLookup.dateWindow("cuối tuần này", wednesday).orElseThrow();
        assertThat(mid.from()).isEqualTo(LocalDate.of(2026, 12, 19));
        assertThat(mid.to()).isEqualTo(LocalDate.of(2026, 12, 20));
    }

    @Test
    void thang_cu_the_va_thang_sau() {
        LocalDate today = LocalDate.of(2026, 12, 13);
        assertThat(EventLookup.dateWindow("tháng 1 có show nào", today)
                        .orElseThrow()
                        .from())
                .isEqualTo(LocalDate.of(2027, 1, 1));
        assertThat(EventLookup.dateWindow("tháng sau", today).orElseThrow().to())
                .isEqualTo(LocalDate.of(2027, 1, 31));
        assertThat(EventLookup.dateWindow("giá vé đêm nhạc Trịnh", today)).isEmpty();
    }

    @Test
    void loc_theo_thanh_pho_moi_cach_viet_va_theo_nhom() {
        assertThat(EventLookup.filter(CATALOG, "Sài Gòn", null, null, 5))
                .extracting(EventBrief::slug)
                .containsExactly("dem-nhac-trinh");
        assertThat(EventLookup.filter(CATALOG, "da nang", "the-thao", null, 5))
                .extracting(EventBrief::slug)
                .containsExactly("night-run");
    }

    @Test
    void nhan_nhom_su_kien_tu_loi_khach() {
        assertThat(EventLookup.categoryIn("Gợi ý sự kiện thể thao ở Đà Nẵng")).contains("the-thao");
        assertThat(EventLookup.categoryIn("có concert nào không")).contains("nhac-song");
        assertThat(EventLookup.categoryIn("đơn hàng của tôi")).isEmpty();
    }

    @Test
    void tu_ngan_trung_am_khong_keo_theo_su_kien_khac() {
        assertThat(EventLookup.mentionedByName(
                        "Concert BIGBANG có cho trẻ em vào không? Có được mang máy ảnh không?", CATALOG))
                .extracting(EventBrief::slug)
                .containsExactly("bigbang-my-dinh");
        assertThat(EventLookup.mentionedByName("Cuối tuần này có gì vui không", CATALOG))
                .isEmpty();
        assertThat(EventLookup.mentionedByName("What events are happening in Hanoi?", CATALOG))
                .isEmpty();
    }

    @Test
    void uu_tien_su_kien_con_suat_sap_dien() {
        List<EventBrief> withPast = new java.util.ArrayList<>(CATALOG);
        withPast.set(
                0,
                new EventBrief(
                        "dem-nhac-trinh-mua-dong",
                        "Đêm nhạc Trịnh — Mùa Đông",
                        "nhac-song",
                        "Huế",
                        "Nhà hát",
                        null,
                        380_000L,
                        1));
        assertThat(EventLookup.mentionedByName("Đêm nhạc Trịnh giá vé bao nhiêu?", withPast))
                .extracting(EventBrief::slug)
                .containsExactly("dem-nhac-trinh");
    }

    @Test
    void cau_tra_loi_tri_thuc_trich_nguyen_van_va_cat_gon() {
        var chunk = new com.nexaticket.aichatbox.domain.model.KnowledgeChunk(
                java.util.UUID.randomUUID(),
                null,
                "Hoàn vé, đổi vé",
                "Vé đã thanh toán được hoàn theo chính sách. ".repeat(40),
                0.3);
        String answer = com.nexaticket.aichatbox.application.agent.SupportAgentPrompts.knowledgeFallback(chunk);
        assertThat(answer).startsWith("**Hoàn vé, đổi vé**").contains("hotline 1900 1234");
        assertThat(answer.length()).isLessThan(900);
    }
}
