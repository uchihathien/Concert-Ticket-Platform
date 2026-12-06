// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.text.Normalizer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class VietnameseFoldTest {

    @Test
    @DisplayName("bỏ dấu, chữ thường, gộp khoảng trắng: gõ không dấu vẫn khớp")
    void fold_bo_dau() {
        assertThat(VietnameseFold.fold("  Đêm  nhạc TRỊNH ")).isEqualTo("dem nhac trinh");
        assertThat(VietnameseFold.fold("trinh")).isEqualTo("trinh");
        assertThat(VietnameseFold.fold("Hà Nội")).isEqualTo("ha noi");
    }

    @Test
    @DisplayName("chuỗi rỗng hoặc chỉ khoảng trắng thì không lọc")
    void fold_rong() {
        assertThat(VietnameseFold.fold(null)).isNull();
        assertThat(VietnameseFold.fold("   ")).isNull();
    }

    @Test
    @DisplayName("bảng translate trong SQL cho cùng kết quả với fold ở Java, cho mọi ký tự có dấu")
    void bang_sql_khop_java() {
        StringBuilder javaSide = new StringBuilder();
        StringBuilder sqlSide = new StringBuilder();
        for (int i = 0; i < VietnameseFold.ACCENTED.length(); i++) {
            String c = String.valueOf(VietnameseFold.ACCENTED.charAt(i));
            javaSide.append(VietnameseFold.fold(c));
            sqlSide.append(VietnameseFold.PLAIN.charAt(i));
        }
        assertThat(sqlSide).hasToString(javaSide.toString());
    }

    @Test
    @DisplayName("bảng chữ có dấu ở dạng dựng sẵn NFC, vì SQL normalize về NFC trước khi translate")
    void bang_la_nfc() {
        assertThat(Normalizer.isNormalized(VietnameseFold.ACCENTED, Normalizer.Form.NFC))
                .isTrue();
        assertThat(VietnameseFold.ACCENTED.codePoints().count()).isEqualTo(VietnameseFold.ACCENTED.length());
    }
}
