// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.aichatbox.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexaticket.aichatbox.application.booking.BookingProposalUseCase;
import com.nexaticket.aichatbox.application.booking.ChatBookingFlow;
import com.nexaticket.aichatbox.application.booking.TicketBookingUseCase;
import com.nexaticket.aichatbox.domain.model.ActionCard;
import com.nexaticket.aichatbox.domain.model.BookingDraft;
import com.nexaticket.aichatbox.domain.model.BookingProposal;
import com.nexaticket.aichatbox.domain.model.BookingProposalStatus;
import com.nexaticket.aichatbox.domain.model.CityNames;
import com.nexaticket.aichatbox.domain.model.EventBrief;
import com.nexaticket.aichatbox.domain.model.EventDetail;
import com.nexaticket.aichatbox.domain.model.OrderSummary;
import com.nexaticket.aichatbox.domain.model.PlacedOrder;
import com.nexaticket.aichatbox.domain.model.ZoneAdmission;
import com.nexaticket.aichatbox.support.FakeCommerce;
import com.nexaticket.aichatbox.support.InMemoryBookingDraftRepository;
import com.nexaticket.aichatbox.support.InMemoryBookingProposalRepository;
import com.nexaticket.aichatbox.support.InMemoryChatHistory;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Luồng đặt vé thích ứng: một câu nói đủ điều thì đi thẳng tới thẻ đề xuất, bước nào chỉ còn một đáp án thì tự
 * chọn và nói rõ, sửa giữa chừng chỉ đổi đúng ô được nhắc, hỏi chuyện khác rồi quay lại không mất lựa chọn.
 */
class ChatBookingFlowAdaptiveTest {

    /** Thứ Sáu 23/10/2026, 17:00 giờ Việt Nam. */
    private static final Instant NOW = Instant.parse("2026-10-23T10:00:00Z");

    private final UUID userId = UUID.randomUUID();
    private final UUID chatSessionId = UUID.randomUUID();

    private final UUID banTamSession = UUID.randomUUID();
    private final UUID workshopSession = UUID.randomUUID();
    private final UUID matinee = UUID.randomUUID();
    private final UUID evening = UUID.randomUUID();
    private final UUID acousticSession = UUID.randomUUID();
    private final UUID manyZonesSession = UUID.randomUUID();

    private final Catalog catalog = new Catalog();
    private final FakeCommerce.Inventory inventory = new FakeCommerce.Inventory();
    private final FakeCommerce.Ordering ordering = new FakeCommerce.Ordering();
    private final InMemoryBookingProposalRepository proposals = new InMemoryBookingProposalRepository();
    private final InMemoryBookingDraftRepository drafts = new InMemoryBookingDraftRepository();
    private final Map<UUID, Map<String, Integer>> seatsLeft = new HashMap<>();
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    private final BookingProposalUseCase proposalUseCase = new BookingProposalUseCase(
            catalog,
            proposals,
            clock,
            new TicketBookingUseCase(catalog, inventory, ordering, new FakeCommerce.Credentials(), Duration.ZERO),
            new InMemoryChatHistory(),
            drafts,
            sessionId -> seatsLeft.getOrDefault(sessionId, Map.of()));

    private final ChatBookingFlow flow = new ChatBookingFlow(
            catalog,
            sessionId -> seatsLeft.getOrDefault(sessionId, Map.of()),
            proposalUseCase,
            proposals,
            drafts,
            ordering,
            new FakeCommerce.Credentials(),
            clock);

    @BeforeEach
    void seed() {
        catalog.put(banTam(), ZoneAdmission.SEATED);
        catalog.put(workshop(), ZoneAdmission.STANDING);
        catalog.put(trinh(), ZoneAdmission.SEATED);
        catalog.put(acoustic(), ZoneAdmission.STANDING);
        catalog.put(manyZones(), ZoneAdmission.SEATED);
        seatsLeft.put(banTamSession, Map.of("A", 10, "B", 50, "C", 100));
        seatsLeft.put(workshopSession, Map.of("GA", 40));
        seatsLeft.put(matinee, Map.of("A", 12, "GA", 30));
        seatsLeft.put(evening, Map.of("A", 12, "GA", 30));
        seatsLeft.put(acousticSession, Map.of("S", 20));
        seatsLeft.put(manyZonesSession, Map.of("C1", 5, "C2", 12, "C3", 3, "B1", 4, "B2", 9));
        ordering.nextOrder = new PlacedOrder(
                UUID.randomUUID(),
                "NT-240010",
                6_000_000L,
                "https://pay.payos.vn/web/xyz",
                NOW.plus(Duration.ofMinutes(10)),
                "000201010212VIETQR",
                "NT240010");
    }

    private ChatBookingFlow.Turn say(String message) {
        return flow.handle(chatSessionId, userId, message).orElseThrow();
    }

    private static ActionCard.BookingProposal proposal(ChatBookingFlow.Turn turn) {
        assertThat(turn.card()).isInstanceOf(ActionCard.BookingProposal.class);
        return (ActionCard.BookingProposal) turn.card();
    }

    private static ActionCard.Choices choices(ChatBookingFlow.Turn turn) {
        assertThat(turn.card()).isInstanceOf(ActionCard.Choices.class);
        return (ActionCard.Choices) turn.card();
    }

    private BookingProposal stored(ActionCard.BookingProposal card) {
        return proposals.findById(card.id()).orElseThrow();
    }

    // --- Một câu nói đủ điều ---------------------------------------------------------------------

    @Test
    void mot_cau_du_thong_tin_di_thang_toi_the_de_xuat() {
        ChatBookingFlow.Turn turn = say("Tôi muốn mua 2 vé VIP Bản Tâm ngày 9/1");

        ActionCard.BookingProposal card = proposal(turn);
        assertThat(card.quantity()).isEqualTo(2);
        assertThat(card.zoneCode()).isEqualTo("A");
        assertThat(card.totalVnd()).isEqualTo(6_000_000L);
        // Tóm tắt đơn đủ để đồng ý có hiểu biết: sự kiện, hạng, số vé, đơn giá, tổng, nơi diễn, hạn đề xuất.
        assertThat(turn.answer())
                .contains("BẢN TÂM")
                .contains("VIP")
                .contains("3.000.000đ × 2 = 6.000.000đ")
                .contains("SECC")
                .contains("10 phút")
                .contains("Đồng ý");
        // Chỉ ĐỀ XUẤT: không giữ chỗ, không tạo đơn.
        assertThat(inventory.holdKeys).isEmpty();
        assertThat(ordering.placeKeys).isEmpty();
        assertThat(drafts.find(chatSessionId, userId)).isEmpty();
    }

    @Test
    void khong_dau_va_thu_tu_tuy_y_van_hieu() {
        ActionCard.BookingProposal card = proposal(say("cho minh hai ve vip ban tam nhe"));

        assertThat(card.quantity()).isEqualTo(2);
        assertThat(card.zoneCode()).isEqualTo("A");
    }

    @Test
    void so_ve_noi_theo_cach_tu_nhien() {
        assertThat(proposal(say("mình muốn đặt vé Bản Tâm hạng VIP, nhóm mình có 2 người"))
                        .quantity())
                .isEqualTo(2);
    }

    @Test
    void cho_minh_va_mot_nguoi_ban_la_hai_ve() {
        ActionCard.BookingProposal card = proposal(say("cho mình và một người bạn đặt vé VIP Bản Tâm"));

        assertThat(card.quantity()).isEqualTo(2);
    }

    // --- Bước chỉ còn một đáp án thì tự chọn -----------------------------------------------------

    @Test
    void mot_suat_mot_hang_tu_chon_va_noi_ro_ten_va_gia() {
        ChatBookingFlow.Turn turn = say("đặt 3 vé Workshop Gốm");

        ActionCard.BookingProposal card = proposal(turn);
        assertThat(card.quantity()).isEqualTo(3);
        assertThat(turn.answer()).contains("chỉ còn hạng Vé đứng").contains("250.000đ");
    }

    @Test
    void mot_suat_mot_hang_chua_co_so_ve_thi_di_thang_toi_hoi_so_ve() {
        ChatBookingFlow.Turn turn = say("đặt vé Workshop Gốm");

        ActionCard.Choices chips = choices(turn);
        assertThat(chips.step()).isEqualTo("QUANTITY");
        // Báo hạng và giá đã chọn rồi mới hỏi số lượng — không hỏi suất, không hỏi hạng.
        assertThat(turn.answer()).contains("Vé đứng").contains("250.000đ").contains("mấy vé");
    }

    @Test
    void suat_het_ve_thi_khong_thanh_chip_con_mot_suat_thi_chon_luon() {
        seatsLeft.put(evening, Map.of("A", 0, "GA", 0));

        ChatBookingFlow.Turn turn = say("đặt 2 vé đêm nhạc Trịnh");

        // Suất tối đã hết vé: không hỏi "suất nào", đi thẳng sang suất chiều và hỏi hạng.
        assertThat(choices(turn).step()).isEqualTo("ZONE");
        assertThat(turn.answer()).contains("15:00").contains("hết vé");
    }

    @Test
    void nhieu_suat_thi_chi_hien_suat_khop_gio_khach_noi() {
        ChatBookingFlow.Turn turn = say("mua 2 vé đêm nhạc Trịnh lúc 20h");

        // Một suất khớp 20:00 → không hỏi suất; hai hạng → hỏi hạng.
        ActionCard.Choices chips = choices(turn);
        assertThat(chips.step()).isEqualTo("ZONE");
        BookingDraft draft = drafts.find(chatSessionId, userId).orElseThrow();
        assertThat(draft.eventSessionId()).isEqualTo(evening);
        assertThat(draft.quantity()).isEqualTo(2);
    }

    @Test
    void ngay_khach_noi_khong_co_suat_thi_noi_that_va_cho_chon_lai() {
        ChatBookingFlow.Turn turn = say("mua 2 vé đêm nhạc Trịnh ngày 25/12");

        assertThat(turn.answer()).contains("không thấy suất nào ngày 25/12");
        assertThat(choices(turn).step()).isEqualTo("SESSION");
        assertThat(choices(turn).options()).hasSize(2);
    }

    // --- Ngân sách, rẻ nhất, hạng ----------------------------------------------------------------

    @Test
    void tran_gia_chi_con_mot_hang_thi_chon_luon() {
        ChatBookingFlow.Turn turn = say("mua 2 vé Bản Tâm dưới 1 triệu");

        ActionCard.BookingProposal card = proposal(turn);
        assertThat(card.zoneCode()).isEqualTo("C");
        assertThat(turn.answer()).contains("497.997đ");
    }

    @Test
    void tran_gia_con_nhieu_hang_thi_chi_hien_hang_trong_ngan_sach() {
        ChatBookingFlow.Turn turn = say("mua 2 vé Bản Tâm dưới 2 triệu");

        ActionCard.Choices chips = choices(turn);
        assertThat(chips.step()).isEqualTo("ZONE");
        assertThat(chips.options())
                .extracting(ActionCard.Option::label)
                .containsExactlyInAnyOrder("Hợp Tâm", "Bản Thể");
    }

    @Test
    void khong_hang_nao_trong_ngan_sach_thi_noi_hang_re_nhat() {
        ChatBookingFlow.Turn turn = say("mua 2 vé Bản Tâm dưới 100k");

        assertThat(turn.answer()).contains("Chưa có hạng nào dưới 100.000đ").contains("497.997đ");
        assertThat(choices(turn).options()).hasSize(3);
    }

    @Test
    void hang_re_nhat_trong_cung_cau() {
        ActionCard.BookingProposal card = proposal(say("mua 2 vé Bản Tâm hạng rẻ nhất"));

        assertThat(card.zoneCode()).isEqualTo("C");
    }

    // --- Thiếu vé, hết hạng ----------------------------------------------------------------------

    @Test
    void khong_du_ve_thi_de_xuat_giam_ve_hoac_hang_khac_roi_di_tiep_khong_lam_lai() {
        seatsLeft.put(banTamSession, Map.of("A", 2, "B", 50, "C", 100));

        ChatBookingFlow.Turn turn = say("mua 4 vé VIP Bản Tâm");

        ActionCard.Choices chips = choices(turn);
        assertThat(turn.answer()).contains("chỉ còn 2 vé, bạn cần 4");
        assertThat(chips.options()).extracting(ActionCard.Option::label).contains("Lấy 2 vé VIP", "Hợp Tâm", "Bản Thể");

        // Bấm "lấy 2 vé" → đề xuất ngay, vẫn là sự kiện, suất và hạng VIP đã chọn.
        ActionCard.BookingProposal card = proposal(say("2 vé"));
        assertThat(card.quantity()).isEqualTo(2);
        assertThat(card.zoneCode()).isEqualTo("A");
    }

    @Test
    void hang_khach_muon_het_ve_thi_goi_y_suat_khac_con_hang_do_va_cac_hang_con_lai() {
        seatsLeft.put(evening, Map.of("A", 0, "GA", 30));

        ChatBookingFlow.Turn turn = say("mua 2 vé VIP đêm nhạc Trịnh lúc 20h");

        ActionCard.Choices chips = choices(turn);
        assertThat(turn.answer()).contains("Hạng VIP đã hết vé ở suất 20:00");
        // Gợi ý suất chiều (còn VIP) và hạng còn vé ở suất tối (Phổ thông) — không bắt khách đặt lại từ đầu.
        assertThat(chips.options())
                .extracting(ActionCard.Option::label)
                .containsExactly("Suất 15:00 ngày 20/11/2026", "Phổ thông");

        // Chọn suất chiều: giữ hạng VIP và 2 vé → đề xuất ngay.
        ActionCard.BookingProposal card = proposal(say(chips.options().get(0).value()));
        assertThat(card.zoneCode()).isEqualTo("A");
        assertThat(card.quantity()).isEqualTo(2);
        assertThat(card.sessionStartsAt()).isEqualTo(Instant.parse("2026-11-20T08:00:00Z"));
    }

    // --- Sửa giữa chừng --------------------------------------------------------------------------

    @Test
    void doi_so_ve_sau_khi_co_de_xuat_thi_huy_cu_lap_moi() {
        ActionCard.BookingProposal first = proposal(say("mua 2 vé VIP Bản Tâm"));

        ChatBookingFlow.Turn turn = say("đổi thành 3 vé");

        ActionCard.BookingProposal second = proposal(turn);
        assertThat(second.quantity()).isEqualTo(3);
        assertThat(second.zoneCode()).isEqualTo("A");
        assertThat(second.id()).isNotEqualTo(first.id());
        assertThat(stored(first).status()).isEqualTo(BookingProposalStatus.CANCELLED);
        assertThat(turn.answer()).contains("đổi sang 3 vé");
    }

    @Test
    void them_mot_ve_nua_la_cong_vao_so_dang_co() {
        proposal(say("mua 2 vé VIP Bản Tâm"));

        assertThat(proposal(say("thêm 1 vé nữa")).quantity()).isEqualTo(3);
    }

    @Test
    void doi_sang_hang_re_hon_giu_nguyen_so_ve() {
        proposal(say("mua 2 vé VIP Bản Tâm"));

        ActionCard.BookingProposal card = proposal(say("cho mình loại rẻ hơn"));

        assertThat(card.zoneCode()).isEqualTo("B");
        assertThat(card.quantity()).isEqualTo(2);
    }

    @Test
    void doi_sang_hang_khac_theo_ten() {
        proposal(say("mua 2 vé Bản Tâm hạng rẻ nhất"));

        ActionCard.BookingProposal card = proposal(say("đổi sang VIP"));

        assertThat(card.zoneCode()).isEqualTo("A");
        assertThat(card.quantity()).isEqualTo(2);
    }

    @Test
    void doi_suat_som_hon_giu_hang_va_so_ve() {
        ActionCard.BookingProposal first = proposal(say("mua 3 vé VIP đêm nhạc Trịnh lúc 20h"));
        assertThat(first.sessionStartsAt()).isEqualTo(Instant.parse("2026-11-20T13:00:00Z"));

        ActionCard.BookingProposal card = proposal(say("cho mình suất sớm hơn"));

        assertThat(card.sessionStartsAt()).isEqualTo(Instant.parse("2026-11-20T08:00:00Z"));
        assertThat(card.zoneCode()).isEqualTo("A");
        assertThat(card.quantity()).isEqualTo(3);
    }

    @Test
    void suat_som_hon_khi_chi_co_mot_suat_thi_noi_that_va_giu_nguyen_de_xuat() {
        ActionCard.BookingProposal first = proposal(say("mua 2 vé VIP Bản Tâm"));

        ChatBookingFlow.Turn turn = say("cho mình suất sớm hơn");

        assertThat(turn.answer()).contains("không có suất nào sớm hơn").contains("giữ nguyên đề xuất");
        // Thẻ đề xuất cũ vẫn là thẻ đang mở: không huỷ rồi lập lại y hệt.
        ActionCard.BookingProposal same = proposal(turn);
        assertThat(same.id()).isEqualTo(first.id());
        assertThat(stored(first).status()).isEqualTo(BookingProposalStatus.PROPOSED);
    }

    @Test
    void doi_so_ve_giua_chung_luc_dang_chon_hang() {
        ActionCard.Choices zones = choices(say("mua 2 vé Bản Tâm"));
        assertThat(zones.step()).isEqualTo("ZONE");

        // Chưa chọn hạng mà đổi ý số vé: chỉ đổi số vé, vẫn hỏi hạng tiếp.
        ChatBookingFlow.Turn turn = say("thôi lấy 4 vé");

        assertThat(choices(turn).step()).isEqualTo("ZONE");
        assertThat(drafts.find(chatSessionId, userId).orElseThrow().quantity()).isEqualTo(4);
    }

    // --- Hỏi chuyện khác rồi quay lại ------------------------------------------------------------

    @Test
    void cau_hoi_giua_chung_khong_bi_nuot_va_chip_van_con_de_quay_lai() {
        ActionCard.Choices zones = choices(say("mua 2 vé Bản Tâm"));

        // Câu hỏi để mô hình trả lời — luồng không nhận.
        assertThat(flow.handle(chatSessionId, userId, "vé VIP giá bao nhiêu vậy?"))
                .isEmpty();
        assertThat(flow.handle(chatSessionId, userId, "sân khấu ở đâu?")).isEmpty();

        // Mô hình biết khách đang đặt dở gì, và có chip để quay lại bằng một cú bấm.
        assertThat(flow.contextNote(chatSessionId, userId))
                .hasValueSatisfying(note ->
                        assertThat(note).contains("BẢN TÂM").contains("2 vé").contains("hạng vé"));
        assertThat(flow.resumeCard(chatSessionId, userId)).isPresent();

        ActionCard.BookingProposal card = proposal(say(zones.options().get(0).value()));
        assertThat(card.quantity()).isEqualTo(2);
    }

    @Test
    void tham_chieu_vua_roi_dung_lai_don_cu_sau_khi_huy() {
        ActionCard.BookingProposal first = proposal(say("mua 2 vé VIP Bản Tâm"));
        say("Đổi lựa chọn");
        say("thôi không đặt nữa");

        ChatBookingFlow.Turn turn = say("đặt lại");

        ActionCard.BookingProposal card = proposal(turn);
        assertThat(card.zoneCode()).isEqualTo(first.zoneCode());
        assertThat(card.quantity()).isEqualTo(2);
        assertThat(card.id()).isNotEqualTo(first.id());
    }

    @Test
    void thieu_su_kien_thi_nho_hang_va_so_ve_roi_hoi_su_kien() {
        ChatBookingFlow.Turn ask = say("mua 2 vé VIP");
        assertThat(ask.answer()).contains("sự kiện nào");

        // Khách chỉ nói tên sự kiện: số vé và hạng đã nói trước đó không phải nói lại.
        ActionCard.BookingProposal card = proposal(say("Bản Tâm"));
        assertThat(card.quantity()).isEqualTo(2);
        assertThat(card.zoneCode()).isEqualTo("A");
    }

    @Test
    void chua_biet_su_kien_thi_tim_theo_thanh_pho_thoi_gian_va_ngan_sach() {
        ChatBookingFlow.Turn turn = say("mua 2 vé concert cuối tuần này ở Hà Nội dưới 1 triệu");

        // Chỉ "Đêm Acoustic Cuối Tuần" diễn cuối tuần này ở Hà Nội và có hạng ≤ 1 triệu → chọn luôn.
        ActionCard.BookingProposal card = proposal(turn);
        assertThat(card.eventTitle()).isEqualTo("Đêm Acoustic Cuối Tuần");
        assertThat(card.quantity()).isEqualTo(2);
    }

    @Test
    void don_het_han_thi_de_nghi_dat_lai_va_dung_lai_dung_lua_chon_cu() {
        ActionCard.BookingProposal first = proposal(say("mua 2 vé VIP Bản Tâm"));
        BookingProposalUseCase.Confirmed confirmed = proposalUseCase.confirm(userId, first.id());
        ordering.put(new OrderSummary(
                confirmed.order().orderId(),
                "NT-240010",
                UUID.randomUUID(),
                banTamSession,
                "EXPIRED",
                6_000_000L,
                null,
                NOW,
                List.of()));

        ChatBookingFlow.Turn status = say("đơn của mình sao rồi");

        assertThat(status.answer()).contains("quá hạn").contains("đặt lại như cũ");
        ActionCard.Choices again = choices(status);
        assertThat(again.options()).extracting(ActionCard.Option::label).containsExactly("Đặt lại như cũ");

        // Bấm chip: đề xuất mới đúng sự kiện, suất, hạng, số vé cũ — không hỏi lại gì.
        ActionCard.BookingProposal card = proposal(say(again.options().get(0).value()));
        assertThat(card.zoneCode()).isEqualTo("A");
        assertThat(card.quantity()).isEqualTo(2);
        assertThat(card.id()).isNotEqualTo(first.id());
    }

    @Test
    void nut_dat_lai_tren_the_thanh_toan_dung_lai_don_het_han_khong_hoi_lai() {
        ActionCard.BookingProposal first = proposal(say("mua 3 vé Bản Tâm hạng Hợp Tâm"));
        BookingProposalUseCase.Confirmed confirmed = proposalUseCase.confirm(userId, first.id());
        ordering.put(new OrderSummary(
                confirmed.order().orderId(),
                "NT-240010",
                UUID.randomUUID(),
                banTamSession,
                "EXPIRED",
                6_000_000L,
                null,
                NOW,
                List.of()));

        // Đúng câu mà nút "Đặt lại" của thẻ thanh toán gửi: "Đặt lại vé <tên sự kiện>".
        ChatBookingFlow.Turn turn = say("Đặt lại vé BẢN TÂM - QUANG HÙNG MASTERD THE INITIAL FANCON");

        ActionCard.BookingProposal card = proposal(turn);
        assertThat(card.zoneCode()).isEqualTo("B");
        assertThat(card.quantity()).isEqualTo(3);
    }

    @Test
    void don_con_cho_thanh_toan_thi_dat_lai_khong_tao_don_trung() {
        ActionCard.BookingProposal first = proposal(say("mua 2 vé VIP Bản Tâm"));
        BookingProposalUseCase.Confirmed confirmed = proposalUseCase.confirm(userId, first.id());
        ordering.put(new OrderSummary(
                confirmed.order().orderId(),
                "NT-240010",
                UUID.randomUUID(),
                banTamSession,
                "AWAITING_PAYMENT",
                6_000_000L,
                NOW.plus(Duration.ofMinutes(7)),
                null,
                List.of()));

        ChatBookingFlow.Turn status = say("đơn của mình sao rồi");

        assertThat(status.answer()).contains("chưa nhận được thanh toán").contains("còn khoảng 7 phút");
        // Đơn còn sống: "đặt lại" không lập đề xuất mới (sẽ thành đơn thứ hai cho cùng chỗ).
        ChatBookingFlow.Turn again = say("đặt lại");
        assertThat(again.answer()).contains("chưa lập đơn mới");
        assertThat(again.card()).isInstanceOf(ActionCard.Payment.class);
        assertThat(ordering.placeKeys).hasSize(1);
    }

    // --- Sự kiện nhiều khu cùng hạng (như dữ liệu thật: "Hợp Tâm" có hàng chục khu) -----------------

    @Test
    void nhieu_khu_cung_hang_chi_hien_mot_nut_cho_moi_hang() {
        ChatBookingFlow.Turn turn = say("mua 2 vé Đêm Đa Khu");

        ActionCard.Choices chips = choices(turn);
        assertThat(chips.step()).isEqualTo("ZONE");
        // 5 khu nhưng chỉ 2 hạng: mỗi hạng một nút, kèm TỔNG số chỗ còn của các khu trong hạng.
        assertThat(chips.options()).extracting(ActionCard.Option::label).containsExactly("Bản Thể", "Hợp Tâm");
        assertThat(chips.options().get(0).hint()).contains("500.000đ").contains("còn 20 chỗ");
        assertThat(chips.options().get(1).hint()).contains("2.000.000đ").contains("còn 13 chỗ");
    }

    @Test
    void chon_hang_thi_tu_chon_khu_con_du_cho_nhat() {
        ActionCard.Choices chips = choices(say("mua 4 vé Đêm Đa Khu"));

        ActionCard.BookingProposal card = proposal(say(chips.options().get(0).value()));

        // Bản Thể có C1 (5), C2 (12), C3 (3): cần 4 vé → khu còn nhiều chỗ nhất trong số khu đủ chỗ là C2.
        assertThat(card.zoneCode()).isEqualTo("C2");
        assertThat(card.quantity()).isEqualTo(4);
    }

    @Test
    void khu_het_cho_nhung_cung_hang_con_khu_khac_thi_chuyen_khu_va_noi_ro() {
        seatsLeft.put(manyZonesSession, Map.of("C1", 5, "C2", 5, "C3", 3, "B1", 4, "B2", 9));
        ActionCard.BookingProposal first = proposal(say("mua 2 vé Đêm Đa Khu hạng rẻ nhất"));
        assertThat(first.zoneCode()).isIn("C1", "C2");

        // Số chỗ thay đổi giữa chừng: các khu hạng Bản Thể còn 6, 5, 3 → "đổi thành 6 vé" không khu nào đủ.
        seatsLeft.put(manyZonesSession, Map.of("C1", 6, "C2", 5, "C3", 3, "B1", 4, "B2", 9));
        ChatBookingFlow.Turn turn = say("đổi thành 6 vé");

        assertThat(proposal(turn).zoneCode()).isEqualTo("C1");
    }

    @Test
    void khong_khu_nao_cua_hang_du_thi_bao_con_bao_nhieu_va_goi_y_hang_khac() {
        ChatBookingFlow.Turn turn = say("mua 6 vé Đêm Đa Khu hạng Bản Thể");

        // Không khu Bản Thể nào còn đủ 6 (tối đa 12 ở C2 → đủ!). Dùng 6 vé ở Hợp Tâm: B2 còn 9 → đủ. Cần ca thiếu thật:
        assertThat(proposal(turn).zoneCode()).isEqualTo("C2");
        seatsLeft.put(manyZonesSession, Map.of("C1", 2, "C2", 3, "C3", 3, "B1", 4, "B2", 9));
        ChatBookingFlow.Turn shortage = say("đổi thành 5 vé");

        assertThat(shortage.answer()).contains("chỉ còn 3 vé, bạn cần 5");
        assertThat(choices(shortage).options())
                .extracting(ActionCard.Option::label)
                .contains("Hợp Tâm");
    }

    @Test
    void su_kien_khong_co_hang_khach_nhac_thi_noi_that() {
        ChatBookingFlow.Turn turn = say("mua 2 vé VIP Đêm Đa Khu");

        assertThat(turn.answer()).contains("không có hạng nào tên \"VIP\"");
        assertThat(choices(turn).step()).isEqualTo("ZONE");
    }

    @Test
    void hoi_con_bao_lau_khi_chua_co_de_xuat_thi_noi_chac_la_chua_giu_cho() {
        say("mua 2 vé Đêm Đa Khu");

        ChatBookingFlow.Turn turn = say("còn bao lâu nữa vậy?");

        assertThat(turn.answer()).contains("chưa có đề xuất hay đơn nào đang giữ chỗ");
        assertThat(turn.card()).isInstanceOf(ActionCard.Choices.class);
    }

    // --- Dừng, thời hạn, câu không thuộc luồng ---------------------------------------------------

    @Test
    void thoi_khong_dat_nua_xoa_ban_nhap_va_huy_de_xuat_mo() {
        ActionCard.BookingProposal card = proposal(say("mua 2 vé VIP Bản Tâm"));

        ChatBookingFlow.Turn turn = say("thôi không đặt nữa");

        assertThat(turn.answer()).contains("dừng").contains("chưa giữ chỗ");
        assertThat(stored(card).status()).isEqualTo(BookingProposalStatus.CANCELLED);
        assertThat(inventory.holdKeys).isEmpty();
    }

    @Test
    void thoi_khi_khong_dat_gi_thi_de_tro_ly_tra_loi() {
        assertThat(flow.handle(chatSessionId, userId, "thôi")).isEmpty();
    }

    @Test
    void con_bao_lau_noi_dung_so_phut_con_lai_cua_de_xuat() {
        proposal(say("mua 2 vé VIP Bản Tâm"));

        ChatBookingFlow.Turn turn = say("đề xuất này còn bao lâu?");

        assertThat(turn.answer()).contains("còn khoảng 10 phút").contains("Đồng ý");
    }

    @Test
    void chua_co_de_xuat_nao_thi_cau_hoi_chinh_sach_cho_tro_ly() {
        assertThat(flow.handle(chatSessionId, userId, "giữ chỗ được bao lâu?")).isEmpty();
        assertThat(flow.handle(chatSessionId, userId, "mua vé ở đâu vậy?")).isEmpty();
        assertThat(flow.handle(chatSessionId, userId, "hoàn vé thế nào")).isEmpty();
    }

    @Test
    void gui_lai_cung_mot_yeu_cau_khong_tao_don_trung() {
        ActionCard.BookingProposal first = proposal(say("mua 2 vé VIP Bản Tâm"));
        ActionCard.BookingProposal again = proposal(say("mua 2 vé VIP Bản Tâm"));

        // Đề xuất mới thay đề xuất cũ cùng khu: chỉ MỘT đề xuất còn mở, và chưa có đơn nào.
        assertThat(stored(first).status()).isEqualTo(BookingProposalStatus.CANCELLED);
        assertThat(stored(again).status()).isEqualTo(BookingProposalStatus.PROPOSED);
        assertThat(ordering.placeKeys).isEmpty();
        proposalUseCase.confirm(userId, again.id());
        assertThat(ordering.placeKeys).hasSize(1);
    }

    @Test
    void vuot_tran_sau_ve_thi_bao_va_van_nho_su_kien() {
        ChatBookingFlow.Turn turn = say("mua 10 vé VIP Bản Tâm");

        assertThat(turn.answer()).contains("tối đa 6 vé");
    }

    // --- Dữ liệu ---------------------------------------------------------------------------------

    /** Catalog giả có tìm theo tên, thành phố, thể loại — để chạy được cả đường "tìm theo nhu cầu". */
    private static final class Catalog extends FakeCommerce.Catalog {

        @Override
        public List<EventBrief> searchEvents(String query, String city, String category, int limit) {
            List<String> words = query == null || query.isBlank()
                    ? List.of()
                    : List.of(CityNames.fold(query).split(" "));
            return events.values().stream()
                    .filter(e -> words.stream()
                            .allMatch(w -> CityNames.fold(e.title()).contains(w)))
                    .filter(e -> city == null || city.isBlank() || CityNames.same(city, e.city()))
                    .filter(e -> category == null || category.isBlank() || category.equals(e.category()))
                    .map(e -> new EventBrief(
                            e.slug(),
                            e.title(),
                            e.category(),
                            e.city(),
                            e.venueName(),
                            e.sessions().stream()
                                    .map(EventDetail.Session::startsAt)
                                    .min(Comparator.naturalOrder())
                                    .orElse(null),
                            e.sessions().stream()
                                    .flatMap(s -> s.tiers().stream())
                                    .map(EventDetail.Tier::priceVnd)
                                    .min(Comparator.naturalOrder())
                                    .orElse(null),
                            e.sessions().size()))
                    .limit(limit)
                    .toList();
        }
    }

    private EventDetail banTam() {
        return new EventDetail(
                "ban-tam",
                "BẢN TÂM - QUANG HÙNG MASTERD THE INITIAL FANCON",
                null,
                null,
                "nhac-song",
                "TP. Hồ Chí Minh",
                "SECC",
                "Tân Mỹ",
                List.of(new EventDetail.Session(
                        banTamSession,
                        Instant.parse("2027-01-09T12:30:00Z"),
                        Instant.parse("2027-01-09T15:00:00Z"),
                        Instant.parse("2027-01-09T10:00:00Z"),
                        List.of(
                                new EventDetail.Tier("VIP", 3_000_000L, "A", "Khán đài VIP"),
                                new EventDetail.Tier("Hợp Tâm", 1_997_997L, "B", "Khu Hợp Tâm"),
                                new EventDetail.Tier("Bản Thể", 497_997L, "C", "Khu Bản Thể")))));
    }

    private EventDetail workshop() {
        return new EventDetail(
                "workshop-gom",
                "Workshop Gốm",
                null,
                null,
                "hoi-thao",
                "Hà Nội",
                "Xưởng Gốm",
                "1 Hàng Bài",
                List.of(new EventDetail.Session(
                        workshopSession,
                        Instant.parse("2026-11-05T11:00:00Z"),
                        Instant.parse("2026-11-05T13:00:00Z"),
                        Instant.parse("2026-11-05T09:00:00Z"),
                        List.of(new EventDetail.Tier("Vé đứng", 250_000L, "GA", "Khu đứng")))));
    }

    private EventDetail trinh() {
        List<EventDetail.Tier> tiers = List.of(
                new EventDetail.Tier("VIP", 1_800_000L, "A", "Khán đài A"),
                new EventDetail.Tier("Phổ thông", 450_000L, "GA", "Khu đứng"));
        return new EventDetail(
                "dem-nhac-trinh",
                "Đêm nhạc Trịnh",
                null,
                null,
                "nhac-song",
                "Hà Nội",
                "Nhà hát Lớn",
                "1 Tràng Tiền",
                List.of(
                        new EventDetail.Session(
                                matinee,
                                Instant.parse("2026-11-20T08:00:00Z"),
                                Instant.parse("2026-11-20T10:00:00Z"),
                                Instant.parse("2026-11-20T07:00:00Z"),
                                tiers),
                        new EventDetail.Session(
                                evening,
                                Instant.parse("2026-11-20T13:00:00Z"),
                                Instant.parse("2026-11-20T15:00:00Z"),
                                Instant.parse("2026-11-20T12:00:00Z"),
                                tiers)));
    }

    /** Sự kiện nhiều khu cùng hạng: 3 khu "Bản Thể" 500.000đ (C1–C3) và 2 khu "Hợp Tâm" 2.000.000đ (B1–B2). */
    private EventDetail manyZones() {
        return new EventDetail(
                "dem-da-khu",
                "Đêm Đa Khu",
                null,
                null,
                "nhac-song",
                "Hà Nội",
                "Sân vận động",
                "Mỹ Đình",
                List.of(new EventDetail.Session(
                        manyZonesSession,
                        Instant.parse("2026-12-05T12:00:00Z"),
                        Instant.parse("2026-12-05T15:00:00Z"),
                        Instant.parse("2026-12-05T10:00:00Z"),
                        List.of(
                                new EventDetail.Tier("Bản Thể", 500_000L, "C1", "Bản Thể C1"),
                                new EventDetail.Tier("Bản Thể", 500_000L, "C2", "Bản Thể C2"),
                                new EventDetail.Tier("Bản Thể", 500_000L, "C3", "Bản Thể C3"),
                                new EventDetail.Tier("Hợp Tâm", 2_000_000L, "B1", "Hợp Tâm B1"),
                                new EventDetail.Tier("Hợp Tâm", 2_000_000L, "B2", "Hợp Tâm B2")))));
    }

    /** Diễn tối thứ Bảy 24/10/2026 (cuối tuần của "hôm nay" là thứ Sáu 23/10), vé 600.000đ. */
    private EventDetail acoustic() {
        return new EventDetail(
                "acoustic",
                "Đêm Acoustic Cuối Tuần",
                null,
                null,
                "nhac-song",
                "Hà Nội",
                "Cà phê Nhạc",
                "5 Hàng Bông",
                List.of(new EventDetail.Session(
                        acousticSession,
                        Instant.parse("2026-10-24T13:00:00Z"),
                        Instant.parse("2026-10-24T15:00:00Z"),
                        Instant.parse("2026-10-24T11:00:00Z"),
                        List.of(new EventDetail.Tier("Standard", 600_000L, "S", "Khu thường")))));
    }
}
