// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.aichatbox.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexaticket.aichatbox.application.agent.AnswerShapeGuard;
import com.nexaticket.aichatbox.application.agent.AnswerShapeGuard.Pass;
import com.nexaticket.aichatbox.application.agent.AnswerShapeGuard.Rejected;
import com.nexaticket.aichatbox.application.agent.AnswerShapeGuard.Sources;
import com.nexaticket.aichatbox.application.agent.AnswerShapeGuard.Verdict;
import com.nexaticket.aichatbox.application.agent.SupportAgentTools;
import com.nexaticket.aichatbox.domain.model.ToolOutcome;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Các lỗi đo được ở lần chat thử thật 13/12/2026 với qwen2.5 7B. */
class AnswerShapeGuardBehaviourTest {

    private static final String DETAILS =
            "{\"found\":true,\"slug\":\"dem-nhac-trinh-mua-dong\",\"sessions\":[{\"tiers\":[{\"name\":\"Phổ thông\","
                    + "\"priceVnd\":380000},{\"name\":\"VIP\",\"priceVnd\":650000}]}]}";

    private static Verdict check(String answer, List<ToolOutcome> outcomes, Sources sources) {
        return AnswerShapeGuard.check(answer, "câu hỏi", outcomes, List.of(), List.of(), sources);
    }

    private static Sources prefetched(String callId, String tool) {
        return new Sources("", Map.of(callId, tool), false);
    }

    private static String reason(Verdict v) {
        return v instanceof Rejected r ? r.reason() : "PASS";
    }

    @Test
    void ngan_sach_khach_go_tat_viet_lai_day_du_khong_bi_coi_la_gia_bia() {
        List<ToolOutcome> outcomes = List.of(ToolOutcome.ok("p1", DETAILS));
        Sources src = prefetched("p1", SupportAgentTools.GET_EVENT_DETAILS);

        Verdict v = AnswerShapeGuard.check(
                "Có 1 sự kiện có vé dưới 500.000đ: hạng Phổ thông 380.000đ.",
                "Có concert nào ở Hà Nội dưới 500k không?",
                outcomes,
                List.of(),
                List.of(),
                src);
        assertThat(reason(v)).isEqualTo("PASS");
    }

    @Test
    void gia_bia_khong_co_trong_ket_qua_tra_cuu_bi_chan() {
        List<ToolOutcome> outcomes = List.of(ToolOutcome.ok("p1", DETAILS));
        Sources src = prefetched("p1", SupportAgentTools.GET_EVENT_DETAILS);

        assertThat(reason(check("Hạng rẻ nhất hiện có giá 250.000 đồng.", outcomes, src)))
                .isEqualTo(AnswerShapeGuard.UNSOURCED_PRICE);
        assertThat(reason(check("Hạng rẻ nhất 250k thôi bạn.", outcomes, src)))
                .isEqualTo(AnswerShapeGuard.UNSOURCED_PRICE);
    }

    @Test
    void gia_dung_va_tong_tien_theo_so_ve_thi_qua() {
        List<ToolOutcome> outcomes = List.of(ToolOutcome.ok("p1", DETAILS));
        Sources src = prefetched("p1", SupportAgentTools.GET_EVENT_DETAILS);

        assertThat(check("Hạng Phổ thông 380.000đ, VIP 650.000 đồng; 2 vé Phổ thông là 760.000đ.", outcomes, src))
                .isInstanceOf(Pass.class);
        assertThat(check("Vé từ 380 nghìn.", outcomes, src)).isInstanceOf(Pass.class);
    }

    @Test
    void in_lenh_goi_tool_ra_chu_bi_chan() {
        assertThat(reason(check(
                        "{\"name\": \"findEvents\", \"arguments\": {\"query\": \"BIGBANG\"}}",
                        List.of(),
                        new Sources("", Map.of(), false))))
                .isEqualTo(AnswerShapeGuard.TOOL_MARKUP);
    }

    @Test
    void hua_tim_roi_bat_doi_ma_khong_goi_tool_bi_chan() {
        assertThat(reason(check(
                        "Tôi sẽ tìm thông tin về BIGBANG cho bạn, bạn đợi tí nhé.",
                        List.of(),
                        new Sources("", Map.of(), false))))
                .isEqualTo(AnswerShapeGuard.EMPTY_PROMISE);
    }

    @Test
    void hoi_khach_ma_uuid_bi_chan() {
        assertThat(reason(check(
                        "Bạn có thể cung cấp mã đơn hàng dạng UUID không?",
                        List.of(),
                        new Sources("", Map.of(), false))))
                .isEqualTo(AnswerShapeGuard.ASKS_INTERNAL_ID);
    }

    @Test
    void noi_khong_co_su_kien_khi_chua_tra_hoac_tra_ra_co_bi_chan() {
        assertThat(reason(check(
                        "Mình chưa thấy sự kiện này trong danh mục của NexaTicket.",
                        List.of(),
                        new Sources("", Map.of(), false))))
                .isEqualTo(AnswerShapeGuard.DENIED_WITHOUT_LOOKUP);

        List<ToolOutcome> found = List.of(ToolOutcome.ok("p1", "{\"found\":true,\"count\":22,\"events\":[]}"));
        assertThat(reason(check(
                        "Mình chưa thấy có sự kiện nào ở Sài Gòn.",
                        found,
                        prefetched("p1", SupportAgentTools.FIND_EVENTS))))
                .isEqualTo(AnswerShapeGuard.DENIED_WITHOUT_LOOKUP);
    }

    @Test
    void tra_roi_ma_khong_co_thi_duoc_noi_khong_co() {
        List<ToolOutcome> miss =
                List.of(ToolOutcome.ok("p1", "{\"found\":false,\"reason\":\"KHÔNG CÓ SỰ KIỆN NÀO KHỚP\"}"));
        assertThat(check(
                        "Mình chưa thấy sự kiện của Sơn Tùng M-TP trong danh mục của NexaTicket.",
                        miss,
                        prefetched("p1", SupportAgentTools.FIND_EVENTS)))
                .isInstanceOf(Pass.class);
    }

    @Test
    void bo_qua_tai_lieu_dang_co_bi_chan() {
        assertThat(reason(check(
                        "Mình chưa thấy chính sách hoàn vé cụ thể của NexaTicket.",
                        List.of(),
                        new Sources("Hoàn vé, đổi vé và đổi tên trên vé", Map.of(), true))))
                .isEqualTo(AnswerShapeGuard.IGNORED_KNOWLEDGE);
    }

    @Test
    void chep_khoa_json_ra_cau_tra_loi_bi_chan() {
        assertThat(reason(check("found: false", List.of(), new Sources("", Map.of(), false))))
                .isEqualTo(AnswerShapeGuard.TOOL_MARKUP);
    }

    @Test
    void hua_can_thoi_gian_tra_cuu_cung_bi_chan() {
        assertThat(reason(check(
                        "Mình sẽ tìm sự kiện đêm nhạc Trịnh ở Huế. Mình cần một chút thời gian để tra cứu.",
                        List.of(),
                        new Sources("", Map.of(), false))))
                .isEqualTo(AnswerShapeGuard.EMPTY_PROMISE);
    }

    @Test
    void ten_su_kien_that_co_ngoac_vuong_khong_bi_coi_la_o_trong() {
        String found = "{\"found\":true,\"events\":[{\"title\":\"[BẾN THÀNH] Đêm nhạc Quốc Thiên\","
                + "\"slug\":\"ben-thanh-dem-nhac-quoc-thien\",\"city\":\"TP. Hồ Chí Minh\"}]}";
        List<ToolOutcome> outcomes = List.of(ToolOutcome.ok("p1", found));
        Sources src = prefetched("p1", SupportAgentTools.FIND_EVENTS);

        assertThat(check("1. [BẾN THÀNH] Đêm nhạc Quốc Thiên — 20:00 ngày 16/12.", outcomes, src))
                .isInstanceOf(Pass.class);
        // Mô hình đổi hoa thường vẫn là tên thật.
        assertThat(check("1. [Bến Thành] Đêm nhạc Quốc Thiên.", outcomes, src)).isInstanceOf(Pass.class);
        // Ngoặc vuông KHÔNG có trong dữ liệu vẫn là mẫu chưa điền.
        assertThat(reason(check("Sự kiện [tên sự kiện] diễn ra ngày [ngày].", outcomes, src)))
                .isEqualTo(AnswerShapeGuard.TEMPLATE_PLACEHOLDER);
    }

    @Test
    void dong_found_lot_ra_dau_cau_duoc_cat_bo() {
        String cleaned = com.nexaticket.aichatbox.application.agent.SupportAgentPrompts.stripInternalMarkers(
                "found: true\n\nTheo chính sách của NexaTicket, hoàn vé không xử lý tự động.");
        assertThat(cleaned).isEqualTo("Theo chính sách của NexaTicket, hoàn vé không xử lý tự động.");
        assertThat(com.nexaticket.aichatbox.application.agent.SupportAgentPrompts.stripInternalMarkers(
                        "\"found\": false,\nMình chưa thấy sự kiện này."))
                .isEqualTo("Mình chưa thấy sự kiện này.");
    }
}
