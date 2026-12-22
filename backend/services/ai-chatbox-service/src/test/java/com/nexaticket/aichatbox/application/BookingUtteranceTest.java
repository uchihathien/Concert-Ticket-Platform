// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.aichatbox.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexaticket.aichatbox.application.booking.BookingUtterance;
import com.nexaticket.aichatbox.application.booking.BookingUtterance.PriceOrder;
import com.nexaticket.aichatbox.application.booking.BookingUtterance.QuantityOp;
import com.nexaticket.aichatbox.application.booking.BookingUtterance.SessionOrder;
import java.time.LocalDate;
import java.time.LocalTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Từng cách khách nói một lần đặt vé — có dấu, không dấu, và các câu dễ nhầm với số vé. */
class BookingUtteranceTest {

    /** Thứ Ba 22/12/2026. */
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 22);

    private static BookingUtterance parse(String message) {
        return BookingUtterance.parse(message, TODAY);
    }

    @Test
    void mot_cau_nhieu_thong_tin_duoc_tach_het() {
        BookingUtterance u = parse("Tôi muốn mua 2 vé VIP Bản Tâm ngày 9/1");

        assertThat(u.quantity()).isEqualTo(2);
        assertThat(u.date()).isEqualTo(LocalDate.of(2027, 1, 9));
        // Chữ còn lại chính là tên sự kiện và hạng vé — không dính "tôi muốn mua", "2 vé", "ngày 9/1".
        assertThat(u.residual()).isEqualTo("VIP Bản Tâm");
    }

    @Test
    void khong_dau_van_hieu() {
        BookingUtterance u = parse("toi muon mua 2 ve vip ban tam ngay 9/1");

        assertThat(u.quantity()).isEqualTo(2);
        assertThat(u.date()).isEqualTo(LocalDate.of(2027, 1, 9));
        assertThat(u.residual()).isEqualTo("vip ban tam");
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "hai vé|2",
                "2 vé|2",
                "cho mình và một người bạn|2",
                "cho mình và 2 người bạn|3",
                "mình với bạn gái|2",
                "nhóm mình có 4 người|4",
                "đi 3 người|3",
                "đi một mình|1",
                "cặp đôi đi xem|2",
                "mua sáu vé|6",
                "cho minh va mot nguoi ban|2",
            })
    void so_luong_theo_cach_noi_tu_nhien(String message, int expected) {
        assertThat(parse(message).quantity()).isEqualTo(expected);
    }

    @Test
    void gio_va_gia_khong_bi_doc_thanh_so_ve() {
        BookingUtterance u = parse("2 vé suất 19h30 dưới 500k");

        assertThat(u.quantity()).isEqualTo(2);
        assertThat(u.time()).isEqualTo(LocalTime.of(19, 30));
        assertThat(u.maxPriceVnd()).isEqualTo(500_000L);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "dưới 1 triệu|1000000",
                "dưới 1,5 triệu|1500000",
                "không quá 2tr|2000000",
                "ngân sách 800.000|800000",
                "tối đa 700 nghìn|700000",
                "tầm 500k|575000",
                "khoảng 2 triệu|2300000",
            })
    void tran_gia(String message, long expected) {
        assertThat(parse(message).maxPriceVnd()).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "suất 19h30|19|30",
                "lúc 20h|20|0",
                "7 giờ tối|19|0",
                "bắt đầu 21:00|21|0",
            })
    void gio_dien(String message, int hour, int minute) {
        assertThat(parse(message).time()).isEqualTo(LocalTime.of(hour, minute));
    }

    @Test
    void ngay_dang_chu_va_thu_trong_tuan() {
        assertThat(parse("ngày 9 tháng 1").date()).isEqualTo(LocalDate.of(2027, 1, 9));
        // 22/12/2026 là thứ Ba: thứ Bảy gần nhất là 26/12.
        assertThat(parse("thứ bảy này").date()).isEqualTo(LocalDate.of(2026, 12, 26));
        assertThat(parse("chủ nhật").date()).isEqualTo(LocalDate.of(2026, 12, 27));
        // Ngày đã qua trong năm thì hiểu là năm sau.
        assertThat(parse("ngày 1/12").date()).isEqualTo(LocalDate.of(2027, 12, 1));
    }

    @Test
    void ngay_tuong_doi_la_khoang_ngay() {
        BookingUtterance u = parse("cuối tuần này");

        assertThat(u.date()).isNull();
        assertThat(u.window()).isNotNull();
        assertThat(u.wantedDays()).isPresent();
    }

    @Test
    void thu_tu_gia_va_suat() {
        assertThat(parse("cho mình loại rẻ hơn").priceOrder()).isEqualTo(PriceOrder.CHEAPER);
        assertThat(parse("hạng rẻ nhất").priceOrder()).isEqualTo(PriceOrder.CHEAPEST);
        assertThat(parse("hạng đắt hơn đi").priceOrder()).isEqualTo(PriceOrder.PRICIER);
        assertThat(parse("lấy hạng đắt nhất").priceOrder()).isEqualTo(PriceOrder.PRICIEST);
        assertThat(parse("suất sớm hơn").sessionOrder()).isEqualTo(SessionOrder.EARLIER);
        assertThat(parse("suất muộn hơn").sessionOrder()).isEqualTo(SessionOrder.LATER);
        assertThat(parse("suất cuối").sessionOrder()).isEqualTo(SessionOrder.LAST);
        assertThat(parse("suất đầu tiên").sessionOrder()).isEqualTo(SessionOrder.FIRST);
    }

    @Test
    void muon_la_muon_khong_phai_tre() {
        // "muốn" (want) và "muộn" (late) gập dấu thành cùng một chữ.
        assertThat(parse("mình muốn đặt 2 vé").sessionOrder()).isNull();
        assertThat(parse("minh muon dat 2 ve").sessionOrder()).isNull();
    }

    @Test
    void thay_doi_so_ve() {
        BookingUtterance add = parse("thêm 1 vé nữa");
        assertThat(add.quantity()).isEqualTo(1);
        assertThat(add.quantityOp()).isEqualTo(QuantityOp.ADD);

        BookingUtterance sub = parse("bớt một vé");
        assertThat(sub.quantity()).isEqualTo(1);
        assertThat(sub.quantityOp()).isEqualTo(QuantityOp.SUBTRACT);

        assertThat(parse("lấy 3 vé thôi").quantityOp()).isEqualTo(QuantityOp.SET);
    }

    @ParameterizedTest
    @ValueSource(strings = {"đặt 2 vé sự kiện lúc nãy", "mua vé đó", "cho mình loại đó", "suất đó còn không"})
    void tham_chieu_ve_cai_da_noi(String message) {
        assertThat(parse(message).refersBack()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Tôi muốn mua 2 vé",
                "cho mình 2 vé Bản Tâm",
                "đặt vé Trịnh Công Sơn",
                "mua giúp mình 3 vé",
                "mình cần đặt vé cho 4 người",
                "lấy giúp mình 1 vé VIP",
                "book 2 vé",
            })
    void nhan_ra_yeu_cau_dat_ve(String message) {
        assertThat(BookingUtterance.wantsToBook(message)).as(message).isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "mua vé ở đâu?",
                "đặt vé như thế nào?",
                "hoàn vé thế nào",
                "vé VIP giá bao nhiêu?",
                "đổi vé sang suất khác được không",
                "chuyển nhượng vé cho bạn",
                "xin chào",
            })
    void khong_nhan_cau_hoi_la_lenh_dat(String message) {
        assertThat(BookingUtterance.wantsToBook(message)).as(message).isFalse();
    }

    @Test
    void cau_hoi_duoc_danh_dau() {
        assertThat(parse("vé VIP giá bao nhiêu?").question()).isTrue();
        assertThat(parse("mua 2 vé").question()).isFalse();
    }
}
