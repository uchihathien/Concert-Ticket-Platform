// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexaticket.catalog.support.CatalogTestBase;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Khoá thành phố tính trong Postgres phải trùng khoá tính ở Java, nếu không bộ lọc lặng lẽ trượt. */
class CityKeySqlIT extends CatalogTestBase {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    @DisplayName("CityKey.sql trong Postgres cho cùng kết quả với CityKey.of")
    void sql_khop_java() {
        for (String city : List.of(
                "Hồ Chí Minh",
                "TP. Hồ Chí Minh",
                " tp  Hồ   Chí Minh ",
                "Thành phố Hồ Chí Minh",
                "TP.HCM",
                "Hà Nội",
                "Huế",
                "Đà Nẵng")) {
            String sqlKey = jdbc.queryForObject(
                    "SELECT " + CityKey.sql("x") + " FROM (VALUES (CAST(? AS text))) t(x)", String.class, city);
            assertThat(sqlKey).as(city).isEqualTo(CityKey.of(city));
        }
    }
}
