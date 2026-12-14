// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.aichatbox.domain.model;

import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Tên thành phố khách gõ → tên catalog lưu.
 *
 * <h2>Vì sao cần</h2>
 *
 * Bộ lọc {@code city} của catalog so khớp ĐÚNG từng ký tự với tên đã lưu ("TP. Hồ Chí Minh", "Hà Nội").
 * Khách và mô hình thì viết "Sài Gòn", "tp hcm", "Hồ Chí Minh", "Hà nội". Đo được lỗi thật: hỏi "có sự
 * kiện nào ở Sài Gòn" thì trợ lý trả lời "chưa thấy sự kiện nào" trong khi danh mục có 22 sự kiện ở TP.HCM.
 *
 * <p>So khớp trên chữ đã gập dấu, bỏ dấu câu và tiền tố "tp"/"thành phố", nên mọi cách viết thường gặp đều
 * về cùng một khoá. Tên lạ thì trả nguyên văn: catalog có thể có thành phố mới mà danh sách này chưa biết.
 */
public final class CityNames {

    private CityNames() {}

    /** Khoá đã gập → tên catalog. Thứ tự: cách viết dài trước, để dò trong câu không khớp nhầm phần ngắn. */
    private static final Map<String, String> ALIASES = new LinkedHashMap<>();

    static {
        alias("TP. Hồ Chí Minh", "ho chi minh", "hcm", "hcmc", "sai gon", "saigon", "sg");
        alias("Hà Nội", "ha noi", "hanoi", "hn");
        alias("Đà Nẵng", "da nang", "danang");
        alias("Hải Phòng", "hai phong", "haiphong");
        alias("Đà Lạt", "da lat", "dalat");
        alias("Huế", "hue");
        alias("Cần Thơ", "can tho", "cantho");
        alias("Nha Trang", "nha trang", "nhatrang");
        alias("Vũng Tàu", "vung tau", "vungtau");
        alias("Quy Nhơn", "quy nhon", "quynhon");
    }

    private static void alias(String canonical, String... keys) {
        for (String key : keys) {
            ALIASES.put(key, canonical);
        }
    }

    /**
     * Tên catalog của một thành phố khách gõ, hoặc chính chuỗi ấy (đã cắt khoảng trắng) nếu không nhận ra.
     *
     * @return {@code null} khi đầu vào rỗng
     */
    public static String canonical(String city) {
        if (city == null || city.isBlank()) {
            return null;
        }
        String key = stripPrefix(fold(city));
        String known = ALIASES.get(key);
        return known != null ? known : city.trim();
    }

    /** Thành phố nhắc tới trong một câu tự do ("có show nào ở sài gòn k"), nếu có. */
    public static Optional<String> mentionedIn(String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        String folded = " " + fold(text) + " ";
        // Khoá dài trước: "ho chi minh" phải thắng "hcm"; khoá hai ký tự ("hn", "sg") chỉ khớp nguyên từ.
        return ALIASES.entrySet().stream()
                .sorted((a, b) ->
                        Integer.compare(b.getKey().length(), a.getKey().length()))
                .filter(e -> folded.contains(" " + e.getKey() + " "))
                .map(Map.Entry::getValue)
                .findFirst();
    }

    /** Hai tên có cùng là một thành phố không, bất kể cách viết. */
    public static boolean same(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return stripPrefix(fold(canonical(a))).equals(stripPrefix(fold(canonical(b))));
    }

    /** Cụm "ở/tại &lt;thành phố&gt;" trong một câu — để bỏ nó khỏi phần tên sự kiện. */
    public static List<String> foldedKeys() {
        return List.copyOf(ALIASES.keySet());
    }

    private static String stripPrefix(String folded) {
        return folded.replaceFirst("^(tp|thanh pho|tinh)\\s+", "").trim();
    }

    /** Chữ thường, không dấu, chỉ chữ và số, cách nhau một khoảng trắng. */
    public static String fold(String text) {
        String lower = text.toLowerCase(Locale.ROOT).replace('đ', 'd');
        return Normalizer.normalize(lower, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replaceAll("[^\\p{L}\\p{N}]+", " ")
                .trim();
    }
}
