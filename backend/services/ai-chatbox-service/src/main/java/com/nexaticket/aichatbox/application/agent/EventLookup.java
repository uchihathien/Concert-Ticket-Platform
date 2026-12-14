// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.aichatbox.application.agent;

import com.nexaticket.aichatbox.domain.model.CityNames;
import com.nexaticket.aichatbox.domain.model.EventBrief;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Dò sự kiện trong câu khách gõ, bằng code — không chờ mô hình gọi tool.
 *
 * <h2>Vì sao cần</h2>
 *
 * Đo trên qwen2.5 7B: hỏi "Đêm nhạc Trịnh giá vé bao nhiêu?" thì mô hình KHÔNG gọi findEvents và trả lời
 * luôn "chưa thấy sự kiện này"; hỏi BIGBANG thì in ra "&lt;tools&gt;&lt;/tools&gt;" rồi dừng. Danh mục chỉ
 * vài chục sự kiện, nên so tên ngay ở đây là rẻ và chắc chắn, và mô hình nhận sẵn dữ liệu thật.
 *
 * <h2>Cách so tên</h2>
 *
 * Điểm của một sự kiện = độ dài cụm từ LIÊN TIẾP dài nhất chung giữa tên sự kiện và câu hỏi (đã gập dấu),
 * với điều kiện cụm ấy có ít nhất một từ "riêng" — không phải từ chung kiểu "đêm nhạc", "concert", "live",
 * hay tên thành phố. Nhờ vậy "đêm nhạc Trịnh" (3 từ liền) thắng "Hành Trình" (1 từ), còn "concert ở Hà Nội"
 * không khớp sự kiện nào theo tên. Chỉ giữ những sự kiện có điểm cao nhất.
 */
public final class EventLookup {

    private EventLookup() {}

    static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    /** Từ chung: không đủ để nói khách đang nhắc tới MỘT sự kiện cụ thể. */
    private static final Set<String> COMMON = Set.copyOf(List.of(
            "dem",
            "nhac",
            "live",
            "concert",
            "show",
            "tour",
            "world",
            "music",
            "festival",
            "fest",
            "mini",
            "kich",
            "hai",
            "san",
            "khau",
            "giai",
            "chay",
            "workshop",
            "hoi",
            "thao",
            "night",
            "su",
            "kien",
            "ve",
            "gia",
            "nam",
            "mot",
            "va",
            "cua",
            "the",
            "o",
            "tai",
            "voi",
            "cho",
            "nhung",
            "nguoi",
            "khong",
            "co",
            "la",
            "mua",
            "ngay",
            "dien",
            "ban",
            "toi",
            "minh",
            "nao",
            "gi",
            "bao",
            "nhieu",
            "re",
            "nhat",
            "hang",
            "dat",
            "xem",
            "con",
            "tp",
            "thanh",
            "pho",
            // Từ của câu hỏi về thủ tục: "giữ chỗ bao lâu thì phải THANH TOÁN" từng khớp "Hội thảo Công
            // nghệ & Thanh toán" và gắn link sự kiện đó vào câu trả lời về chính sách.
            "toan",
            "hoan",
            "tien",
            "event",
            "events",
            "in",
            "at",
            "of",
            "and",
            "vip",
            "ticket",
            "tickets",
            "ha",
            "noi",
            "da",
            "nang",
            "ho",
            "chi",
            "minh",
            "sai",
            "gon",
            "hue",
            "lat",
            "phong",
            "can",
            "tho",
            "hcm",
            "hn",
            "dong",
            "tet",
            "doi",
            "dai",
            "tinh",
            "khuc",
            "hanoi",
            "saigon",
            "danang",
            "dalat",
            "cuoi",
            "tuan",
            "nay",
            "hay",
            "sau",
            "mai",
            "hom",
            "happening",
            "what",
            "which",
            "where",
            "when",
            "there",
            "are",
            "is",
            "any"));

    /** Sự kiện được nhắc tên trong câu, khớp nhất trước. Rỗng khi câu không nhắc tên sự kiện nào. */
    public static List<EventBrief> mentionedByName(String text, List<EventBrief> catalog) {
        List<String> q = tokens(text);
        if (q.isEmpty()) {
            return List.of();
        }
        int best = 0;
        List<EventBrief> top = new ArrayList<>();
        for (EventBrief event : catalog) {
            int score = score(tokens(event.title()), q);
            if (score == 0) {
                continue;
            }
            if (score > best) {
                best = score;
                top.clear();
            }
            if (score == best) {
                top.add(event);
            }
        }
        // Sự kiện đã diễn hết (không còn suất sắp tới) chỉ được nêu khi không có sự kiện nào cùng tên còn bán:
        // "Đêm nhạc Trịnh giá vé" từng nhận giá của một đêm ở Huế đã diễn từ tháng 10.
        List<EventBrief> upcoming =
                top.stream().filter(e -> e.nextSessionAt() != null).toList();
        return upcoming.isEmpty() ? top : upcoming;
    }

    private static int score(List<String> title, List<String> query) {
        int best = 0;
        for (int i = 0; i < title.size(); i++) {
            for (int j = 0; j < query.size(); j++) {
                int k = 0;
                boolean distinctive = false;
                while (i + k < title.size()
                        && j + k < query.size()
                        && title.get(i + k).equals(query.get(j + k))) {
                    String word = title.get(i + k);
                    if (!COMMON.contains(word)
                            && (word.length() >= 4 || word.chars().anyMatch(Character::isDigit))) {
                        distinctive = true;
                    }
                    k++;
                }
                // Một từ lẻ chỉ đủ khi nó dài và hiếm ("bigbang", "trinh"): từ bốn chữ cái trùng nhau quá dễ —
                // "mang" (mang theo) khớp "Mạng", "cuoi" (cuối tuần) khớp "Cười".
                if (k == 1 && title.get(i).length() < 5) {
                    distinctive = false;
                }
                if (distinctive && k > best) {
                    best = k;
                }
            }
        }
        return best;
    }

    static List<String> tokens(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String folded = CityNames.fold(text);
        return folded.isEmpty() ? List.of() : Arrays.asList(folded.split(" "));
    }

    // --- Lọc theo thành phố, nhóm, ngày --------------------------------------------------------------

    /** Khoảng ngày theo giờ Việt Nam, hai đầu đều tính. */
    public record DateWindow(LocalDate from, LocalDate to, String label) {

        boolean contains(Instant at) {
            if (at == null) {
                return false;
            }
            LocalDate day = at.atZone(VN).toLocalDate();
            return !day.isBefore(from) && !day.isAfter(to);
        }
    }

    private static final Pattern MONTH = Pattern.compile("\\bthang (1[0-2]|[1-9])\\b");

    /** "cuối tuần này", "tháng sau", "tháng 12", "tonight"… → khoảng ngày; không nhắc thời gian thì rỗng. */
    public static Optional<DateWindow> dateWindow(String text, LocalDate today) {
        if (text == null) {
            return Optional.empty();
        }
        String t = " " + CityNames.fold(text) + " ";
        if (t.contains(" hom nay ") || t.contains(" toi nay ") || t.contains(" today ") || t.contains(" tonight ")) {
            return Optional.of(new DateWindow(today, today, "hôm nay"));
        }
        if (t.contains(" ngay mai ") || t.contains(" toi mai ") || t.contains(" tomorrow ")) {
            LocalDate d = today.plusDays(1);
            return Optional.of(new DateWindow(d, d, "ngày mai"));
        }
        if (t.contains(" cuoi tuan ") || t.contains(" weekend ")) {
            LocalDate sunday = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
            boolean next =
                    t.contains(" cuoi tuan sau ") || t.contains(" cuoi tuan toi ") || t.contains(" next weekend ");
            if (next) {
                sunday = sunday.plusWeeks(1);
            }
            LocalDate saturday = sunday.minusDays(1);
            LocalDate from = saturday.isBefore(today) ? today : saturday;
            return Optional.of(new DateWindow(from, sunday, next ? "cuối tuần sau" : "cuối tuần này"));
        }
        if (t.contains(" tuan sau ") || t.contains(" tuan toi ") || t.contains(" next week ")) {
            LocalDate monday = today.with(TemporalAdjusters.next(DayOfWeek.MONDAY));
            return Optional.of(new DateWindow(monday, monday.plusDays(6), "tuần sau"));
        }
        if (t.contains(" tuan nay ") || t.contains(" this week ")) {
            return Optional.of(
                    new DateWindow(today, today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)), "tuần này"));
        }
        if (t.contains(" thang sau ") || t.contains(" thang toi ") || t.contains(" next month ")) {
            LocalDate first = today.plusMonths(1).withDayOfMonth(1);
            return Optional.of(new DateWindow(first, first.with(TemporalAdjusters.lastDayOfMonth()), "tháng sau"));
        }
        if (t.contains(" thang nay ") || t.contains(" this month ")) {
            return Optional.of(new DateWindow(today, today.with(TemporalAdjusters.lastDayOfMonth()), "tháng này"));
        }
        Matcher m = MONTH.matcher(t);
        if (m.find()) {
            int month = Integer.parseInt(m.group(1));
            LocalDate first = today.withDayOfMonth(1).withMonth(month);
            if (first.isBefore(today.withDayOfMonth(1))) {
                first = first.plusYears(1);
            }
            LocalDate from = first.isBefore(today) ? today : first;
            return Optional.of(new DateWindow(from, first.with(TemporalAdjusters.lastDayOfMonth()), "tháng " + month));
        }
        return Optional.empty();
    }

    /** Ngày dạng yyyy-MM-dd do mô hình điền; sai định dạng thì bỏ qua. */
    static Optional<DateWindow> dateWindow(String fromDate, String toDate) {
        LocalDate from = parseDate(fromDate);
        LocalDate to = parseDate(toDate);
        if (from == null && to == null) {
            return Optional.empty();
        }
        LocalDate f = from != null ? from : LocalDate.now(VN);
        LocalDate e = to != null ? to : f.plusYears(5);
        return e.isBefore(f) ? Optional.empty() : Optional.of(new DateWindow(f, e, f + " → " + e));
    }

    private static LocalDate parseDate(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(raw.trim());
        } catch (java.time.format.DateTimeParseException e) {
            return null;
        }
    }

    /** Nhóm sự kiện khách nhắc tới bằng lời ("concert", "kịch", "giải chạy"), theo mã của catalog. */
    public static Optional<String> categoryIn(String text) {
        if (text == null) {
            return Optional.empty();
        }
        String t = " " + CityNames.fold(text) + " ";
        if (t.matches(".*\\b(the thao|giai chay|chay bo|marathon|bong da|giai dau|sport|sports|run)\\b.*")) {
            return Optional.of("the-thao");
        }
        if (t.matches(".*\\b(hoi thao|workshop|toa dam|seminar|talk|hoi nghi|khoa hoc|conference)\\b.*")) {
            return Optional.of("hoi-thao");
        }
        if (t.matches(
                ".*\\b(kich|san khau|hai doc thoai|stand up|comedy|ballet|opera|xiec|nhac kich|theater|theatre)\\b.*")) {
            return Optional.of("san-khau");
        }
        if (t.matches(".*\\b(concert|nhac song|dem nhac|live|acoustic|liveshow|ca nhac|music|show nhac|nhac)\\b.*")) {
            return Optional.of("nhac-song");
        }
        return Optional.empty();
    }

    /** Lọc danh mục theo thành phố (mọi cách viết), nhóm và khoảng ngày; sắp theo suất gần nhất. */
    public static List<EventBrief> filter(
            List<EventBrief> catalog, String city, String category, DateWindow window, int limit) {
        return catalog.stream()
                .filter(e -> city == null || city.isBlank() || CityNames.same(city, e.city()))
                .filter(e -> category == null || category.isBlank() || category.equalsIgnoreCase(e.category()))
                .filter(e -> window == null || window.contains(e.nextSessionAt()))
                .filter(e -> e.nextSessionAt() != null)
                .sorted(Comparator.comparing(EventBrief::nextSessionAt))
                .limit(limit)
                .toList();
    }
}
