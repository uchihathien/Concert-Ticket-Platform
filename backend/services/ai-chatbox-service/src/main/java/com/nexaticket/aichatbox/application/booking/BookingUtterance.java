// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.aichatbox.application.booking;

import com.nexaticket.aichatbox.application.agent.EventLookup;
import java.text.Normalizer;
import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Những điều khách nói về một lần đặt vé trong MỘT câu — số vé, ngày, giờ, trần giá, "rẻ hơn", "suất sớm
 * hơn", "vé đó" — rút ra bằng code, không qua mô hình.
 *
 * <h2>Vì sao không dùng mô hình để trích</h2>
 *
 * <p>Luồng đặt vé trong chat đã được đưa ra khỏi mô hình vì mô hình 7B chậm (30 giây tới 2 phút một lượt)
 * và sai đúng những bước tra cứu có đáp án duy nhất (xem {@link ChatBookingFlow}). Trích thông tin từ một
 * câu "mua 2 vé VIP Bản Tâm ngày 9/1" là việc hẹp, có ngữ pháp lặp lại, nên mẫu câu làm tức thì, đúng mọi
 * lần và kiểm thử được từng cách nói. Câu nào ngoài các mẫu này thì không bị đoán: nó đi tiếp tới mô hình
 * như trước, kèm trạng thái đặt vé đang dở.
 *
 * <h2>Không dấu cũng hiểu</h2>
 *
 * <p>Mọi mẫu chạy trên bản đã gập dấu, <b>cùng độ dài</b> với câu gốc (mỗi ký tự có dấu thành đúng một ký
 * tự không dấu), nên vị trí khớp dùng lại được trên câu gốc để cắt phần đã hiểu ra khỏi chữ còn lại
 * ({@link #residual}) — chữ còn lại mới là tên sự kiện và hạng vé.
 *
 * <p>Riêng "muộn" (trễ) và "muốn" (want) gập dấu thành cùng một chữ; chỗ nào cần phân biệt thì xét câu gốc.
 */
public record BookingUtterance(
        Integer quantity,
        QuantityOp quantityOp,
        LocalDate date,
        EventLookup.DateWindow window,
        LocalTime time,
        Long maxPriceVnd,
        PriceOrder priceOrder,
        SessionOrder sessionOrder,
        boolean refersBack,
        boolean question,
        String residual) {

    /** Số vé đặt thẳng, hay thêm/bớt so với số đang có ("thêm 1 vé nữa", "bớt một vé"). */
    public enum QuantityOp {
        SET,
        ADD,
        SUBTRACT
    }

    /** "rẻ nhất / đắt nhất" chọn tuyệt đối; "rẻ hơn / đắt hơn" so với hạng đang chọn. */
    public enum PriceOrder {
        CHEAPEST,
        PRICIEST,
        CHEAPER,
        PRICIER
    }

    /** "suất đầu / cuối" tuyệt đối; "sớm hơn / muộn hơn" so với suất đang chọn. */
    public enum SessionOrder {
        FIRST,
        LAST,
        EARLIER,
        LATER
    }

    /** Câu có nói điều gì về lựa chọn đặt vé không (không tính {@code question}, {@code refersBack}). */
    public boolean hasSlots() {
        return quantity != null
                || date != null
                || window != null
                || time != null
                || maxPriceVnd != null
                || priceOrder != null
                || sessionOrder != null;
    }

    /** Khoảng ngày khách muốn: ngày cụ thể thắng khoảng tương đối ("cuối tuần"). */
    public Optional<EventLookup.DateWindow> wantedDays() {
        if (date != null) {
            return Optional.of(
                    new EventLookup.DateWindow(date, date, date.getDayOfMonth() + "/" + date.getMonthValue()));
        }
        return Optional.ofNullable(window);
    }

    // --- Mẫu câu ------------------------------------------------------------------------------------

    private static final String WORD_NUMBER = "mot|hai|ba|bon|nam|sau|bay|tam|chin|muoi";

    private static final Pattern DATE_SLASH = Pattern.compile(
            "(?<![\\d/.\\-])(?:ngay\\s+)?(\\d{1,2})\\s*[/\\-.]\\s*(\\d{1,2})(?:\\s*[/\\-.]\\s*(\\d{2,4}))?(?![\\d/])");
    private static final Pattern DATE_WORDS = Pattern.compile("\\b(?:ngay\\s+)?(\\d{1,2})\\s+thang\\s+(\\d{1,2})\\b");
    private static final Pattern DATE_DAY_ONLY =
            Pattern.compile("\\bngay\\s+(\\d{1,2})\\b(?!\\s*(?:thang|[/.\\-]\\s*\\d))");
    private static final Pattern WEEKDAY =
            Pattern.compile("\\b(?:thu\\s+(hai|ba|tu|nam|sau|bay)|chu\\s+nhat)(?:\\s+(tuan\\s+sau|tuan\\s+toi))?\\b");
    private static final Pattern RELATIVE_DAY = Pattern.compile(
            "\\b(hom nay|toi nay|ngay mai|toi mai|cuoi tuan(?:\\s+(?:nay|sau|toi))?|tuan\\s+(?:nay|sau|toi)|thang\\s+(?:nay|sau|toi)|thang\\s+\\d{1,2})\\b");

    /** "19:30", "19h30", "20h", "7 giờ tối" — giờ phải đi kèm h/giờ/dấu hai chấm, số trần không phải giờ. */
    private static final Pattern TIME = Pattern.compile(
            "(?<![\\d:])(?:luc\\s+|vao\\s+|khoang\\s+)?(\\d{1,2})\\s*(?::|h(?![a-z])|gio(?![a-z]))\\s*(\\d{2})?(?!\\d)(?:\\s*(sang|trua|chieu|toi|pm|am)\\b)?");

    private static final Pattern PRICE = Pattern.compile(
            "(?:\\b(duoi|toi da|khong qua|ko qua|max|toi da|tam|khoang|ngan sach|gia)\\s*)?"
                    + "(?<![\\d.,])(\\d{1,3}(?:\\.\\d{3})+|\\d+(?:[.,]\\d+)?)\\s*(trieu|tr|m|k|nghin|ngan|dong|vnd|d)\\b");
    private static final Pattern PRICE_KEYWORD_PLAIN = Pattern.compile(
            "\\b(duoi|toi da|khong qua|ko qua|max|ngan sach)\\s*(\\d{1,3}(?:\\.\\d{3})+|\\d{4,9})(?![\\d.])");

    private static final Pattern CHEAPEST =
            Pattern.compile("\\b(?:(?:loai|hang|ve|khu)\\s+)?(?:gia\\s+)?(?:re|thap) nhat\\b|\\bcheapest\\b"
                    + "|\\b(?:loai|hang|ve|khu)\\s+re\\b(?!\\s+hon)");
    private static final Pattern PRICIEST =
            Pattern.compile("\\b(?:(?:loai|hang|ve|khu)\\s+)?(?:dat|cao|xin|cao cap|dat tien|vip) nhat\\b");
    private static final Pattern CHEAPER =
            Pattern.compile("\\b(?:(?:loai|hang|ve|khu)\\s+)?(?:gia\\s+)?(?:re|thap) hon\\b|\\b(?:giam|xuong) hang\\b");
    private static final Pattern PRICIER = Pattern.compile(
            "\\b(?:(?:loai|hang|ve|khu)\\s+)?(?:gia\\s+)?(?:dat|cao|xin) hon\\b|\\b(?:nang cap|len hang)\\b");

    private static final Pattern FIRST_SESSION = Pattern.compile("\\b(suat dau|suat dau tien|som nhat|dau tien)\\b");
    private static final Pattern EARLIER_SESSION =
            Pattern.compile("\\b(som hon|suat som|suat truoc|suat ngay truoc)\\b");
    private static final Pattern LAST_SESSION = Pattern.compile("\\b(suat cuoi|suat cuoi cung|cuoi cung|muon nhat)\\b");
    private static final Pattern LATER_SESSION = Pattern.compile("\\b(suat sau|suat tiep|sau hon|suat muon)\\b");

    private static final Pattern REFERS_BACK = Pattern.compile(
            "\\b(ve do|su kien do|show do|chuong trinh do|cai do|loai do|hang do|suat do|luc nay|khi nay|vua roi|"
                    + "cai vua xem|ban nay|nhu tren)\\b");

    private static final Pattern QUESTION_WORDS = Pattern.compile(
            "\\b(bao nhieu|the nao|nhu the nao|la gi|o dau|khi nao|may gio|bao lau|vi sao|tai sao|co khong|phai khong)\\b");

    // Số vé -----------------------------------------------------------------------------------------

    private static final Pattern WITH_COMPANIONS = Pattern.compile(
            "\\b(?:cho\\s+)?(?:minh|toi|em|anh|chi|tui|tao|ban than)\\s+(?:va|voi|cung)\\s+(?:(\\d{1,2}|"
                    + WORD_NUMBER
                    + ")\\s+)?(?:nguoi\\s+)?(?:ban be|ban gai|ban trai|nguoi yeu|nguoi than|ban|vo|chong|me|bo|con|co|chu|di|em|anh|chi|nguoi)\\b");
    private static final Pattern NUMBER_TICKET = Pattern.compile(
            "(?<![\\d/.:\\-])(?:(?:nhom|ca nha|gia dinh|hoi)\\s+(?:minh\\s+)?(?:co\\s+)?|(?:di|co)\\s+)?(\\d{1,2}|"
                    + WORD_NUMBER + ")\\s*(?:cai\\s+|chiec\\s+|tam\\s+)?(?:ve|nguoi)\\b");
    private static final Pattern SOLO = Pattern.compile("\\b(?:mot minh|1 minh|solo)\\b");
    private static final Pattern PAIR = Pattern.compile("\\b(?:cap doi|ve doi|hai dua|2 dua|couple)\\b");
    private static final Pattern ADD_TICKET = Pattern.compile("\\b(?:them|cong them|lay them)\\b");
    private static final Pattern SUB_TICKET = Pattern.compile("\\b(?:bot|giam bot|bo bot|bo)\\b");

    // Ý định đặt vé -----------------------------------------------------------------------------------

    private static final Pattern WANTS_BOOK =
            Pattern.compile("\\b(?:dat|mua|lay|giu|book|order)\\b(?:\\s+[a-z0-9]+){0,4}?\\s+ve\\b"
                    + "|\\bcho\\s+(?:minh|toi|em|anh|chi|tui)\\s+(?:\\d{1,2}|" + WORD_NUMBER + ")\\s+ve\\b"
                    + "|\\b(?:muon|can)\\s+(?:dat|mua|lay|giu)\\b");
    private static final Pattern NOT_BOOKING =
            Pattern.compile("\\b(hoan|huy|doi ve|tra ve|chuyen nhuong|tang|ban ve|gia han)\\b");

    private static final Pattern BOOK_VERB_PHRASE = Pattern.compile(
            "^(?:(?:thoi|a|u|uh|ok|oke|vay|the|nhung|ma)\\s+)*(?:(?:toi|minh|em|anh|chi|tui)\\s+)?(?:(?:muon|can|dang can|dang muon)\\s+)?"
                    + "(?:(?:dat|mua|lay|giu|book|order)\\b(?:\\s+(?:giup|ho|cho)\\s+(?:minh|toi|em|anh|chi))?"
                    + "|cho\\s+(?:minh|toi|em|anh|chi|tui))(?:\\s+lai)?\\b");

    /** Câu có phải yêu cầu đặt vé mới không — mẫu rộng hơn "đặt N vé", vẫn loại câu hỏi và hoàn/huỷ vé. */
    public static boolean wantsToBook(String message) {
        if (message == null || message.isBlank()) {
            return false;
        }
        String f = foldKeep(message);
        if (NOT_BOOKING.matcher(f).find() || !WANTS_BOOK.matcher(f).find()) {
            return false;
        }
        // "mua vé ở đâu?", "đặt vé như thế nào?" là câu hỏi cách làm, không phải lệnh đặt.
        boolean asks = message.contains("?") || QUESTION_WORDS.matcher(f).find();
        boolean imperative =
                f.matches(".*\\b(muon|can|giup|cho minh|cho toi|cho em|lay|\\d+ ve|(?:" + WORD_NUMBER + ") ve)\\b.*");
        return !asks || imperative && !message.contains("?");
    }

    /**
     * "mua vé ở đâu?", "đặt vé như thế nào?": câu hỏi cách làm có chứa "mua/đặt vé" nhưng không nói đặt gì,
     * bao nhiêu — để trợ lý trả lời. Có số vé hoặc từ mệnh lệnh ("cho mình", "giúp") thì vẫn là lệnh.
     */
    public static boolean isHowToQuestion(String message) {
        if (message == null) {
            return false;
        }
        String f = foldKeep(message);
        boolean asks = message.contains("?") || QUESTION_WORDS.matcher(f).find();
        boolean imperative =
                f.matches(".*\\b(muon|can|giup|cho minh|cho toi|cho em|lay|\\d+ ve|(?:" + WORD_NUMBER + ") ve)\\b.*");
        return asks && !imperative;
    }

    /** Bỏ cụm "tôi muốn mua / đặt giúp mình / cho mình" ở đầu câu — chỉ còn nội dung cần đặt. */
    public static String withoutBookingVerb(String text) {
        String f = foldKeep(text.strip());
        Matcher m = BOOK_VERB_PHRASE.matcher(f);
        return m.find() ? text.strip().substring(m.end()).strip() : text.strip();
    }

    // --- Phân tích -----------------------------------------------------------------------------------

    public static BookingUtterance parse(String message, LocalDate today) {
        if (message == null || message.isBlank()) {
            return new BookingUtterance(null, null, null, null, null, null, null, null, false, false, "");
        }
        String original = message.strip();
        String f = foldKeep(original);
        boolean[] cut = new boolean[f.length()];

        LocalDate date = null;
        // Ngày: dạng số (9/1) → chữ (9 tháng 1) → thứ trong tuần → "ngày 9". Cụ thể thắng tương đối.
        Matcher m = DATE_SLASH.matcher(f);
        while (m.find() && date == null) {
            date = resolveDate(m.group(1), m.group(2), m.group(3), today);
            if (date != null) {
                mark(cut, m.start(), m.end());
            }
        }
        if (date == null) {
            m = DATE_WORDS.matcher(f);
            if (m.find()) {
                date = resolveDate(m.group(1), m.group(2), null, today);
                if (date != null) {
                    mark(cut, m.start(), m.end());
                }
            }
        }
        if (date == null) {
            m = WEEKDAY.matcher(f);
            if (m.find()) {
                date = weekday(m.group(1), m.group(2) != null, today);
                mark(cut, m.start(), m.end());
            }
        }
        if (date == null) {
            m = DATE_DAY_ONLY.matcher(f);
            if (m.find()) {
                date = resolveDate(m.group(1), String.valueOf(today.getMonthValue()), null, today);
                if (date != null && date.isBefore(today)) {
                    date = date.plusMonths(1);
                }
                if (date != null) {
                    mark(cut, m.start(), m.end());
                }
            }
        }
        EventLookup.DateWindow window = null;
        if (date == null) {
            window = EventLookup.dateWindow(original, today).orElse(null);
            if (window != null) {
                m = RELATIVE_DAY.matcher(f);
                while (m.find()) {
                    mark(cut, m.start(), m.end());
                }
            }
        }

        LocalTime time = null;
        m = TIME.matcher(f);
        while (m.find() && time == null) {
            time = resolveTime(m.group(1), m.group(2), m.group(3));
            if (time != null) {
                mark(cut, m.start(), m.end());
            }
        }

        Long maxPrice = null;
        m = PRICE.matcher(f);
        while (m.find() && maxPrice == null) {
            maxPrice = resolvePrice(m.group(2), m.group(3), m.group(1));
            if (maxPrice != null) {
                mark(cut, m.start(), m.end());
            }
        }
        if (maxPrice == null) {
            m = PRICE_KEYWORD_PLAIN.matcher(f);
            if (m.find()) {
                maxPrice = Long.parseLong(m.group(2).replace(".", ""));
                mark(cut, m.start(), m.end());
            }
        }

        // Phần đã hiểu là ngày/giờ/giá thì không được đọc lại thành số vé ("19h30", "500k").
        String rest = blank(f, cut);

        Integer quantity = null;
        QuantityOp op = QuantityOp.SET;
        m = WITH_COMPANIONS.matcher(rest);
        if (m.find()) {
            Integer others = m.group(1) == null ? Integer.valueOf(1) : number(m.group(1));
            quantity = others == null ? null : 1 + others;
            mark(cut, m.start(), m.end());
        }
        if (quantity == null) {
            m = NUMBER_TICKET.matcher(rest);
            if (m.find()) {
                quantity = number(m.group(1));
                if (quantity != null) {
                    mark(cut, m.start(), m.end());
                }
            }
        }
        if (quantity == null && (m = SOLO.matcher(rest)).find()) {
            quantity = 1;
            mark(cut, m.start(), m.end());
        }
        if (quantity == null && (m = PAIR.matcher(rest)).find()) {
            quantity = 2;
            mark(cut, m.start(), m.end());
        }
        if (quantity != null) {
            if (ADD_TICKET.matcher(rest).find()) {
                op = QuantityOp.ADD;
            } else if (SUB_TICKET.matcher(rest).find()) {
                op = QuantityOp.SUBTRACT;
            }
        }

        // So sánh ("rẻ hơn") xét TRƯỚC tuyệt đối ("rẻ"): "loại rẻ hơn" cũng chứa "loại rẻ".
        PriceOrder priceOrder = null;
        Pattern priceWords = null;
        if (CHEAPER.matcher(f).find()) {
            priceOrder = PriceOrder.CHEAPER;
            priceWords = CHEAPER;
        } else if (PRICIER.matcher(f).find()) {
            priceOrder = PriceOrder.PRICIER;
            priceWords = PRICIER;
        } else if (CHEAPEST.matcher(f).find()) {
            priceOrder = PriceOrder.CHEAPEST;
            priceWords = CHEAPEST;
        } else if (PRICIEST.matcher(f).find()) {
            priceOrder = PriceOrder.PRICIEST;
            priceWords = PRICIEST;
        }
        if (priceWords != null) {
            m = priceWords.matcher(f);
            while (m.find()) {
                mark(cut, m.start(), m.end());
            }
        }

        SessionOrder sessionOrder = null;
        String lower = original.toLowerCase(Locale.ROOT);
        // "muộn" có dấu chắc chắn là trễ; không dấu thì chỉ tin khi đi kèm "suất" ("suat muon").
        boolean late = lower.contains("muộn") && !lower.contains("muốn")
                || LAST_SESSION.matcher(f).find();
        if (FIRST_SESSION.matcher(f).find()) {
            sessionOrder = SessionOrder.FIRST;
        } else if (late
                && (lower.contains("muộn nhất") || LAST_SESSION.matcher(f).find())) {
            sessionOrder = SessionOrder.LAST;
        } else if (EARLIER_SESSION.matcher(f).find()) {
            sessionOrder = SessionOrder.EARLIER;
        } else if (late || LATER_SESSION.matcher(f).find()) {
            sessionOrder = SessionOrder.LATER;
        }

        if (sessionOrder != null) {
            for (Pattern when : List.of(FIRST_SESSION, EARLIER_SESSION, LAST_SESSION, LATER_SESSION)) {
                m = when.matcher(f);
                while (m.find()) {
                    mark(cut, m.start(), m.end());
                }
            }
        }
        boolean refersBack = REFERS_BACK.matcher(f).find();
        boolean question = original.contains("?") || QUESTION_WORDS.matcher(f).find();

        // Chữ còn lại: bỏ phần đã hiểu, bỏ cụm "tôi muốn mua…", bỏ từ nối lặt vặt.
        StringBuilder left = new StringBuilder();
        for (int i = 0; i < original.length(); i++) {
            left.append(cut[i] ? ' ' : original.charAt(i));
        }
        String residual =
                withoutBookingVerb(left.toString().replaceAll("\\s+", " ").strip());
        return new BookingUtterance(
                quantity, op, date, window, time, maxPrice, priceOrder, sessionOrder, refersBack, question, residual);
    }

    // --- Từng phần --------------------------------------------------------------------------------

    private static LocalDate resolveDate(String day, String month, String year, LocalDate today) {
        try {
            int d = Integer.parseInt(day);
            int mo = Integer.parseInt(month);
            if (d < 1 || d > 31 || mo < 1 || mo > 12) {
                return null;
            }
            if (year != null) {
                int y = Integer.parseInt(year);
                return LocalDate.of(y < 100 ? 2000 + y : y, mo, d);
            }
            LocalDate candidate = LocalDate.of(today.getYear(), mo, d);
            // Không nói năm: ngày đã qua nghĩa là năm sau — khách không đặt vé cho quá khứ.
            return candidate.isBefore(today) ? candidate.plusYears(1) : candidate;
        } catch (NumberFormatException | DateTimeException e) {
            return null;
        }
    }

    private static LocalDate weekday(String name, boolean nextWeek, LocalDate today) {
        DayOfWeek day = name == null
                ? DayOfWeek.SUNDAY
                : switch (name) {
                    case "hai" -> DayOfWeek.MONDAY;
                    case "ba" -> DayOfWeek.TUESDAY;
                    case "tu" -> DayOfWeek.WEDNESDAY;
                    case "nam" -> DayOfWeek.THURSDAY;
                    case "sau" -> DayOfWeek.FRIDAY;
                    default -> DayOfWeek.SATURDAY;
                };
        LocalDate found = today.with(TemporalAdjusters.nextOrSame(day));
        return nextWeek ? found.plusWeeks(1) : found;
    }

    private static LocalTime resolveTime(String hour, String minute, String period) {
        try {
            int h = Integer.parseInt(hour);
            int mi = minute == null ? 0 : Integer.parseInt(minute);
            if (h > 23 || mi > 59) {
                return null;
            }
            // "7 giờ tối" = 19:00; "12 trưa" giữ nguyên.
            if (period != null && h < 12 && (period.equals("toi") || period.equals("chieu") || period.equals("pm"))) {
                h += 12;
            }
            return LocalTime.of(h, mi);
        } catch (NumberFormatException | DateTimeException e) {
            return null;
        }
    }

    private static Long resolvePrice(String number, String unit, String keyword) {
        try {
            String n = number;
            double value;
            if (n.matches("\\d{1,3}(\\.\\d{3})+")) {
                value = Double.parseDouble(n.replace(".", ""));
            } else {
                value = Double.parseDouble(n.replace(',', '.'));
            }
            long factor =
                    switch (unit) {
                        case "trieu", "tr", "m" -> 1_000_000L;
                        case "k", "nghin", "ngan" -> 1_000L;
                        default -> 1L;
                    };
            long vnd = Math.round(value * factor);
            // Giá vé thật chưa bao giờ dưới vài chục nghìn: "dưới 500 đ" là gõ thiếu, không phải 500 đồng.
            if (factor == 1L && vnd < 1_000) {
                vnd *= 1_000;
            }
            if (vnd < 10_000 || vnd > 100_000_000L) {
                return null;
            }
            // "tầm/khoảng" là xấp xỉ: nới trần 15% để hạng sát giá không bị loại oan.
            boolean approx = "tam".equals(keyword) || "khoang".equals(keyword);
            return approx ? Math.round(vnd * 1.15) : vnd;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static Integer number(String word) {
        if (word == null) {
            return null;
        }
        return switch (word) {
            case "mot" -> 1;
            case "hai" -> 2;
            case "ba" -> 3;
            case "bon", "tu" -> 4;
            case "nam" -> 5;
            case "sau" -> 6;
            case "bay" -> 7;
            case "tam" -> 8;
            case "chin" -> 9;
            case "muoi" -> 10;
            default -> {
                try {
                    int n = Integer.parseInt(word);
                    yield n >= 1 ? n : null;
                } catch (NumberFormatException e) {
                    yield null;
                }
            }
        };
    }

    private static void mark(boolean[] cut, int from, int to) {
        for (int i = from; i < to && i < cut.length; i++) {
            cut[i] = true;
        }
    }

    private static String blank(String f, boolean[] cut) {
        StringBuilder sb = new StringBuilder(f.length());
        for (int i = 0; i < f.length(); i++) {
            sb.append(cut[i] ? ' ' : f.charAt(i));
        }
        return sb.toString();
    }

    /**
     * Gập dấu và hạ chữ thường, GIỮ NGUYÊN độ dài: mỗi ký tự có dấu thành đúng một ký tự không dấu, nên vị
     * trí khớp trên bản này trỏ đúng chỗ trong câu gốc.
     */
    static String foldKeep(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = Character.toLowerCase(text.charAt(i));
            if (c == 'đ') {
                sb.append('d');
                continue;
            }
            if (c < 128) {
                sb.append(c);
                continue;
            }
            String d = Normalizer.normalize(String.valueOf(c), Normalizer.Form.NFD);
            sb.append(d.isEmpty() || d.charAt(0) >= 0x300 ? c : d.charAt(0));
        }
        return sb.toString();
    }

    /** Các từ trong chữ còn lại, đã gập dấu — để so với tên hạng vé. */
    public List<String> residualTokens() {
        List<String> out = new ArrayList<>();
        for (String t : foldKeep(residual).split("[^a-z0-9]+")) {
            if (!t.isBlank()) {
                out.add(t);
            }
        }
        return out;
    }
}
