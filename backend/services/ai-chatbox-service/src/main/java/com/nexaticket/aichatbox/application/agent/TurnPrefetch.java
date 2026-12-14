// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.aichatbox.application.agent;

import com.nexaticket.aichatbox.domain.model.CityNames;
import com.nexaticket.aichatbox.domain.model.EventBrief;
import com.nexaticket.aichatbox.domain.model.EventRef;
import com.nexaticket.aichatbox.domain.model.ToolInvocation;
import com.nexaticket.aichatbox.domain.model.ToolOutcome;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Tra cứu TRƯỚC khi hỏi mô hình, cho những câu hỏi có đáp án tra được bằng code.
 *
 * <h2>Vì sao không để mô hình tự gọi tool</h2>
 *
 * Đo thật trên qwen2.5 7B (13 câu hỏi): mô hình không gọi tool ở 7 câu — trả lời "chưa thấy sự kiện" về
 * một sự kiện đang bán, bịa giá "250.000 đồng" cho vé giá thật 380.000đ, xin khách "mã đơn dạng UUID"
 * thay vì tự tra đơn. Lời dặn trong prompt là lời nhờ; ở đây code làm phần tra cứu chắc chắn được, rồi
 * đưa kết quả vào tin nhắn trong thẻ {@code <du_lieu_tra_san>} — mô hình chỉ còn việc diễn đạt lại.
 *
 * <p>Chỉ tra những gì câu hỏi NÓI RA: tên sự kiện có trong danh mục, thành phố/nhóm/thời gian khi khách
 * đang tìm sự kiện, và đơn hàng khi khách hỏi về đơn. Câu không khớp gì thì không tra gì — vòng ReAct
 * vẫn chạy như cũ.
 */
final class TurnPrefetch {

    private static final Logger log = LoggerFactory.getLogger(TurnPrefetch.class);

    /** Tối đa bao nhiêu sự kiện được tra chi tiết (giá từng hạng) — mỗi cái là một lần gọi catalog. */
    private static final int MAX_DETAILS = 2;

    private static final Pattern ORDER_INTENT = Pattern.compile(
            "\\b(don hang|don cua|don ve|don so|ma don|ve cua (toi|minh|em)|ve (toi|minh) da mua|da mua|lich su mua"
                    + "|thanh toan chua|da thanh toan|my orders?|my tickets?|order status)\\b");

    private static final Pattern RULES_INTENT = Pattern.compile(
            "\\b(tre em|do tuoi|bao nhieu tuoi|tuoi|mang (vao|theo)|may anh|chup anh|quy dinh|mo cua|cam mang"
                    + "|do an|nuoc uong|trang phuc|dress code|age limit|camera)\\b");

    private static final Pattern EVENT_SEEKING = Pattern.compile(
            "\\b(su kien|show|concert|dien|co gi|goi y|nao|chuong trinh|events?|happening|lich|o dau|khi nao"
                    + "|ngay nao|bao gio|ve|gia|xem gi|choi gi|di dau)\\b");

    private static final Pattern ENGLISH = Pattern.compile(
            "\\b(what|which|where|when|how|is|are|the|any|events?|tickets?|show me|do you|can i|my)\\b",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern VIETNAMESE_MARKS = Pattern.compile(
            "[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđ]", Pattern.CASE_INSENSITIVE);

    /** Kết quả tra trước: khối chữ cho mô hình, kết quả cho các chốt chặn, sự kiện cho đường dẫn. */
    /**
     * @param emptySearchNote câu nói thật khi lọc theo thành phố/nhóm/thời gian mà không ra sự kiện nào —
     *     dùng làm câu trả lời nếu mô hình viết hỏng; {@code null} khi không có
     */
    record Prefetched(
            String block,
            List<ToolOutcome> outcomes,
            List<EventRef> events,
            List<String> toolsUsed,
            String emptySearchNote) {}

    private final ToolDispatcher tools;
    private final Clock clock;

    TurnPrefetch(ToolDispatcher tools, Clock clock) {
        this.tools = tools;
        this.clock = clock;
    }

    Prefetched run(TurnContext turn, String question) {
        LocalDate today = LocalDate.now(clock.withZone(EventLookup.VN));
        StringBuilder block = new StringBuilder();
        block.append("Hôm nay: ")
                .append(today.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.forLanguageTag("vi")))
                .append(' ')
                .append(today)
                .append(" (giờ Việt Nam).\n");
        if (looksEnglish(question)) {
            block.append("Khách viết bằng tiếng Anh: trả lời TOÀN BỘ bằng tiếng Anh.\n");
        }

        List<ToolOutcome> outcomes = new ArrayList<>();
        List<EventRef> events = new ArrayList<>();
        List<String> used = new ArrayList<>();
        StringBuilder emptyNote = new StringBuilder();
        String folded = " " + CityNames.fold(question == null ? "" : question) + " ";
        try {
            prefetchEvents(turn, question, folded, today, block, outcomes, events, used, emptyNote);
            if (ORDER_INTENT.matcher(folded).find()) {
                add(turn, SupportAgentTools.GET_CUSTOMER_PROFILE_AND_HISTORY, Map.of(), block, outcomes, events, used);
            }
        } catch (RuntimeException e) {
            // Tra trước chỉ là phần thêm: hỏng thì mô hình vẫn tự gọi tool như trước.
            log.warn("Không tra trước được cho lượt chat: {}", e.getMessage());
        }
        // Không tra được gì và câu không hỏi theo thời gian / bằng tiếng Anh: không chèn khối nào — tin nhắn
        // giữ đúng hình dạng cũ, và mô hình không phải đọc thêm một thẻ rỗng.
        boolean meaningful = !outcomes.isEmpty()
                || looksEnglish(question)
                || EventLookup.dateWindow(question, today).isPresent();
        return new Prefetched(
                meaningful ? block.toString() : "",
                List.copyOf(outcomes),
                List.copyOf(events),
                List.copyOf(used),
                emptyNote.isEmpty() ? null : emptyNote.toString());
    }

    private void prefetchEvents(
            TurnContext turn,
            String question,
            String folded,
            LocalDate today,
            StringBuilder block,
            List<ToolOutcome> outcomes,
            List<EventRef> events,
            List<String> used,
            StringBuilder emptyNote) {
        List<EventBrief> onSale = tools.listOnSale();
        if (onSale == null || onSale.isEmpty()) {
            return;
        }
        List<EventBrief> named = EventLookup.mentionedByName(question, onSale);
        Optional<String> mentionedCity = CityNames.mentionedIn(question);
        if (mentionedCity.isPresent() && !named.isEmpty()) {
            // "đêm nhạc Trịnh ở Huế": tên khớp hai nơi, thành phố khách nói mới là cái cần.
            named = named.stream()
                    .filter(e -> CityNames.same(mentionedCity.get(), e.city()))
                    .toList();
        }
        if (!named.isEmpty() && named.size() <= 3) {
            record(
                    SupportAgentTools.FIND_EVENTS,
                    tools.describeEvents("prefetch-find", named),
                    block,
                    outcomes,
                    events,
                    used);
            for (EventBrief event : named.stream().limit(MAX_DETAILS).toList()) {
                add(
                        turn,
                        SupportAgentTools.GET_EVENT_DETAILS,
                        Map.of("slug", event.slug()),
                        block,
                        outcomes,
                        events,
                        used);
            }
            if (named.size() == 1 && RULES_INTENT.matcher(folded).find()) {
                add(
                        turn,
                        SupportAgentTools.GET_EVENT_RULES,
                        Map.of("slug", named.get(0).slug()),
                        block,
                        outcomes,
                        events,
                        used);
            }
            return;
        }
        Optional<String> city = CityNames.mentionedIn(question);
        Optional<String> category = EventLookup.categoryIn(question);
        Optional<EventLookup.DateWindow> window = EventLookup.dateWindow(question, today);
        boolean filtered = city.isPresent() || category.isPresent() || window.isPresent();
        if (!filtered || !EVENT_SEEKING.matcher(folded).find()) {
            return;
        }
        Map<String, Object> args = new java.util.LinkedHashMap<>();
        city.ifPresent(c -> args.put("city", c));
        category.ifPresent(c -> args.put("category", c));
        window.ifPresent(w -> {
            args.put("fromDate", w.from().toString());
            args.put("toDate", w.to().toString());
        });
        add(turn, SupportAgentTools.FIND_EVENTS, args, block, outcomes, events, used);
        ToolOutcome last = outcomes.get(outcomes.size() - 1);
        if (!last.failed() && last.payload() != null && last.payload().contains("\"found\":false")) {
            emptyNote
                    .append("Mình chưa thấy sự kiện ")
                    .append(category.map(TurnPrefetch::categoryLabel).orElse(""))
                    .append(city.map(c -> "ở " + c + " ").orElse(""))
                    .append(window.map(w -> w.label() + " (" + VN_DAY.format(w.from())
                                    + (w.to().equals(w.from()) ? "" : " – " + VN_DAY.format(w.to())) + ") ")
                            .orElse(""))
                    .append(
                            "trên NexaTicket. Bạn muốn mình tìm rộng hơn — bỏ điều kiện thời gian hoặc thành phố — không?");
        }
    }

    private static final java.time.format.DateTimeFormatter VN_DAY =
            java.time.format.DateTimeFormatter.ofPattern("d/M");

    private static String categoryLabel(String category) {
        return switch (category) {
            case "nhac-song" -> "nhạc sống ";
            case "san-khau" -> "sân khấu ";
            case "the-thao" -> "thể thao ";
            case "hoi-thao" -> "hội thảo ";
            default -> "";
        };
    }

    private void add(
            TurnContext turn,
            String tool,
            Map<String, Object> args,
            StringBuilder block,
            List<ToolOutcome> outcomes,
            List<EventRef> events,
            List<String> used) {
        ToolDispatcher.DispatchResult result =
                tools.dispatch(turn, new ToolInvocation("prefetch-" + used.size(), tool, args));
        record(tool, result, block, outcomes, events, used);
    }

    private static void record(
            String tool,
            ToolDispatcher.DispatchResult result,
            StringBuilder block,
            List<ToolOutcome> outcomes,
            List<EventRef> events,
            List<String> used) {
        if (result == null || result.outcome() == null) {
            return;
        }
        ToolOutcome outcome = result.outcome();
        outcomes.add(outcome);
        events.addAll(result.events());
        used.add(tool);
        block.append('[')
                .append(tool)
                .append("] ")
                .append(outcome.failed() ? "LỖI: " : "")
                .append(SupportAgentPrompts.neutralizeMarkup(outcome.payload()))
                .append('\n');
    }

    static boolean looksEnglish(String question) {
        if (question == null || VIETNAMESE_MARKS.matcher(question).find()) {
            return false;
        }
        java.util.regex.Matcher m = ENGLISH.matcher(question);
        int hits = 0;
        while (m.find()) {
            hits++;
        }
        return hits >= 2;
    }
}
