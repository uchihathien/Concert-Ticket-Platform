// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog.infrastructure.persistence;

import java.util.regex.Pattern;

/**
 * Khoá so sánh tên thành phố: "TP. Hồ Chí Minh", "Hồ Chí Minh", "thành phố Hồ Chí Minh" và "TP.HCM"
 * là cùng một nơi.
 *
 * <p>Địa điểm do ban tổ chức tự gõ nên cùng một thành phố có nhiều cách viết. So sánh nguyên văn
 * thì bộ lọc hiện hai mục trùng và chọn mục này sẽ bỏ sót sự kiện ghi theo cách kia. Hai phía phải
 * tính khoá <b>cùng một cách</b>: tham số ở Java ({@link #of}), cột ở SQL ({@link #sql}).
 */
final class CityKey {

    /** Tiền tố hành chính, sau khi đã bỏ dấu: "tp", "tp.", "thanh pho". */
    private static final Pattern PREFIX = Pattern.compile("^(tp|thanh pho)\\.?\\s*");

    private CityKey() {}

    /** "TP. Hồ Chí Minh" -> "ho chi minh"; rỗng -> null. */
    static String of(String city) {
        String folded = VietnameseFold.fold(city);
        if (folded == null) {
            return null;
        }
        String key = PREFIX.matcher(folded).replaceFirst("").trim();
        return alias(key);
    }

    private static String alias(String key) {
        return "hcm".equals(key) ? "ho chi minh" : key;
    }

    /** Biểu thức SQL tính khoá cho một cột, khớp với {@link #of}. */
    static String sql(String column) {
        String folded = "regexp_replace(btrim(" + VietnameseFold.sqlFold(column) + "), '\\s+', ' ', 'g')";
        String stripped = "btrim(regexp_replace(" + folded + ", '^(tp|thanh pho)\\.?\\s*', ''))";
        return "(CASE WHEN " + stripped + " = 'hcm' THEN 'ho chi minh' ELSE " + stripped + " END)";
    }
}
