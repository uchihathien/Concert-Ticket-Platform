// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.aichatbox.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexaticket.aichatbox.domain.model.CityNames;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CityNamesTest {

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({
        "Sài Gòn, TP. Hồ Chí Minh",
        "tp hcm, TP. Hồ Chí Minh",
        "TP.HCM, TP. Hồ Chí Minh",
        "Hồ Chí Minh, TP. Hồ Chí Minh",
        "Thành phố Hồ Chí Minh, TP. Hồ Chí Minh",
        "Hà nội, Hà Nội",
        "hanoi, Hà Nội",
        "da nang, Đà Nẵng",
        "Pleiku, Pleiku"
    })
    void doi_ve_ten_catalog(String typed, String expected) {
        assertThat(CityNames.canonical(typed)).isEqualTo(expected);
    }

    @Test
    void do_thanh_pho_trong_cau_tu_do() {
        assertThat(CityNames.mentionedIn("có sk nào ở tp hcm k")).contains("TP. Hồ Chí Minh");
        assertThat(CityNames.mentionedIn("Có sự kiện nào ở Sài Gòn không?")).contains("TP. Hồ Chí Minh");
        assertThat(CityNames.mentionedIn("What events are happening in Hanoi?")).contains("Hà Nội");
        assertThat(CityNames.mentionedIn("giá vé đêm nhạc Trịnh")).isEmpty();
    }

    @Test
    void cung_thanh_pho_bat_ke_cach_viet() {
        assertThat(CityNames.same("sài gòn", "TP. Hồ Chí Minh")).isTrue();
        assertThat(CityNames.same("Hà nội", "Hà Nội")).isTrue();
        assertThat(CityNames.same("Huế", "Hà Nội")).isFalse();
    }
}
