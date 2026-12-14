// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.aichatbox.application.agent;

import com.nexaticket.aichatbox.domain.model.Exchange;
import com.nexaticket.aichatbox.domain.model.ToolInvocation;
import com.nexaticket.aichatbox.domain.model.ToolOutcome;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Chốt chặn HÌNH DẠNG câu trả lời: chặn câu mà khách nhìn là biết máy hỏng, trước khi nó tới khách.
 *
 * <h2>Ba lỗi đo được trên mô hình 7B chạy tại chỗ</h2>
 *
 * <ol>
 *   <li><b>Mẫu chưa điền</b> ({@link #TEMPLATE_PLACEHOLDER}). Khách hỏi một sự kiện, mô hình không gọi
 *       tool mà in ra một mẫu: "Diễn ra vào: [Ngày tháng năm] · Địa điểm: [Tên địa điểm]". Câu không có
 *       con số nào nên {@link AnswerGrounding} để lọt, và khách nhận một tờ phiếu trống.
 *   <li><b>Chữ Hán giữa câu</b> ({@link #FOREIGN_SCRIPT}). Gọi tool lỗi xong, mô hình (huấn luyện chủ yếu
 *       bằng tiếng Trung) chuyển ngôn ngữ giữa chừng và đọc to cả chỉ dẫn nội bộ: "保持在120字内…".
 *   <li><b>Nói về sự kiện chưa tra</b> ({@link #UNLOOKED_EVENT}). "Mình đã tìm thấy sự kiện "Sự kiện âm
 *       nhạc Trịnh Công Sơn"" — một cái tên danh mục không có, trong một lượt không gọi tool nào.
 * </ol>
 *
 * <h2>Vì sao trả về lời nhắc thay vì câu thay thế</h2>
 *
 * {@link AnswerGrounding} và {@link BookingClaimGuard} thay câu sai bằng một câu cố định. Ở đây làm
 * vậy thì phí: ba lỗi này mô hình <i>sửa được</i> nếu được nhắc — gọi findEvents rồi viết lại. Nên
 * kết quả là một {@link Rejected} mang lời nhắc cho mô hình; vòng ReAct cho nó một lượt sửa, và chỉ
 * khi lượt sửa vẫn hỏng mới dùng câu thay thế.
 *
 * <h2>Không chặn oan</h2>
 *
 * <ul>
 *   <li>Chữ trong ngoặc vuông chỉ tính khi có chữ cái và KHÔNG đứng ngay trước "(" — liên kết markdown
 *       {@code [Mua vé](/events/x)} không phải ô trống. Chữ trong ngoặc mà khách tự gõ cũng không tính.
 *   <li>Chữ Hán đi qua khi khách nhắn bằng chữ Hán (prompt cho phép trả lời theo ngôn ngữ khách), hoặc
 *       khi nó nằm nguyên văn trong kết quả tool (tên sự kiện có chữ Nhật).
 *   <li>Tên sự kiện có nguồn khi nó nằm trong kết quả tool của lượt, hoặc trong một lượt trợ lý TRƯỚC lượt
 *       này. Đã tra mà danh mục không ra thì được nhắc lại tên khách gõ ("mình chưa thấy sự kiện "X"").
 * </ul>
 */
public final class AnswerShapeGuard {

    private AnswerShapeGuard() {}

    public static final String TEMPLATE_PLACEHOLDER = "TEMPLATE_PLACEHOLDER";
    public static final String FOREIGN_SCRIPT = "FOREIGN_SCRIPT";
    public static final String UNLOOKED_EVENT = "UNLOOKED_EVENT";
    public static final String UNBACKED_PROPOSAL = "UNBACKED_PROPOSAL";
    public static final String UNSOURCED_PRICE = "UNSOURCED_PRICE";
    public static final String TOOL_MARKUP = "TOOL_MARKUP";
    public static final String EMPTY_PROMISE = "EMPTY_PROMISE";
    public static final String ASKS_INTERNAL_ID = "ASKS_INTERNAL_ID";
    public static final String DENIED_WITHOUT_LOOKUP = "DENIED_WITHOUT_LOOKUP";
    public static final String IGNORED_KNOWLEDGE = "IGNORED_KNOWLEDGE";

    /**
     * Nguồn ngoài kết quả tool của vòng ReAct.
     *
     * @param knowledgeText nội dung các đoạn tri thức và khối tra sẵn của lượt — số tiền trong đó có nguồn
     * @param prefetchedTools callId → tên tool của những kết quả {@code TurnPrefetch} tra sẵn
     * @param knowledgeRetrieved lượt này có lấy được đoạn tri thức nào không
     */
    public record Sources(String knowledgeText, Map<String, String> prefetchedTools, boolean knowledgeRetrieved) {

        static final Sources NONE = new Sources("", Map.of(), false);
    }

    public sealed interface Verdict permits Pass, Rejected {}

    public record Pass() implements Verdict {}

    /**
     * @param reason một trong ba hằng ở trên — cũng là tag của metric
     * @param correction lời nhắc gửi lại cho mô hình (khách không thấy)
     */
    public record Rejected(String reason, String correction) implements Verdict {}

    /** Ô trống kiểu {@code [Ngày tháng năm]}: có chữ cái, không phải nhãn liên kết markdown. */
    private static final Pattern BRACKET_SLOT = Pattern.compile("\\[([^\\[\\]\\n]{1,60})\\](?!\\()");

    private static final Pattern BRACE_SLOT = Pattern.compile("\\{\\{[^{}\\n]{1,60}\\}\\}");

    private static final Pattern LETTER = Pattern.compile("\\p{L}");

    /** Chữ Hán, kana Nhật, Hangul. Tiếng Việt viết bằng chữ Latinh nên không có ký tự nào trong đây. */
    private static final Pattern CJK_RUN = Pattern.compile("[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\\p{IsHangul}]+");

    /** {@code sự kiện "X"}, {@code sự kiện “X”}, {@code sự kiện «X»} — có hoặc không có dấu hai chấm. */
    private static final Pattern QUOTED_EVENT = Pattern.compile(
            "s[ựu]\\s*ki[ệe]n\\s*:?\\s*[\"“«„]\\s*([^\"”»\\n]{2,100}?)\\s*[\"”»]",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** Dòng liệt kê {@code · Sự kiện: X} — kiểu mô hình hay dùng khi tóm tắt một đề xuất tự nghĩ ra. */
    private static final Pattern LABELLED_EVENT = Pattern.compile(
            "s[ựu]\\s*ki[ệe]n\\s*:\\s*([^\"“«\\n][^\\n]{1,99})", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /**
     * Lời nói rằng đề xuất/thẻ ĐÃ có — trên chữ đã gập dấu. Câu hỏi "bạn có muốn mình lập đề xuất không"
     * không khớp (không có "da lap"); "chưa lập" cũng không.
     */
    private static final Pattern PROPOSAL_CLAIM =
            Pattern.compile("\\bda (lap|tao|gui) (de xuat|the)|\\bthe (ben )?duoi( day)?\\b|\\btren the\\b");

    private static final Set<String> EVENT_LOOKUP_TOOLS =
            Set.of(SupportAgentTools.FIND_EVENTS, SupportAgentTools.GET_EVENT_DETAILS);

    /**
     * @param answer câu trả lời đã gỡ dấu nội bộ
     * @param userQuery câu khách gõ ở lượt này (nguyên văn)
     * @param outcomes mọi kết quả tool của lượt này
     * @param priorTurns hội thoại TRƯỚC lượt này — không gồm câu trả lời đang xét hay bản bị từ chối
     * @param thisTurn các mục của lượt này trong transcript (để biết lời gọi nào là tool gì)
     */
    public static Verdict check(
            String answer,
            String userQuery,
            List<ToolOutcome> outcomes,
            List<Exchange> priorTurns,
            List<Exchange> thisTurn) {
        return check(answer, userQuery, outcomes, priorTurns, thisTurn, Sources.NONE);
    }

    public static Verdict check(
            String answer,
            String userQuery,
            List<ToolOutcome> outcomes,
            List<Exchange> priorTurns,
            List<Exchange> thisTurn,
            Sources sources) {
        if (answer == null || answer.isBlank()) {
            return new Pass();
        }
        String query = userQuery == null ? "" : userQuery;

        String payloads = payloadText(outcomes);
        String slot = firstPlaceholder(answer, query, payloads + "\n" + sources.knowledgeText());
        if (slot != null) {
            return new Rejected(
                    TEMPLATE_PLACEHOLDER,
                    note("câu trả lời vừa rồi còn ô trống \"" + slot + "\" — đó là mẫu chưa điền, không gửi cho "
                            + "khách được. Gọi findEvents (rồi getEventDetails) để lấy thông tin thật và viết lại "
                            + "câu trả lời đầy đủ, không dùng ngoặc vuông. Tra không ra thì nói thẳng là chưa thấy."));
        }

        if (hasStrayCjk(answer, query, payloads)) {
            return new Rejected(
                    FOREIGN_SCRIPT,
                    note("câu trả lời vừa rồi có chữ không phải tiếng Việt. Viết lại TOÀN BỘ bằng tiếng Việt, ngắn "
                            + "gọn, không nhắc tới hướng dẫn nội bộ."));
        }

        if (claimsProposal(answer) && !payloads.contains("\"proposed\":true")) {
            return new Rejected(
                    UNBACKED_PROPOSAL,
                    note("câu trả lời vừa rồi nói đã lập đề xuất hoặc có thẻ để bấm, nhưng lượt này CHƯA gọi "
                            + "proposeBooking nên khách không có thẻ nào. Gọi getEventDetails với slug của sự kiện để "
                            + "lấy sessionId và zoneCode của hạng vé khách chọn, rồi gọi proposeBooking với slug, "
                            + "sessionId, zoneCode và quantity. Chỉ nhắc tới thẻ sau khi tool trả proposed=true; "
                            + "tool từ chối thì nói lại lý do cho khách."));
        }

        Verdict extra = checkBehaviour(answer, query, outcomes, payloads, priorTurns, thisTurn, sources);
        if (extra instanceof Rejected) {
            return extra;
        }

        String unsourced = firstUnsourcedEvent(answer, query, outcomes, payloads, priorTurns, thisTurn);
        if (unsourced != null) {
            return new Rejected(
                    UNLOOKED_EVENT,
                    note("câu trả lời vừa rồi nhắc tới sự kiện \"" + unsourced + "\" nhưng danh mục chưa trả về "
                            + "sự kiện nào mang tên đó. Gọi findEvents với tên khách nói trước khi mô tả sự kiện, "
                            + "và chỉ dùng đúng tên, ngày, giá mà tool trả về."));
        }
        return new Pass();
    }

    // --- Các lỗi đo được ở lần chat thử 13/12 ---------------------------------------------------------

    /** Lệnh gọi tool bị in ra thành chữ: "&lt;tools&gt;&lt;/tools&gt;", "&lt;tool_call&gt;", JSON có "name". */
    private static final Pattern TOOL_MARKUP_SHAPE = Pattern.compile(
            "</?\\s*tools?\\s*>|</?\\s*tool_call\\s*>|\"name\"\\s*:\\s*\"(find|get|propose|request|report|escalate|remember|forget)[A-Za-z]*\""
                    // Mô hình chép khoá JSON của kết quả tool ra câu trả lời: khách nhận đúng "found: false".
                    + "|(?i)\\bfound\"?\\s*:\\s*(true|false)\\b");

    /** "mình sẽ tìm …, bạn đợi chút nhé" — hứa tra mà không tra. Trên chữ đã gập dấu. */
    private static final Pattern PROMISE =
            Pattern.compile("\\b(minh|toi|em) (se|dang|di|xin phep) (tim|tra|kiem tra|xem|tim kiem|tra cuu)\\b");

    private static final Pattern WAIT = Pattern.compile(
            "\\b(doi|cho) (ti|chut|mot chut|xiu|lat|giay lat)\\b|\\b(mot chut|chut|it) thoi gian\\b|\\bvui long cho\\b"
                    + "|\\bxin cho\\b|\\bse (bao lai|phan hoi|tra loi) (sau|ngay)\\b");

    /** Nói "không có / chưa thấy sự kiện". Trên chữ đã gập dấu. */
    private static final Pattern DENIAL = Pattern.compile(
            "\\b(chua|khong) (thay|tim thay|co)( co)? (su kien|show|chuong trinh)|chua ban ve|khong ban ve");

    /** Nói "không có thông tin / chính sách". Trên chữ đã gập dấu. */
    private static final Pattern NO_INFO =
            Pattern.compile("\\b(chua|khong) (thay|co|tra duoc|tim thay) (thong tin|chinh sach|quy dinh)");

    /** Số tiền trong câu: 380.000đ, 450000 VND, 450 nghìn, 450k, 1,2 triệu. */
    private static final Pattern MONEY_FULL =
            Pattern.compile("(\\d{1,3}(?:[.,]\\d{3})+|\\d{4,})\\s*(đồng|đ|vnd|vnđ|₫)", Pattern.CASE_INSENSITIVE);

    private static final Pattern MONEY_THOUSANDS =
            Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(nghìn|ngàn|k)\\b", Pattern.CASE_INSENSITIVE);

    private static final Pattern MONEY_MILLIONS =
            Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(triệu|tr)\\b", Pattern.CASE_INSENSITIVE);

    private static final Pattern NUMBER = Pattern.compile("\\d{1,3}(?:[.,]\\d{3})+|\\d+");

    private static Verdict checkBehaviour(
            String answer,
            String query,
            List<ToolOutcome> outcomes,
            String payloads,
            List<Exchange> priorTurns,
            List<Exchange> thisTurn,
            Sources sources) {
        String folded = TextFolding.fold(answer).replaceAll("[^\\p{L}\\p{N}]+", " ");
        boolean calledTools = thisTurn.stream().anyMatch(e -> e instanceof Exchange.AssistantRequestedTools);
        Map<String, String> names = new HashMap<>(sources.prefetchedTools());
        names.putAll(toolNamesByCallId(thisTurn));

        if (TOOL_MARKUP_SHAPE.matcher(answer).find()) {
            return new Rejected(
                    TOOL_MARKUP,
                    note("câu trả lời vừa rồi in lệnh gọi tool ra thành chữ. Muốn tra thì GỌI TOOL thật (findEvents, "
                            + "getEventDetails…); có dữ liệu rồi thì viết câu trả lời bình thường cho khách."));
        }
        if (!calledTools
                && PROMISE.matcher(folded).find()
                && WAIT.matcher(folded).find()) {
            return new Rejected(
                    EMPTY_PROMISE,
                    note("câu trả lời vừa rồi hứa sẽ tìm rồi bảo khách đợi, nhưng không gọi tool nào — khách sẽ đợi "
                            + "mãi. Gọi tool cần thiết NGAY bây giờ (vd. findEvents với tên khách nói) rồi trả lời."));
        }
        if (folded.contains("uuid")) {
            return new Rejected(
                    ASKS_INTERNAL_ID,
                    note("đừng hỏi khách mã UUID — khách không biết mã nội bộ. Hỏi về đơn hàng thì gọi "
                            + "getCustomerProfileAndHistory để tự xem các đơn gần nhất của khách rồi trả lời."));
        }
        if (DENIAL.matcher(folded).find()) {
            boolean lookedUp = outcomes.stream().anyMatch(o -> isEventLookup(names.get(o.callId())));
            boolean found = outcomes.stream()
                    .anyMatch(o -> SupportAgentTools.FIND_EVENTS.equals(names.get(o.callId()))
                            && !o.failed()
                            && o.payload() != null
                            && o.payload().contains("\"found\":true"));
            if (!lookedUp) {
                return new Rejected(
                        DENIED_WITHOUT_LOOKUP,
                        note(
                                "câu trả lời vừa rồi nói không có sự kiện nhưng lượt này CHƯA tra danh mục. Gọi findEvents "
                                        + "(theo tên, hoặc theo city/category khách nói) trước khi kết luận."));
            }
            if (found) {
                return new Rejected(
                        DENIED_WITHOUT_LOOKUP,
                        note("câu trả lời vừa rồi nói không có sự kiện, nhưng kết quả tra cứu CÓ sự kiện (found=true). "
                                + "Trả lời dựa trên các sự kiện đó, dùng đúng tên, ngày và giá trong kết quả."));
            }
        }
        if (sources.knowledgeRetrieved() && NO_INFO.matcher(folded).find() && !anyData(outcomes)) {
            return new Rejected(
                    IGNORED_KNOWLEDGE,
                    note("câu trả lời vừa rồi nói chưa có thông tin, nhưng thẻ <tai_lieu> trong tin nhắn của khách có "
                            + "đoạn liên quan. Đọc lại các đoạn đó và trả lời theo đúng nội dung của chúng."));
        }
        String price = firstUnsourcedAmount(
                answer,
                payloads + "\n" + sources.knowledgeText() + "\n" + priorAssistantText(priorTurns) + "\n" + query);
        if (price != null) {
            return new Rejected(
                    UNSOURCED_PRICE,
                    note("câu trả lời vừa rồi có số tiền \"" + price + "\" không có trong kết quả tra cứu nào. Gọi "
                            + "getEventDetails để lấy giá thật của từng hạng vé; chỉ dùng đúng con số tool trả về."));
        }
        return new Pass();
    }

    /** Null-an-toàn: kết quả tra trước không có lời gọi tương ứng trong transcript. */
    private static boolean isEventLookup(String toolName) {
        return toolName != null && EVENT_LOOKUP_TOOLS.contains(toolName);
    }

    private static boolean anyData(List<ToolOutcome> outcomes) {
        return outcomes.stream()
                .anyMatch(
                        o -> !o.failed() && o.payload() != null && !o.payload().contains("\"found\":false"));
    }

    /**
     * Số tiền đầu tiên trong câu trả lời mà không nguồn nào có — kể cả khi nhân lên theo số vé (1–6).
     * Số nhỏ hơn 1.000 không tính: đó là số lượng, giờ, không phải tiền.
     */
    static String firstUnsourcedAmount(String answer, String sourceText) {
        java.util.Set<Long> known = new java.util.HashSet<>();
        Matcher n = NUMBER.matcher(sourceText == null ? "" : sourceText);
        while (n.find()) {
            Long v = parseLong(n.group().replaceAll("[.,]", ""));
            if (v != null && v >= 1000) {
                known.add(v);
            }
        }
        // Số tiền viết tắt trong nguồn — nhất là ngân sách khách gõ ("dưới 500k", "300 nghìn"): mô hình
        // viết lại thành "500.000đ" là đúng ý khách, không phải giá bịa.
        for (Map.Entry<String, Long> amount : amounts(sourceText == null ? "" : sourceText)) {
            known.add(amount.getValue());
        }
        for (Map.Entry<String, Long> amount : amounts(answer)) {
            long v = amount.getValue();
            if (v < 1000) {
                continue;
            }
            boolean sourced = false;
            for (int q = 1; q <= 6 && !sourced; q++) {
                sourced = v % q == 0 && known.contains(v / q);
            }
            if (!sourced) {
                return amount.getKey();
            }
        }
        return null;
    }

    private static List<Map.Entry<String, Long>> amounts(String answer) {
        List<Map.Entry<String, Long>> out = new ArrayList<>();
        Matcher full = MONEY_FULL.matcher(answer);
        while (full.find()) {
            Long v = parseLong(full.group(1).replaceAll("[.,]", ""));
            if (v != null) {
                out.add(Map.entry(full.group(), v));
            }
        }
        Matcher k = MONEY_THOUSANDS.matcher(answer);
        while (k.find()) {
            Double d = parseDecimal(k.group(1));
            if (d != null) {
                out.add(Map.entry(k.group(), Math.round(d * 1_000)));
            }
        }
        Matcher m = MONEY_MILLIONS.matcher(answer);
        while (m.find()) {
            Double d = parseDecimal(m.group(1));
            if (d != null) {
                out.add(Map.entry(m.group(), Math.round(d * 1_000_000)));
            }
        }
        return out;
    }

    private static Long parseLong(String digits) {
        try {
            return digits.isEmpty() || digits.length() > 15 ? null : Long.parseLong(digits);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** "1,2" và "1.2" đều là một phẩy hai; "450.000" thì không đi vào đây (đã là MONEY_FULL). */
    private static Double parseDecimal(String raw) {
        try {
            return Double.parseDouble(raw.replace(',', '.'));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static boolean claimsProposal(String answer) {
        return PROPOSAL_CLAIM
                .matcher(TextFolding.fold(answer).replaceAll("[^\\p{L}\\p{N}]+", " "))
                .find();
    }

    private static String note(String body) {
        return "[Ghi chú hệ thống — khách không thấy dòng này] Không gửi được: " + body;
    }

    /**
     * Ngoặc vuông có chữ là ô trống của mẫu — TRỪ KHI chính dữ liệu đã tra có nó. Tên sự kiện thật
     * hay mang ngoặc vuông ("[BẾN THÀNH] Đêm nhạc Quốc Thiên", "[LEMLAB] Workshop…"); chặn chúng
     * thì câu trả lời đúng bị vứt, mô hình viết lại mất thêm nửa phút, rồi khách vẫn nhận câu dự
     * phòng. So sau khi bỏ dấu và chữ hoa: mô hình hay đổi "[ĐAN]" thành "[Đan]".
     */
    private static String firstPlaceholder(String answer, String query, String sources) {
        String foldedSources = TextFolding.fold(sources == null ? "" : sources);
        Matcher m = BRACKET_SLOT.matcher(answer);
        while (m.find()) {
            String inside = m.group(1).trim();
            if (LETTER.matcher(inside).find()
                    && !query.contains(m.group())
                    && !foldedSources.contains(TextFolding.fold(m.group()))) {
                return m.group();
            }
        }
        Matcher braces = BRACE_SLOT.matcher(answer);
        if (braces.find() && !query.contains(braces.group())) {
            return braces.group();
        }
        return null;
    }

    private static boolean hasStrayCjk(String answer, String query, String payloads) {
        if (CJK_RUN.matcher(query).find()) {
            return false;
        }
        Matcher m = CJK_RUN.matcher(answer);
        while (m.find()) {
            if (!payloads.contains(m.group())) {
                return true;
            }
        }
        return false;
    }

    private static String firstUnsourcedEvent(
            String answer,
            String query,
            List<ToolOutcome> outcomes,
            String payloads,
            List<Exchange> priorTurns,
            List<Exchange> thisTurn) {
        List<String> names = mentionedEventNames(answer);
        if (names.isEmpty()) {
            return null;
        }
        String sources = comparable(payloads + "\n" + priorAssistantText(priorTurns));
        boolean lookedUpAndMissed = lookedUpEvents(outcomes, thisTurn) && !anyEventFound(outcomes, thisTurn);
        String asked = comparable(query);
        for (String name : names) {
            String probe = comparable(name);
            if (probe.isBlank() || sources.contains(probe)) {
                continue;
            }
            // Đã tra mà không ra: nhắc lại đúng tên khách gõ là câu trả lời đúng ("chưa thấy sự kiện X").
            if (lookedUpAndMissed && asked.contains(probe)) {
                continue;
            }
            return name;
        }
        return null;
    }

    static List<String> mentionedEventNames(String answer) {
        List<String> names = new ArrayList<>();
        for (Pattern p : List.of(QUOTED_EVENT, LABELLED_EVENT)) {
            Matcher m = p.matcher(answer);
            while (m.find()) {
                String name = m.group(1).replaceAll("[\\s.,;:!?)]+$", "").trim();
                if (name.length() >= 2) {
                    names.add(name);
                }
            }
        }
        return names;
    }

    /** Gập dấu, bỏ mọi thứ không phải chữ/số: "Đêm nhạc Trịnh · Ru Đời" và "dem nhac trinh ru doi" là một. */
    private static String comparable(String text) {
        return TextFolding.fold(text).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    private static String payloadText(List<ToolOutcome> outcomes) {
        StringBuilder sb = new StringBuilder();
        for (ToolOutcome o : outcomes) {
            if (!o.failed() && o.payload() != null) {
                sb.append(o.payload()).append('\n');
            }
        }
        return sb.toString();
    }

    private static String priorAssistantText(List<Exchange> priorTurns) {
        StringBuilder sb = new StringBuilder();
        for (Exchange e : priorTurns) {
            if (e instanceof Exchange.AssistantSaid said) {
                sb.append(said.text()).append('\n');
            }
        }
        return sb.toString();
    }

    private static Map<String, String> toolNamesByCallId(List<Exchange> thisTurn) {
        Map<String, String> names = new HashMap<>();
        for (Exchange e : thisTurn) {
            if (e instanceof Exchange.AssistantRequestedTools requested) {
                for (ToolInvocation call : requested.calls()) {
                    names.put(call.callId(), call.toolName());
                }
            }
        }
        return names;
    }

    private static boolean lookedUpEvents(List<ToolOutcome> outcomes, List<Exchange> thisTurn) {
        Map<String, String> names = toolNamesByCallId(thisTurn);
        return outcomes.stream().anyMatch(o -> isEventLookup(names.get(o.callId())));
    }

    private static boolean anyEventFound(List<ToolOutcome> outcomes, List<Exchange> thisTurn) {
        Map<String, String> names = toolNamesByCallId(thisTurn);
        return outcomes.stream()
                .anyMatch(o -> isEventLookup(names.get(o.callId()))
                        && !o.failed()
                        && o.payload() != null
                        && o.payload().contains("\"found\":true"));
    }
}
