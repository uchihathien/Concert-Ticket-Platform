// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog.infrastructure.persistence;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Bỏ dấu tiếng Việt để tìm "trinh" ra "Trịnh".
 *
 * <p>Hai phía phải bỏ dấu <b>cùng một cách</b>: câu tìm bỏ dấu ở Java ({@link #fold}), tiêu đề bỏ
 * dấu ngay trong SQL bằng {@code translate} ({@link #sqlFold}). Dùng {@code translate} thay vì
 * extension {@code unaccent} vì tạo extension cần quyền superuser, còn user của catalog-service
 * thì không có — migration sẽ hỏng ở môi trường thật.
 *
 * <p>Bảng ký tự dưới đây là toàn bộ nguyên âm có dấu của tiếng Việt (chữ thường, dạng dựng sẵn NFC)
 * cộng {@code đ}. SQL gọi {@code lower(normalize(…, NFC))} trước nên chữ hoa và chữ tổ hợp cũng
 * được quy về đúng bảng này.
 */
final class VietnameseFold {

    static final String ACCENTED =
            "àáạảãâầấậẩẫăằắặẳẵ" + "èéẹẻẽêềếệểễ" + "ìíịỉĩ" + "òóọỏõôồốộổỗơờớợởỡ" + "ùúụủũưừứựửữ" + "ỳýỵỷỹ" + "đ";
    static final String PLAIN =
            "aaaaaaaaaaaaaaaaa" + "eeeeeeeeeee" + "iiiii" + "ooooooooooooooooo" + "uuuuuuuuuuu" + "yyyyy" + "d";

    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern SPACES = Pattern.compile("\\s+");

    static {
        if (ACCENTED.length() != PLAIN.length()) {
            throw new IllegalStateException("Bảng bỏ dấu lệch độ dài");
        }
    }

    private VietnameseFold() {}

    /** "  Đêm  nhạc TRỊNH " -> "dem nhac trinh"; chuỗi rỗng hoặc chỉ có khoảng trắng -> null. */
    static String fold(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String s = Normalizer.normalize(text, Normalizer.Form.NFD)
                .replace('Đ', 'D')
                .replace('đ', 'd');
        s = MARKS.matcher(s).replaceAll("");
        return SPACES.matcher(s.toLowerCase(Locale.ROOT).trim()).replaceAll(" ");
    }

    /** Biểu thức SQL bỏ dấu một cột, khớp với {@link #fold}. */
    static String sqlFold(String column) {
        return "translate(lower(normalize(" + column + ", NFC)), '" + ACCENTED + "', '" + PLAIN + "')";
    }
}
