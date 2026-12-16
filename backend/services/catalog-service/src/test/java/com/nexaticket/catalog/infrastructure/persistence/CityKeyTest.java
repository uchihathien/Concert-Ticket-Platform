// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CityKeyTest {

    @Test
    @DisplayName("các cách viết của cùng một thành phố cho cùng một khoá")
    void cung_thanh_pho() {
        assertThat(CityKey.of("Hồ Chí Minh")).isEqualTo("ho chi minh");
        assertThat(CityKey.of("TP. Hồ Chí Minh")).isEqualTo("ho chi minh");
        assertThat(CityKey.of("tp Hồ Chí Minh")).isEqualTo("ho chi minh");
        assertThat(CityKey.of("Thành phố  Hồ Chí Minh ")).isEqualTo("ho chi minh");
        assertThat(CityKey.of("TP.HCM")).isEqualTo("ho chi minh");
        assertThat(CityKey.of("Hà Nội")).isEqualTo("ha noi");
    }

    @Test
    @DisplayName("không cắt nhầm tên bắt đầu bằng chữ tp")
    void khong_cat_nham() {
        assertThat(CityKey.of("Huế")).isEqualTo("hue");
        assertThat(CityKey.of(" ")).isNull();
    }
}
