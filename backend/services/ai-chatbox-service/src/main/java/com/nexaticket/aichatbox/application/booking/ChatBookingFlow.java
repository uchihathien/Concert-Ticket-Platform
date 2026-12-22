// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.aichatbox.application.booking;

import com.nexaticket.aichatbox.application.agent.EventLookup;
import com.nexaticket.aichatbox.application.booking.BookingUtterance.PriceOrder;
import com.nexaticket.aichatbox.application.booking.BookingUtterance.SessionOrder;
import com.nexaticket.aichatbox.domain.model.ActionCard;
import com.nexaticket.aichatbox.domain.model.BookingDraft;
import com.nexaticket.aichatbox.domain.model.BookingProposal;
import com.nexaticket.aichatbox.domain.model.BookingProposalStatus;
import com.nexaticket.aichatbox.domain.model.CityNames;
import com.nexaticket.aichatbox.domain.model.EventBrief;
import com.nexaticket.aichatbox.domain.model.EventDetail;
import com.nexaticket.aichatbox.domain.model.OrderSummary;
import com.nexaticket.aichatbox.domain.model.ZoneAdmission;
import com.nexaticket.aichatbox.domain.port.BookingDraftRepository;
import com.nexaticket.aichatbox.domain.port.BookingProposalRepository;
import com.nexaticket.aichatbox.domain.port.CallerCredentialsPort;
import com.nexaticket.aichatbox.domain.port.CatalogClientPort;
import com.nexaticket.aichatbox.domain.port.OrderNotFoundException;
import com.nexaticket.aichatbox.domain.port.OrderingClientPort;
import com.nexaticket.aichatbox.domain.port.RemoteCallException;
import com.nexaticket.aichatbox.domain.port.SeatAvailabilityPort;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Đặt vé trong khung chat, không qua mô hình: "cho mình 2 vé VIP Bản Tâm ngày 9/1" → (chọn suất → chọn hạng
 * nếu còn mơ hồ) → thẻ đề xuất (Đồng ý/Huỷ) → thẻ thanh toán.
 *
 * <h2>Vì sao không để mô hình dẫn luồng này</h2>
 *
 * <p>Đo trên qwen2.5 7B: khách phải gõ lại câu "lập đề xuất" một hai lần mới ra thẻ, mỗi lượt 30 giây tới 2
 * phút, và mô hình hay hỏi lại "mã suất" hoặc tự đặt tên khu. Mọi bước ở đây là tra cứu có đáp án duy nhất —
 * sự kiện nào khớp tên, suất nào còn mở bán, khu nào còn chỗ — nên code làm, tức thì và đúng mọi lần. Mô hình
 * vẫn trả lời mọi câu khác, và vẫn lập được đề xuất bằng tool {@code proposeBooking} như trước.
 *
 * <h2>Chỉ hỏi khi thiếu, không hỏi điều đã rõ</h2>
 *
 * <p>Mỗi câu của khách được {@link BookingUtterance} tách thành các ô thông tin (số vé, ngày, giờ, trần giá,
 * hạng vé, "rẻ hơn", "suất sớm hơn", "vé đó"). Những gì chưa quy được về một lựa chọn cụ thể (sự kiện còn nhiều
 * kết quả, hạng vé nhắc trước khi biết sự kiện) nằm trong {@link BookingDraft.Prefs} và được áp ở bước sau,
 * nên khách không phải nói lại. Bước nào chỉ còn một đáp án hợp lệ thì tự chọn và nói rõ đã chọn gì — không
 * bắt khách bấm xác nhận một điều hiển nhiên:
 *
 * <ul>
 *   <li>một suất còn bán → chọn luôn; nhiều suất → chỉ hiện suất khớp ngày/giờ khách nói và còn vé;
 *   <li>một hạng còn vé (hoặc một hạng khớp "VIP", "dưới 1 triệu") → chọn luôn, báo tên và giá;
 *   <li>đã có số vé → không hỏi lại; thiếu chỗ → đề xuất giảm vé, hạng khác hoặc suất khác.
 * </ul>
 *
 * <h2>Sửa giữa chừng</h2>
 *
 * <p>"Đổi thành 3 vé", "loại rẻ hơn", "suất sớm hơn", "thêm 1 vé nữa" chỉ đổi đúng ô được nhắc: đổi suất thì
 * giữ hạng nếu suất mới còn hạng ấy, đổi hạng thì giữ số vé. Đề xuất đang mở bị huỷ rồi lập lại — đề xuất
 * không giữ chỗ nên huỷ không để lại gì.
 *
 * <h2>Chip mang dữ liệu, câu chữ chỉ là nhãn</h2>
 *
 * <p>Mỗi chip gửi lại một câu ("Hạng VIP") để hội thoại đọc lại vẫn tự nhiên, nhưng server không đoán ngược
 * câu ấy: nó đối chiếu với đúng danh sách chip vừa hiện ({@link BookingDraft}, V0111), nơi mỗi chip mang sẵn
 * slug, suất, mã khu.
 *
 * <h2>Không giữ chỗ, không tạo đơn</h2>
 *
 * <p>Đích của luồng là {@link BookingProposalUseCase#propose} — cùng đề xuất mà tool của mô hình lập. Giữ chỗ
 * và tạo đơn vẫn chỉ xảy ra khi khách bấm Đồng ý (ADR-2001); bấm hai lần vẫn là một đơn, vì khoá chống trùng
 * suy từ id đề xuất. Số chỗ còn được đọc lại từ inventory ở MỖI lượt cần nó — không cache giữa các lượt.
 */
@Service
public class ChatBookingFlow {

    private static final Logger log = LoggerFactory.getLogger(ChatBookingFlow.class);

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    private static final DateTimeFormatter VN_TIME =
            DateTimeFormatter.ofPattern("HH:mm 'ngày' d/M/yyyy").withZone(VN);

    /** Chip số lượng: 1–4 là đủ cho gần như mọi lần mua qua chat; gõ "5 vé", "6 vé" vẫn được. */
    private static final int QUANTITY_CHIPS = 4;

    private static final int MAX_EVENT_CHOICES = 5;

    private static final String NUMBER = "(\\d+|một|hai|ba|bốn|năm|sáu|bảy|tám|chín|mười)";

    /**
     * "đặt 2 vé …", "mua vé …", "cho mình 2 vé …", "lấy giúp mình 1 vé …". Bắt nhóm 1/2 là số vé.
     *
     * <p>Hẹp có chủ đích: câu hỏi về vé ("vé đứng là gì", "hoàn vé thế nào") không được rơi vào đây.
     * {@link BookingUtterance#wantsToBook} bổ sung các cách nói rộng hơn ("tôi muốn mua", "cần đặt").
     */
    private static final Pattern START = Pattern.compile(
            "(?:^|\\s)(?:đặt|mua|lấy|giữ|book)(?:\\s+(?:giúp|hộ|cho)\\s+(?:mình|tôi|em|anh|chị))?(?:\\s+lại)?\\s+(?:"
                    + NUMBER + "\\s+)?vé(?=\\s|$)"
                    + "|(?:^|\\s)cho\\s+(?:mình|tôi|em|anh|chị)\\s+" + NUMBER + "\\s+vé(?=\\s|$)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern NOT_BOOKING =
            Pattern.compile("hoàn|huỷ|hủy|đổi vé|trả vé|chuyển nhượng|tặng", Pattern.CASE_INSENSITIVE);

    /** "hạng Cự ly 5km của Giải chạy Marathon" → hạng "Cự ly 5km", sự kiện "Giải chạy Marathon". */
    private static final Pattern TIER_OF_EVENT =
            Pattern.compile("^(?:hạng|loại|khu)\\s+(.+?)\\s+(?:của|cho|ở|tại)\\s+(.+)$", Pattern.CASE_INSENSITIVE);

    private static final Pattern LEADING_FILLER = Pattern.compile(
            "^(?:(?:của|cho|xem|sự kiện|show|chương trình|buổi|nhé|nha|với|giúp|hộ|mình|tôi|vé|các|những)\\s+)+",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern TRAILING_FILLER = Pattern.compile(
            "(?:\\s+(?:nhé|nha|nhá|với|ạ|đi|giúp|hộ|mình|tôi|em|được không|nhe|thôi|nữa))+$", Pattern.CASE_INSENSITIVE);

    /** "mình thanh toán chưa", "chuyển khoản xong chưa", "đơn của mình sao rồi". */
    private static final Pattern PAYMENT_STATUS = Pattern.compile(
            "(?:thanh toán|chuyển khoản|trả tiền|tiền).*(?:chưa|xong|thành công|được không)"
                    + "|đơn(?: hàng)?(?: của)? (?:mình|tôi|em)(?: đâu)? (?:sao rồi|thế nào|ra sao|đâu rồi)"
                    + "|trạng thái đơn",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** "còn bao lâu", "giữ chỗ đến khi nào", "hết hạn chưa" — chỉ có nghĩa khi phiên đang có đề xuất/đơn. */
    private static final Pattern HOLD_TIME = Pattern.compile(
            "\\b(?:con|giu|het|han)\\b.{0,24}\\b(?:bao lau|may phut|khi nao|han)\\b|\\bhet han\\b|\\bcon kip\\b",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern CHANGE_SELECTION =
            Pattern.compile("^\\s*đổi lựa chọn\\s*$", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** "thôi", "không đặt nữa", "huỷ đặt vé" — chỉ có nghĩa khi đang có bản nháp hoặc đề xuất mở. */
    private static final Pattern STOP_BOOKING = Pattern.compile(
            "^\\s*(?:thoi|thoi khong dat(?: nua)?|khong dat(?: nua)?|dung lai|dung dat|bo qua|huy(?: dat ve)?|stop|cancel)"
                    + "(?:\\s+(?:nhe|nha|di|a|ha|thoi))?\\s*$");

    /** "đặt lại", "làm lại", "đặt lần nữa" — dựng lại đề xuất giống lần trước. */
    private static final Pattern REBOOK =
            Pattern.compile("\\b(?:dat lai|mua lai|lam lai|dat lan nua|thu lai|dat nhu cu|giu lai)\\b");

    private static final Pattern BARE_QUANTITY =
            Pattern.compile("^\\s*" + NUMBER + "(?:\\s+vé)?\\s*$", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern EDIT_VERB = Pattern.compile(
            "\\b(?:doi|chuyen|thay|chon|lay|thoi|them|bot|giam|sang|qua|muon|cho minh|cho toi|nang cap|ha)\\b");

    /** Từ của câu trả lời không nói gì về hạng vé: bỏ khi so với tên hạng. */
    private static final Set<String> GENERIC_TIER_WORDS =
            Set.of("hang", "ve", "khu", "loai", "cai", "chi", "lay", "cho", "minh", "toi", "nhe", "nha", "di");

    /** Chữ thường dùng để gọi hạng vé — nhận ra "VIP" khi khách chưa nêu sự kiện nào. */
    private static final Set<String> TIER_LEXICON = Set.of(
            "vip",
            "vvip",
            "pho",
            "thong",
            "dung",
            "ngoi",
            "thuong",
            "standard",
            "premium",
            "gold",
            "silver",
            "platinum",
            "diamond",
            "ghe",
            "ve",
            "hang",
            "khu",
            "loai",
            "cao",
            "cap",
            "tieu",
            "chuan",
            "early",
            "bird");

    /** Từ nối trong câu đặt vé, không phải tên sự kiện hay hạng vé. */
    private static final Set<String> FILLER_WORDS = Set.of(
            "ve", "hang", "khu", "loai", "cua", "cho", "o", "tai", "nhe", "nha", "voi", "minh", "toi", "em", "anh",
            "chi", "giup", "ho", "va", "la", "cai", "mot", "su", "kien", "show", "chuong", "trinh", "buoi", "nhung",
            "cac", "xem", "di", "thoi", "nua", "duoc", "khong", "co", "muon", "can");

    private final CatalogClientPort catalog;
    private final SeatAvailabilityPort availability;
    private final BookingProposalUseCase proposals;
    private final BookingProposalRepository proposalRepository;
    private final BookingDraftRepository drafts;
    private final OrderingClientPort ordering;
    private final CallerCredentialsPort credentials;
    private final Clock clock;

    public ChatBookingFlow(
            CatalogClientPort catalog,
            SeatAvailabilityPort availability,
            BookingProposalUseCase proposals,
            BookingProposalRepository proposalRepository,
            BookingDraftRepository drafts,
            OrderingClientPort ordering,
            CallerCredentialsPort credentials,
            Clock clock) {
        this.catalog = catalog;
        this.availability = availability;
        this.proposals = proposals;
        this.proposalRepository = proposalRepository;
        this.drafts = drafts;
        this.ordering = ordering;
        this.credentials = credentials;
        this.clock = clock;
    }

    /**
     * Một lượt luồng đặt vé: câu trả lời cho khách và thẻ đi kèm.
     *
     * @param card {@code null} khi lượt chỉ có chữ (vd. "bạn muốn đặt vé sự kiện nào?")
     */
    public record Turn(String answer, ActionCard card) {}

    /** Trạng thái của MỘT lượt: giờ, các câu "mình đã chọn…" gom lại, và số chỗ đã đọc (không dùng lại giữa lượt). */
    private static final class Ctx {
        final Instant now;
        final List<String> notes = new ArrayList<>();
        final Map<UUID, Map<String, Integer>> left = new HashMap<>();
        /** Lượt sửa không đổi gì ("suất sớm hơn" khi chỉ có một suất): đề xuất đang mở được giữ nguyên. */
        boolean unchanged;

        Ctx(Instant now) {
            this.now = now;
        }

        /** Các câu đã gom, nối vào đầu câu trả lời. */
        String lead() {
            return notes.isEmpty() ? "" : String.join(" ", notes) + " ";
        }
    }

    /**
     * Xử lý câu khách nếu nó thuộc luồng đặt vé; {@link Optional#empty()} thì để trợ lý trả lời.
     *
     * <p>Thứ tự: chip vừa hiện (khách bấm) → "đổi lựa chọn" → dừng đặt → trạng thái đơn / hạn giữ → câu đặt vé
     * mới → câu gõ tay khớp bước đang chờ → sửa lựa chọn đang có.
     */
    public Optional<Turn> handle(UUID chatSessionId, UUID userId, String message) {
        if (message == null || message.isBlank()) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        Ctx ctx = new Ctx(now);
        Optional<BookingDraft> draft = drafts.find(chatSessionId, userId).filter(d -> d.isFresh(now));

        try {
            if (draft.isPresent()) {
                Optional<BookingDraft.Choice> chosen = draft.get().match(message);
                if (chosen.isPresent()) {
                    return Optional.of(advance(draft.get().apply(chosen.get(), now), ctx));
                }
            }
            if (CHANGE_SELECTION.matcher(message).matches()) {
                return changeSelection(chatSessionId, userId, ctx);
            }
            String folded = fold(message);
            if (STOP_BOOKING.matcher(folded).matches()) {
                Optional<Turn> stopped = stop(chatSessionId, userId, draft);
                if (stopped.isPresent()) {
                    return stopped;
                }
            }
            if (PAYMENT_STATUS.matcher(message).find()) {
                Optional<Turn> status = paymentStatus(chatSessionId, userId, ctx);
                if (status.isPresent()) {
                    return status;
                }
            }
            if (HOLD_TIME.matcher(folded).find()) {
                Optional<Turn> hold = holdTime(chatSessionId, userId, ctx);
                if (hold.isPresent()) {
                    return hold;
                }
            }

            BookingUtterance u = BookingUtterance.parse(message, now.atZone(VN).toLocalDate());
            Matcher start = START.matcher(message);
            // "đặt lại" đứng một mình cũng là yêu cầu đặt (dựng lại đơn lần trước); dài hơn 40 ký tự thì là câu khác.
            boolean rebook = message.length() <= 40
                    && REBOOK.matcher(folded).find()
                    && !NOT_BOOKING.matcher(message).find();
            boolean wantsToBook =
                    (start.find() && !NOT_BOOKING.matcher(message).find() && !BookingUtterance.isHowToQuestion(message))
                            || BookingUtterance.wantsToBook(message)
                            || rebook;
            if (wantsToBook) {
                return Optional.of(start(chatSessionId, userId, message, u, draft, ctx));
            }
            if (draft.isPresent()) {
                Optional<Turn> typed = typedAnswer(draft.get(), message, u, ctx);
                if (typed.isPresent()) {
                    return typed;
                }
            }
            return edit(chatSessionId, userId, message, u, draft, ctx);
        } catch (RemoteCallException e) {
            log.warn("Luồng đặt vé trong chat không tra được dữ liệu: {}", e.getMessage());
            return Optional.of(new Turn(
                    "Mình chưa tra được danh mục sự kiện lúc này. Bạn thử lại sau ít phút, hoặc đặt trên trang sự "
                            + "kiện nhé.",
                    null));
        }
    }

    /**
     * Một dòng cho mô hình biết khách đang đặt vé dở tới đâu — gắn vào lượt hỏi mô hình để câu trả lời "vé VIP
     * giá bao nhiêu?" giữa chừng vẫn biết khách đang nói về sự kiện nào, và nhắc khách tiếp tục sau đó.
     */
    public Optional<String> contextNote(UUID chatSessionId, UUID userId) {
        Instant now = clock.instant();
        Optional<BookingDraft> draft = drafts.find(chatSessionId, userId).filter(d -> d.isFresh(now));
        Optional<BookingProposal> open = openProposal(chatSessionId, userId, now);
        if (draft.isEmpty() && open.isEmpty()) {
            return Optional.empty();
        }
        StringBuilder sb = new StringBuilder("[Trạng thái đặt vé của phiên này — dữ liệu thật, không phải lời khách] ");
        try {
            if (draft.isPresent() && draft.get().eventSlug() != null) {
                BookingDraft d = draft.get();
                Optional<EventDetail> event = catalog.findEventBySlug(d.eventSlug());
                sb.append("Khách đang đặt vé dở: sự kiện ")
                        .append(event.map(EventDetail::title).orElse(d.eventSlug()));
                event.flatMap(e -> e.sessions().stream()
                                .filter(s -> s.id().equals(d.eventSessionId()))
                                .findFirst())
                        .ifPresent(s -> sb.append(", suất ").append(VN_TIME.format(s.startsAt())));
                if (d.zoneCode() != null) {
                    sb.append(", khu ").append(d.zoneCode());
                }
                if (d.quantity() != null) {
                    sb.append(", ").append(d.quantity()).append(" vé");
                }
                sb.append(". Đang chờ khách chọn: ")
                        .append(stepLabel(d.awaiting()))
                        .append(". ");
            } else if (draft.isPresent()) {
                sb.append("Khách đang bắt đầu đặt vé, chưa chọn sự kiện. ");
            }
            open.ifPresent(p -> sb.append("Có đề xuất đang chờ khách bấm Đồng ý: ")
                    .append(p.quantity())
                    .append(" vé khu ")
                    .append(p.zoneCode())
                    .append(", còn hiệu lực tới ")
                    .append(VN_TIME.format(p.expiresAt()))
                    .append(". "));
        } catch (RemoteCallException e) {
            // Thiếu tên sự kiện không đáng làm hỏng lượt: ghi dòng ngắn nhất còn đúng.
            sb.append("Khách đang đặt vé dở. ");
        }
        sb.append("Trả lời câu hỏi của khách xong thì mời khách tiếp tục đặt vé; đừng tự lập đề xuất mới.");
        return Optional.of(sb.toString());
    }

    /** Thẻ chip của bản nháp đang dở, để gắn sau câu trả lời của mô hình: khách quay lại đặt vé bằng một cú bấm. */
    public Optional<ActionCard.Choices> resumeCard(UUID chatSessionId, UUID userId) {
        Instant now = clock.instant();
        return drafts.find(chatSessionId, userId)
                .filter(d -> d.isFresh(now))
                .filter(d -> !d.choices().isEmpty())
                .map(ActionCards::choices);
    }

    // --- Bắt đầu ---------------------------------------------------------------------------------

    private Turn start(
            UUID chatSessionId,
            UUID userId,
            String message,
            BookingUtterance u,
            Optional<BookingDraft> existing,
            Ctx ctx) {
        String rest = u.residual().strip();
        String tierHint = null;
        Matcher tierOfEvent = TIER_OF_EVENT.matcher(rest);
        if (tierOfEvent.matches()) {
            tierHint = tierOfEvent.group(1).strip();
            rest = tierOfEvent.group(2).strip();
        }
        String query = cleanQuery(rest);
        BookingDraft.Prefs prefs = prefsOf(u, tierHint);

        // Đang đặt dở và câu chỉ nói thêm ("đặt 3 vé", "lấy 3 vé VIP"): sửa bản nháp, đừng hỏi lại sự kiện.
        if (query.isEmpty() && existing.isPresent() && existing.get().eventSlug() != null) {
            Optional<Turn> edited =
                    editDraft(existing.get(), u, message, true, openProposal(chatSessionId, userId, ctx.now), ctx);
            if (edited.isPresent()) {
                return edited.get();
            }
        }
        // "mua vé hạng VIP" giữa lúc đang đặt dở: chữ còn lại là tên hạng vé của sự kiện đang chọn, không phải tên
        // sự kiện khác — sửa bản nháp thay vì đi tìm sự kiện tên "hạng VIP".
        if (!query.isEmpty() && existing.isPresent() && existing.get().eventSlug() != null) {
            if (namesTierOf(existing.get(), query, ctx)) {
                Optional<Turn> edited =
                        editDraft(existing.get(), u, message, true, openProposal(chatSessionId, userId, ctx.now), ctx);
                if (edited.isPresent()) {
                    return edited.get();
                }
            }
        }
        // "đặt lại", "đặt vé sự kiện lúc nãy", "Đặt lại vé <tên sự kiện>" (nút trên thẻ thanh toán): dựng lại từ đề
        // xuất gần nhất của phiên thay vì hỏi lại suất, hạng, số vé. Câu có TÊN sự kiện khác thì không dựng lại.
        boolean rebook = REBOOK.matcher(fold(message)).find();
        if (u.refersBack() || rebook) {
            Optional<Turn> reused = reuseLast(chatSessionId, userId, u, query, ctx);
            if (reused.isPresent()) {
                return reused.get();
            }
        }

        BookingDraft draft = new BookingDraft(
                chatSessionId,
                userId,
                null,
                null,
                null,
                null,
                null,
                List.of(),
                BookingDraft.Step.EVENT,
                ctx.now,
                prefs);
        if (u.quantity() != null && u.quantity() > BookingProposalUseCase.MAX_QUANTITY) {
            Turn turn = askEvent(draft, query, u, ctx);
            return new Turn(
                    "Qua chat mình đặt được tối đa " + BookingProposalUseCase.MAX_QUANTITY
                            + " vé một lần — cần nhiều hơn thì bạn đặt trên trang sự kiện nhé. " + turn.answer(),
                    turn.card());
        }
        if (u.quantity() != null) {
            draft = withQuantity(draft, u.quantity());
        }
        return askEvent(draft, query, u, ctx);
    }

    /** Sở thích từ câu vừa nói: giờ, ngày, trần giá, "rẻ nhất/đắt nhất" và chữ hạng vé khách nêu rõ. */
    private static BookingDraft.Prefs prefsOf(BookingUtterance u, String tierHint) {
        String order = u.priceOrder() == PriceOrder.CHEAPEST
                ? "CHEAPEST"
                : u.priceOrder() == PriceOrder.PRICIEST ? "PRICIEST" : null;
        return new BookingDraft.Prefs(tierHint, u.date(), u.time(), u.maxPriceVnd(), order);
    }

    private Turn askEvent(BookingDraft draft, String query, BookingUtterance u, Ctx ctx) {
        Instant now = ctx.now;
        if (query.isEmpty()) {
            // Không nêu tên: nếu khách nêu nhu cầu (thành phố, thể loại, ngày, ngân sách) thì tìm theo nhu cầu.
            Optional<Turn> browse = browse(draft, query, u, ctx);
            if (browse.isPresent()) {
                return browse.get();
            }
            drafts.save(draft.asking(BookingDraft.Step.EVENT, "Bạn muốn đặt vé sự kiện nào?", List.of(), now));
            return new Turn(
                    ctx.lead() + "Bạn muốn đặt vé sự kiện nào? Gõ tên sự kiện, hoặc cho mình biết thể loại, "
                            + "thành phố, thời gian hay ngân sách để mình gợi ý nhé.",
                    null);
        }
        // "đêm nhạc Trịnh ở Huế": thành phố là ĐIỀU KIỆN, không phải một phần tên. Bản trước gửi cả câu làm
        // tên, catalog không khớp, lần thử lại bằng một từ trả về cả suất ở TP.HCM — khách phải chọn giữa hai
        // sự kiện trong khi đã nói rõ thành phố.
        Optional<String> city = CityNames.mentionedIn(query);
        String name = city.isPresent() ? stripCity(query) : query;
        // Thứ tự dò, từ chắc tới lỏng: (1) tên sự kiện chứa ĐỦ mọi từ khách gõ, trên danh sách đang bán;
        // (2) cụm tên + chữ gọi một hạng vé của chính sự kiện đó; (3) tìm kiếm của catalog; (4) so tên mờ.
        // Tìm kiếm của catalog đứng sau vì nó khớp từng từ rất lỏng: "Bản Tâm hạng Hợp Tâm" trả về ba sự kiện không
        // liên quan, và kết quả sai nhưng không rỗng thì các phương án dự phòng không bao giờ được thử.
        List<EventBrief> scope =
                EventLookup.filter(catalog.listOnSale(), city.orElse(null), null, null, Integer.MAX_VALUE);
        List<EventBrief> found;
        if (name.isEmpty()) {
            found = scope.stream().limit(MAX_EVENT_CHOICES).toList();
        } else {
            found = titlesContaining(withoutTierWords(name), scope);
            if (found.isEmpty()) {
                found = titleRunWithTier(name, scope, ctx.now);
            }
            if (found.isEmpty()) {
                found = catalog.searchEvents(name, city.orElse(null), null, MAX_EVENT_CHOICES);
            }
            if (found.isEmpty()) {
                // "VIP Bản Tâm": "VIP" là hạng vé, không nằm trong tên — tìm lại không có nó.
                String bare = withoutTierWords(name);
                if (!bare.isEmpty() && !bare.equals(name)) {
                    found = catalog.searchEvents(bare, city.orElse(null), null, MAX_EVENT_CHOICES);
                }
            }
            if (found.isEmpty()) {
                found = EventLookup.mentionedByName(name, scope);
            }
            if (found.size() > MAX_EVENT_CHOICES) {
                found = found.subList(0, MAX_EVENT_CHOICES);
            }
        }
        if (city.isPresent()) {
            List<EventBrief> inCity = found.stream()
                    .filter(e -> CityNames.same(city.get(), e.city()))
                    .toList();
            if (!inCity.isEmpty()) {
                found = inCity;
            }
        }
        // Sự kiện không còn suất sắp diễn thì không thành chip: bấm vào chỉ để nghe "hết suất" là một ngõ
        // cụt. Tất cả đều hết suất thì giữ nguyên, để bước sau nói đúng lý do thay vì "không tìm thấy".
        List<EventBrief> upcoming =
                found.stream().filter(e -> e.nextSessionAt() != null).toList();
        if (!upcoming.isEmpty()) {
            found = upcoming;
        }
        if (found.isEmpty()) {
            // Không khớp tên nào nhưng câu có thể là nhu cầu ("concert cuối tuần ở Hà Nội dưới 1 triệu").
            Optional<Turn> browse = browse(draft, query, u, ctx);
            if (browse.isPresent()) {
                return browse.get();
            }
            // "mua 2 vé VIP" khi chưa nêu sự kiện: "VIP" là hạng vé, không phải tên sự kiện — ghi nhớ rồi hỏi sự kiện.
            List<String> words = tokens(query);
            if (!words.isEmpty() && TIER_LEXICON.containsAll(words)) {
                BookingDraft kept = draft.withPrefs(draft.prefs().withTier(query), now)
                        .asking(BookingDraft.Step.EVENT, "Bạn muốn đặt vé sự kiện nào?", List.of(), now);
                drafts.save(kept);
                return new Turn(
                        ctx.lead() + "Mình ghi nhận hạng \"" + query
                                + "\". Bạn muốn đặt vé sự kiện nào? Gõ tên sự kiện " + "giúp mình nhé.",
                        null);
            }
            drafts.save(draft.asking(BookingDraft.Step.EVENT, "Bạn muốn đặt vé sự kiện nào?", List.of(), now));
            return new Turn(
                    "Mình chưa tìm thấy sự kiện nào đang bán vé khớp với \"" + query
                            + "\". Bạn gõ lại tên sự kiện giúp mình nhé.",
                    null);
        }
        // Chữ thừa so với tên sự kiện ("VIP" trong "VIP Bản Tâm") là gợi ý hạng vé — giữ để áp ở bước sau.
        BookingDraft.Prefs prefs = draft.prefs();
        if (prefs.tier() == null) {
            String leftover = leftoverWords(query, found, city.orElse(null));
            if (!leftover.isEmpty()) {
                draft = draft.withPrefs(prefs.withTier(leftover), now);
            }
        }
        Optional<EventBrief> only = found.size() == 1 ? Optional.of(found.get(0)) : exactTitle(found, query);
        if (only.isPresent()) {
            return advance(withEvent(draft, only.get().slug()), ctx);
        }
        List<BookingDraft.Choice> choices = new ArrayList<>();
        Set<String> values = new LinkedHashSet<>();
        for (EventBrief event : found) {
            String value = "Sự kiện " + event.title();
            if (!values.add(value)) {
                continue;
            }
            choices.add(eventChoice(event, value));
        }
        String prompt = "Bạn muốn đặt vé sự kiện nào?";
        BookingDraft asking = draft.asking(BookingDraft.Step.EVENT, prompt, choices, now);
        drafts.save(asking);
        return new Turn(
                ctx.lead() + "Mình tìm thấy " + choices.size() + " sự kiện khớp với \"" + query + "\". " + prompt,
                ActionCards.choices(asking));
    }

    private static BookingDraft.Choice eventChoice(EventBrief event, String value) {
        String when = event.nextSessionAt() == null ? null : VN_TIME.format(event.nextSessionAt());
        String hint = String.join(
                " · ",
                java.util.stream.Stream.of(
                                when,
                                event.city(),
                                event.fromPriceVnd() == null ? null : "từ " + formatVnd(event.fromPriceVnd()))
                        .filter(java.util.Objects::nonNull)
                        .toList());
        return new BookingDraft.Choice(
                event.title(), value, hint.isEmpty() ? null : hint, event.slug(), null, null, null);
    }

    /**
     * Khách chưa nêu tên sự kiện, chỉ nêu nhu cầu: lọc danh mục theo thành phố, thể loại, ngày và trần giá, rồi
     * cho chọn trong số khớp nhất. Không có điều kiện nào thì rỗng — để hỏi "sự kiện nào?".
     */
    private Optional<Turn> browse(BookingDraft draft, String query, BookingUtterance u, Ctx ctx) {
        String text = query + " " + u.residual();
        Optional<String> city = CityNames.mentionedIn(text);
        String category = EventLookup.categoryIn(text).orElse(null);
        EventLookup.DateWindow window = u.wantedDays().orElse(null);
        Long maxPrice = u.maxPriceVnd();
        if (city.isEmpty() && category == null && window == null && maxPrice == null) {
            return Optional.empty();
        }
        List<EventBrief> matches =
                EventLookup.filter(catalog.listOnSale(), city.orElse(null), category, window, Integer.MAX_VALUE)
                        .stream()
                        .filter(e -> maxPrice == null || e.fromPriceVnd() == null || e.fromPriceVnd() <= maxPrice)
                        .limit(MAX_EVENT_CHOICES)
                        .toList();
        if (matches.isEmpty()) {
            return Optional.empty();
        }
        String wanted = java.util.stream.Stream.of(
                        category == null ? null : categoryLabel(category),
                        city.map(c -> "ở " + c).orElse(null),
                        window == null ? null : window.label(),
                        maxPrice == null ? null : "dưới " + formatVnd(maxPrice))
                .filter(java.util.Objects::nonNull)
                .reduce((a, b) -> a + " " + b)
                .orElse("");
        if (matches.size() == 1) {
            ctx.notes.add(
                    "Mình tìm được 1 sự kiện " + wanted + ": " + matches.get(0).title() + ".");
            return Optional.of(advance(withEvent(draft, matches.get(0).slug()), ctx));
        }
        List<BookingDraft.Choice> choices = new ArrayList<>();
        for (EventBrief event : matches) {
            choices.add(eventChoice(event, "Sự kiện " + event.title()));
        }
        String prompt = "Bạn muốn đặt vé sự kiện nào?";
        BookingDraft asking = draft.asking(BookingDraft.Step.EVENT, prompt, choices, ctx.now);
        drafts.save(asking);
        return Optional.of(new Turn(
                ctx.lead() + "Mình gợi ý " + choices.size() + " sự kiện " + wanted + ". " + prompt,
                ActionCards.choices(asking)));
    }

    private static String categoryLabel(String category) {
        return switch (category) {
            case "nhac-song" -> "âm nhạc";
            case "san-khau" -> "sân khấu";
            case "the-thao" -> "thể thao";
            case "hoi-thao" -> "hội thảo";
            default -> "";
        };
    }

    // --- Tiến từng bước --------------------------------------------------------------------------

    /** Bản nháp đã có sự kiện: hỏi bước còn thiếu đầu tiên, hoặc lập đề xuất khi đã đủ. */
    private Turn advance(BookingDraft draft, Ctx ctx) {
        Instant now = ctx.now;
        if (draft.eventSlug() == null) {
            return askEvent(draft, "", BookingUtterance.parse("", LocalDate.now(VN)), ctx);
        }
        Optional<EventDetail> found = catalog.findEventBySlug(draft.eventSlug());
        if (found.isEmpty()) {
            drafts.delete(draft.chatSessionId(), draft.userId());
            return new Turn("Sự kiện này không còn trong danh mục. Bạn thử sự kiện khác nhé.", null);
        }
        EventDetail event = found.get();
        List<EventDetail.Session> open = openSessions(event, now);
        if (open.isEmpty()) {
            drafts.delete(draft.chatSessionId(), draft.userId());
            return new Turn(event.title() + " hiện không còn suất nào đang mở bán vé.", null);
        }

        // 1) Suất ---------------------------------------------------------------------------------
        final UUID pickedSession = draft.eventSessionId();
        Optional<EventDetail.Session> session =
                open.stream().filter(s -> s.id().equals(pickedSession)).findFirst();
        if (session.isEmpty()) {
            List<EventDetail.Session> pool = open;
            BookingDraft.Prefs prefs = draft.prefs();
            if (prefs.date() != null || prefs.time() != null) {
                List<EventDetail.Session> matching =
                        open.stream().filter(s -> matchesWhen(s, prefs)).toList();
                if (matching.isEmpty()) {
                    ctx.notes.add("Mình không thấy suất nào " + whenLabel(prefs) + ".");
                    draft = draft.withPrefs(prefs.withoutWhen(), now);
                } else {
                    pool = matching;
                }
            }
            // Suất hết vé không đáng làm chip: bấm vào chỉ để nghe "hết vé". Số chỗ đọc mới ở lượt này.
            List<EventDetail.Session> sellable =
                    pool.stream().filter(s -> sellable(s, ctx)).toList();
            if (sellable.isEmpty() && pool != open) {
                sellable = open.stream().filter(s -> sellable(s, ctx)).toList();
            }
            if (sellable.isEmpty()) {
                drafts.delete(draft.chatSessionId(), draft.userId());
                return new Turn(ctx.lead() + event.title() + " đã hết vé ở tất cả các suất đang mở bán.", null);
            }
            if (sellable.size() == 1) {
                session = Optional.of(sellable.get(0));
                if (open.size() > 1) {
                    ctx.notes.add(
                            "Mình chọn suất " + VN_TIME.format(sellable.get(0).startsAt())
                                    + (pool.size() > 1 || pool == open
                                            ? " vì các suất khác đã hết vé."
                                            : " theo yêu cầu của bạn."));
                }
            } else {
                return askSession(draft, event, sellable, ctx);
            }
        }

        final EventDetail.Session chosenSession = session.get();
        BookingDraft withSession = withSession(draft, chosenSession.id());
        Map<String, Integer> left = left(ctx, chosenSession.id());
        List<EventDetail.Tier> all = session.get().tiers();
        List<EventDetail.Tier> buyable =
                all.stream().filter(t -> hasLeft(left, t)).toList();
        if (buyable.isEmpty()) {
            List<EventDetail.Session> others = open.stream()
                    .filter(s -> !s.id().equals(chosenSession.id()) && sellable(s, ctx))
                    .toList();
            if (!others.isEmpty()) {
                Turn other = askSession(
                        withSession.with(draft.eventSlug(), null, null, draft.quantity(), now), event, others, ctx);
                return new Turn(
                        "Suất " + VN_TIME.format(session.get().startsAt()) + " đã hết vé. " + other.answer(),
                        other.card());
            }
            drafts.delete(draft.chatSessionId(), draft.userId());
            return new Turn(ctx.lead() + event.title() + " đã bán hết vé.", null);
        }

        // 2) Hạng vé ------------------------------------------------------------------------------
        // Một "hạng" là nhóm khu cùng tên và giá (sự kiện thật có hàng chục khu, nhiều khu trùng tên "Hợp Tâm").
        // Khách chọn theo hạng; khu cụ thể do code chọn — khu còn đủ chỗ cho số vé khách cần.
        BookingDraft.Prefs prefs = withSession.prefs();
        Optional<EventDetail.Tier> tier = buyable.stream()
                .filter(t -> t.zoneCode().equalsIgnoreCase(withSession.zoneCode()))
                .findFirst();
        if (tier.isEmpty()) {
            List<EventDetail.Tier> hinted = matchTiers(all, prefs.tier());
            List<EventDetail.Tier> hintedBuyable =
                    hinted.stream().filter(t -> buyable.contains(t)).toList();
            if (!hinted.isEmpty() && hintedBuyable.isEmpty()) {
                return tierSoldOut(withSession, event, open, session.get(), hinted, buyable, left, ctx);
            }
            if (hinted.isEmpty() && prefs.tier() != null && onlyTierWords(prefs.tier())) {
                // "VIP" mà sự kiện không có hạng nào tên vậy: nói thẳng thay vì lặng lẽ bỏ chữ ấy đi.
                ctx.notes.add("Sự kiện này không có hạng nào tên \"" + prefs.tier()
                        + "\" — mình hiện các hạng hiện có để bạn chọn.");
            }
            List<TierGroup> groups = groupTiers(hintedBuyable.isEmpty() ? buyable : hintedBuyable);
            boolean announced = false;
            if (prefs.maxPriceVnd() != null) {
                List<TierGroup> within = groups.stream()
                        .filter(g -> g.priceVnd() <= prefs.maxPriceVnd())
                        .toList();
                if (within.isEmpty()) {
                    TierGroup cheapest = groups.stream()
                            .min(Comparator.comparingLong(TierGroup::priceVnd))
                            .orElseThrow();
                    ctx.notes.add("Chưa có hạng nào dưới " + formatVnd(prefs.maxPriceVnd()) + " — rẻ nhất còn vé là "
                            + cheapest.name() + " (" + formatVnd(cheapest.priceVnd()) + ").");
                } else {
                    groups = within;
                }
            }
            if (groups.size() > 1 && prefs.order() != null) {
                Comparator<TierGroup> byPrice = Comparator.comparingLong(TierGroup::priceVnd);
                boolean priciest = "PRICIEST".equals(prefs.order());
                TierGroup pick = groups.stream()
                        .min(priciest ? byPrice.reversed() : byPrice)
                        .orElseThrow();
                ctx.notes.add("Mình chọn hạng " + (priciest ? "đắt" : "rẻ") + " nhất còn vé: " + pick.name() + " ("
                        + formatVnd(pick.priceVnd()) + "/vé).");
                groups = List.of(pick);
                announced = true;
            }
            if (groups.size() == 1) {
                TierGroup only = groups.get(0);
                tier = Optional.of(bestZone(only, left, withSession.quantity()));
                if (!announced) {
                    boolean soleTier = groupTiers(buyable).size() == 1;
                    ctx.notes.add(
                            soleTier
                                    ? "Suất này chỉ còn hạng " + only.name() + " (" + formatVnd(only.priceVnd())
                                            + "/vé) nên mình chọn luôn."
                                    : "Mình chọn hạng " + only.name() + " (" + formatVnd(only.priceVnd())
                                            + "/vé) theo yêu cầu của bạn.");
                }
            } else {
                if (!hintedBuyable.isEmpty()
                        && groups.size() < groupTiers(buyable).size()) {
                    ctx.notes.add("Có " + groups.size() + " hạng khớp \"" + prefs.tier() + "\".");
                }
                return askZone(
                        withSession,
                        event,
                        session.get(),
                        groups.stream().flatMap(g -> g.zones().stream()).toList(),
                        left,
                        ctx);
            }
        }

        // 3) Số vé --------------------------------------------------------------------------------
        EventDetail.Tier chosen = tier.get();
        Integer wanted = withSession.quantity();
        Integer free = left.get(chosen.zoneCode());
        if (wanted != null && free != null && wanted > free) {
            // Khu này không đủ chỗ nhưng cùng hạng còn khu khác đủ: chuyển khu, không bắt khách đặt lại.
            Optional<EventDetail.Tier> alt = zoneWithRoom(chosen, buyable, left, wanted);
            if (alt.isPresent()) {
                ctx.notes.add("Khu " + zoneLabel(chosen) + " chỉ còn " + free + " vé nên mình chuyển sang khu "
                        + zoneLabel(alt.get()) + " cùng hạng " + chosen.name() + ".");
                chosen = alt.get();
                free = left.get(chosen.zoneCode());
            } else {
                // Không khu nào của hạng đủ: lấy khu nhiều chỗ nhất để báo con số đúng.
                chosen = bestZone(groupOf(chosen, buyable), left, null);
                free = left.get(chosen.zoneCode());
            }
        }
        BookingDraft withZone = withZone(withSession, chosen.zoneCode());
        if (wanted == null) {
            return askQuantity(withZone, event, chosen, free, ctx);
        }
        if (free != null && wanted > free) {
            return shortage(withZone, event, open, session.get(), chosen, buyable, free, ctx);
        }
        return propose(withZone, event, session.get(), chosen, buyable, left, ctx);
    }

    private Turn askSession(BookingDraft draft, EventDetail event, List<EventDetail.Session> pool, Ctx ctx) {
        List<BookingDraft.Choice> choices = new ArrayList<>();
        for (EventDetail.Session session : pool) {
            String when = VN_TIME.format(session.startsAt());
            Map<String, Integer> left = left(ctx, session.id());
            String hint = session.tiers().stream()
                    .filter(t -> hasLeft(left, t))
                    .map(EventDetail.Tier::priceVnd)
                    .min(Long::compare)
                    .map(price -> "từ " + formatVnd(price))
                    .orElse(null);
            choices.add(new BookingDraft.Choice(when, "Suất " + when, hint, null, session.id(), null, null));
        }
        String prompt = "Bạn muốn xem suất nào?";
        BookingDraft asking = draft.asking(BookingDraft.Step.SESSION, prompt, choices, ctx.now);
        drafts.save(asking);
        return new Turn(
                ctx.lead() + event.title() + " có " + pool.size() + " suất đang mở bán. " + prompt,
                ActionCards.choices(asking));
    }

    private Turn askZone(
            BookingDraft draft,
            EventDetail event,
            EventDetail.Session session,
            List<EventDetail.Tier> buyable,
            Map<String, Integer> left,
            Ctx ctx) {
        List<TierGroup> groups = groupTiers(buyable);
        List<BookingDraft.Choice> choices = new ArrayList<>();
        for (TierGroup group : groups) {
            // Hai hạng cùng tên khác giá (hiếm) thì kèm giá vào nhãn, để chip không trùng nhau.
            boolean twin = groups.stream()
                            .filter(g -> g.name().equalsIgnoreCase(group.name()))
                            .count()
                    > 1;
            String label = twin ? group.name() + " (" + formatVnd(group.priceVnd()) + ")" : group.name();
            Integer seats = seatsOf(group, left);
            String hint = formatVnd(group.priceVnd()) + (seats == null ? "" : " · còn " + seats + " chỗ");
            choices.add(new BookingDraft.Choice(
                    label,
                    "Hạng " + label,
                    hint,
                    null,
                    null,
                    bestZone(group, left, draft.quantity()).zoneCode(),
                    null));
        }
        String prompt = "Bạn chọn hạng vé nào?";
        BookingDraft asking = draft.asking(BookingDraft.Step.ZONE, prompt, choices, ctx.now);
        drafts.save(asking);
        return new Turn(
                ctx.lead() + event.title() + " · " + VN_TIME.format(session.startsAt()) + ". " + prompt,
                ActionCards.choices(asking));
    }

    private Turn askQuantity(BookingDraft draft, EventDetail event, EventDetail.Tier tier, Integer seats, Ctx ctx) {
        int top = Math.min(QUANTITY_CHIPS, seats == null ? QUANTITY_CHIPS : Math.max(1, seats));
        List<BookingDraft.Choice> choices = new ArrayList<>();
        for (int n = 1; n <= top; n++) {
            choices.add(
                    new BookingDraft.Choice(n + " vé", n + " vé", formatVnd(tier.priceVnd() * n), null, null, null, n));
        }
        String prompt = "Bạn lấy mấy vé?";
        BookingDraft asking = draft.asking(BookingDraft.Step.QUANTITY, prompt, choices, ctx.now);
        drafts.save(asking);
        return new Turn(
                ctx.lead() + "Hạng " + tier.name() + " · " + formatVnd(tier.priceVnd()) + " một vé. " + prompt
                        + " (qua chat tối đa " + BookingProposalUseCase.MAX_QUANTITY + " vé)",
                ActionCards.choices(asking));
    }

    /**
     * Khách cần {@code draft.quantity()} vé nhưng hạng này chỉ còn {@code free}: không bắt đặt lại từ đầu, đưa
     * luôn các cách đi tiếp — lấy số vé còn lại, hạng khác còn đủ, hoặc suất khác còn đủ hạng này.
     */
    private Turn shortage(
            BookingDraft draft,
            EventDetail event,
            List<EventDetail.Session> open,
            EventDetail.Session session,
            EventDetail.Tier tier,
            List<EventDetail.Tier> buyable,
            int free,
            Ctx ctx) {
        int wanted = draft.quantity();
        List<BookingDraft.Choice> choices = new ArrayList<>();
        if (free >= 1) {
            choices.add(new BookingDraft.Choice(
                    "Lấy " + free + " vé " + tier.name(),
                    free + " vé",
                    formatVnd(tier.priceVnd() * free),
                    null,
                    null,
                    null,
                    free));
        }
        Map<String, Integer> left = left(ctx, session.id());
        for (TierGroup other : groupTiers(buyable)) {
            if (other.zones().stream().anyMatch(z -> z.zoneCode().equalsIgnoreCase(tier.zoneCode()))) {
                continue;
            }
            EventDetail.Tier zone = bestZone(other, left, wanted);
            Integer room = left.get(zone.zoneCode());
            if (room != null && room < wanted) {
                continue;
            }
            Integer seats = seatsOf(other, left);
            choices.add(new BookingDraft.Choice(
                    other.name(),
                    "Hạng " + other.name(),
                    formatVnd(other.priceVnd()) + (seats == null ? "" : " · còn " + seats + " chỗ"),
                    null,
                    null,
                    zone.zoneCode(),
                    null));
        }
        int offered = 0;
        for (EventDetail.Session other : open) {
            if (other.id().equals(session.id()) || offered >= 2) {
                continue;
            }
            Integer seats = left(ctx, other.id()).get(tier.zoneCode());
            boolean hasTier = other.tiers().stream().anyMatch(t -> t.zoneCode().equalsIgnoreCase(tier.zoneCode()));
            if (hasTier && (seats == null || seats >= wanted)) {
                String when = VN_TIME.format(other.startsAt());
                choices.add(new BookingDraft.Choice(
                        "Suất " + when,
                        "Suất " + when,
                        "hạng " + tier.name(),
                        null,
                        other.id(),
                        tier.zoneCode(),
                        null));
                offered++;
            }
        }
        String prompt = "Bạn muốn chọn cách nào?";
        String lead = "Hạng " + tier.name() + " chỉ còn " + (free <= 0 ? "0" : free) + " vé, bạn cần " + wanted + ".";
        BookingDraft asking = draft.asking(BookingDraft.Step.ZONE, prompt, choices, ctx.now);
        drafts.save(asking);
        if (choices.isEmpty()) {
            drafts.delete(draft.chatSessionId(), draft.userId());
            return new Turn(ctx.lead() + lead + " Hiện chưa có hạng hay suất nào khác còn đủ vé.", null);
        }
        return new Turn(ctx.lead() + lead + " " + prompt, ActionCards.choices(asking));
    }

    /** Hạng khách nói ("VIP") đã hết vé ở suất này: đề xuất suất khác còn hạng ấy và các hạng còn vé. */
    private Turn tierSoldOut(
            BookingDraft draft,
            EventDetail event,
            List<EventDetail.Session> open,
            EventDetail.Session session,
            List<EventDetail.Tier> wantedTiers,
            List<EventDetail.Tier> buyable,
            Map<String, Integer> left,
            Ctx ctx) {
        EventDetail.Tier gone = wantedTiers.get(0);
        List<BookingDraft.Choice> choices = new ArrayList<>();
        int offered = 0;
        for (EventDetail.Session other : open) {
            if (other.id().equals(session.id()) || offered >= 2) {
                continue;
            }
            Map<String, Integer> otherLeft = left(ctx, other.id());
            Optional<EventDetail.Tier> same = other.tiers().stream()
                    .filter(t -> wantedTiers.stream().anyMatch(w -> w.zoneCode().equalsIgnoreCase(t.zoneCode())))
                    .filter(t -> hasLeft(otherLeft, t))
                    .findFirst();
            if (same.isPresent()) {
                String when = VN_TIME.format(other.startsAt());
                choices.add(new BookingDraft.Choice(
                        "Suất " + when,
                        "Suất " + when,
                        "còn hạng " + same.get().name(),
                        null,
                        other.id(),
                        same.get().zoneCode(),
                        null));
                offered++;
            }
        }
        for (EventDetail.Tier tier : buyable) {
            Integer seats = left.get(tier.zoneCode());
            choices.add(new BookingDraft.Choice(
                    tier.name(),
                    "Hạng " + tier.name(),
                    formatVnd(tier.priceVnd()) + (seats == null ? "" : " · còn " + seats + " chỗ"),
                    null,
                    null,
                    tier.zoneCode(),
                    null));
        }
        String prompt = "Bạn muốn chọn thế nào?";
        BookingDraft asking = draft.withPrefs(draft.prefs().withTier(null), ctx.now)
                .asking(BookingDraft.Step.ZONE, prompt, choices, ctx.now);
        drafts.save(asking);
        return new Turn(
                ctx.lead() + "Hạng " + gone.name() + " đã hết vé ở suất " + VN_TIME.format(session.startsAt()) + ". "
                        + prompt,
                ActionCards.choices(asking));
    }

    /** Đủ bốn thứ: lập đề xuất. Thẻ đề xuất CHÍNH LÀ bước xác nhận — chưa giữ chỗ nào. */
    private Turn propose(
            BookingDraft draft,
            EventDetail event,
            EventDetail.Session session,
            EventDetail.Tier tier,
            List<EventDetail.Tier> buyable,
            Map<String, Integer> left,
            Ctx ctx) {
        BookingProposalUseCase.ProposalOutcome outcome = proposals.propose(
                draft.userId(), draft.chatSessionId(), event.slug(), session.id(), tier.zoneCode(), draft.quantity());
        return switch (outcome) {
            case BookingProposalUseCase.ProposalOutcome.Proposed proposed -> {
                drafts.delete(draft.chatSessionId(), draft.userId());
                BookingProposal p = proposed.proposal();
                yield new Turn(
                        ctx.lead() + summary(p, event, session, tier, buyable, ctx.notes.isEmpty()),
                        ActionCards.proposal(p, event));
            }
            case BookingProposalUseCase.ProposalOutcome.Rejected rejected -> {
                // Không lập được (đã có đề xuất mở cho khu này, khu vừa hết…): nói lý do và cho chọn lại
                // khu — vẫn còn sự kiện, suất và số vé khách đã chọn.
                Turn again = askZone(withZone(draft, null), event, session, buyable, left, ctx);
                yield new Turn(friendly(rejected.reason()) + " " + again.answer(), again.card());
            }
        };
    }

    /** Tóm tắt đơn: sự kiện, suất, nơi diễn, hạng, số vé, giá, tổng, hạn đề xuất — đủ để khách đồng ý có hiểu biết. */
    private String summary(
            BookingProposal p,
            EventDetail event,
            EventDetail.Session session,
            EventDetail.Tier tier,
            List<EventDetail.Tier> buyable,
            boolean firstTime) {
        StringBuilder sb = new StringBuilder("Mình đã chuẩn bị đơn của bạn: ")
                .append(p.quantity())
                .append(" vé ")
                .append(tier.name())
                .append(" · ")
                .append(event.title())
                .append(" · ")
                .append(VN_TIME.format(session.startsAt()));
        if (event.venueName() != null && !event.venueName().isBlank()) {
            sb.append(" · ").append(event.venueName());
        }
        sb.append(" — ")
                .append(formatVnd(tier.priceVnd()))
                .append(" × ")
                .append(p.quantity())
                .append(" = ")
                .append(formatVnd(p.totalVnd()))
                .append(".");
        Optional<ZoneAdmission> admission = catalog.findZoneAdmission(event.slug(), tier.zoneCode());
        if (admission.isPresent() && admission.get() == ZoneAdmission.SEATED) {
            sb.append(" Chỗ ngồi do hệ thống xếp trong khu ")
                    .append(tier.zoneName() == null ? tier.name() : tier.zoneName())
                    .append(".");
        }
        // Lời hướng dẫn chỉ ở lần đầu: sau mỗi lần sửa ("đổi thành 3 vé") khách đã biết cách, nhắc lại là dài dòng.
        if (firstTime && groupOf(tier, buyable).zones().size() > 1) {
            sb.append(" Hạng này có nhiều khu — muốn tự chọn khu cụ thể thì chọn trên sơ đồ ở /events/")
                    .append(event.slug())
                    .append(".");
        }
        sb.append(" Đề xuất có hiệu lực ")
                .append(BookingProposalUseCase.PROPOSAL_TTL.toMinutes())
                .append(" phút: bấm Đồng ý để mình giữ chỗ và tạo đơn");
        sb.append(firstTime ? "; muốn đổi thì bấm Đổi lựa chọn hoặc nói thẳng (vd. \"đổi thành 3 vé\")." : ".");
        return sb.toString();
    }

    // --- Khách gõ tay ----------------------------------------------------------------------------

    /** Khách gõ tay thay vì bấm chip: nhận câu trả lời của bước đang chờ, dù nói theo cách nào. */
    private Optional<Turn> typedAnswer(BookingDraft draft, String message, BookingUtterance u, Ctx ctx) {
        Instant now = ctx.now;
        switch (draft.awaiting()) {
            case QUANTITY -> {
                Integer n = null;
                Matcher bare = BARE_QUANTITY.matcher(message);
                if (bare.matches()) {
                    n = parseQuantity(bare.group(1));
                } else if (u.quantity() != null && !u.question()) {
                    n = resolveQuantity(u, draft.quantity());
                }
                if (n != null && n > BookingProposalUseCase.MAX_QUANTITY) {
                    return Optional.of(new Turn(
                            "Qua chat mình đặt được tối đa " + BookingProposalUseCase.MAX_QUANTITY
                                    + " vé một lần. Bạn chọn lại số vé nhé.",
                            ActionCards.choices(draft)));
                }
                if (n != null) {
                    return Optional.of(advance(withQuantity(draft, n), ctx));
                }
            }
            case ZONE -> {
                String loose = fold(message);
                boolean cheapest = u.priceOrder() == PriceOrder.CHEAPEST;
                if (cheapest || u.priceOrder() == PriceOrder.PRICIEST) {
                    Comparator<BookingDraft.Choice> byPrice = Comparator.comparingLong(ChatBookingFlow::priceOf);
                    Optional<BookingDraft.Choice> pick = draft.choices().stream()
                            .filter(c -> priceOf(c) != Long.MAX_VALUE)
                            .min(cheapest ? byPrice : byPrice.reversed());
                    if (pick.isPresent()) {
                        return Optional.of(advance(draft.apply(pick.get(), now), ctx));
                    }
                }
                String said = fold(message.replaceFirst("(?i)^\\s*(hạng|khu|loại)\\s+", ""));
                Optional<BookingDraft.Choice> zone = draft.choices().stream()
                        .filter(c -> fold(c.label()).equals(said))
                        .findFirst();
                if (zone.isEmpty()) {
                    // "cho mình VIP", "lấy loại đứng", "hạng dưới 500k": khớp theo từ và theo trần giá.
                    zone = pickZoneByWords(draft.choices(), u, loose);
                }
                if (zone.isPresent()) {
                    return Optional.of(advance(draft.apply(zone.get(), now), ctx));
                }
            }
            case SESSION -> {
                Optional<Turn> session = pickSessionByUtterance(draft, u, ctx);
                if (session.isPresent()) {
                    return session;
                }
            }
            case EVENT -> {
                if (draft.choices().isEmpty() && message.length() <= 80 && !message.contains("?")) {
                    BookingDraft.Prefs merged = prefsOf(u, null).mergedOver(draft.prefs());
                    return Optional.of(askEvent(
                            draft.withPrefs(merged, now),
                            cleanQuery(BookingUtterance.withoutBookingVerb(u.residual())),
                            u,
                            ctx));
                }
                if (!draft.choices().isEmpty()) {
                    // Đang chờ chọn sự kiện mà khách gõ tay "cái ở Huế": chọn theo thành phố nếu chỉ một chip khớp.
                    Optional<String> city = CityNames.mentionedIn(message);
                    if (city.isPresent()) {
                        List<BookingDraft.Choice> inCity = draft.choices().stream()
                                .filter(c -> c.hint() != null && fold(c.hint()).contains(fold(city.get())))
                                .toList();
                        if (inCity.size() == 1) {
                            return Optional.of(advance(draft.apply(inCity.get(0), now), ctx));
                        }
                    }
                    // Gõ một phần tên ("cái Bản Tâm đi"): chọn nếu đúng một chip chứa đủ các từ.
                    Optional<BookingDraft.Choice> byName = pickByWords(draft.choices(), u.residualTokens());
                    if (byName.isPresent()) {
                        return Optional.of(advance(draft.apply(byName.get(), now), ctx));
                    }
                    // "Hạng rẻ nhất nhé" khi chưa chọn sự kiện: đừng để mô hình đoán giá — ghi nhớ rồi hỏi lại
                    // bằng chip. Hạng/giá khách nói được giữ cho tới khi biết sự kiện.
                    if (u.priceOrder() != null || fold(message).matches(".*\\b(hang|khu|loai ve|vip)\\b.*")) {
                        BookingDraft.Prefs merged = prefsOf(u, null).mergedOver(draft.prefs());
                        BookingDraft kept = draft.withPrefs(merged, now);
                        drafts.save(kept);
                        return Optional.of(new Turn(
                                "Bạn chọn sự kiện trước giúp mình nhé, rồi mình hiện các hạng vé kèm giá để bạn chọn.",
                                ActionCards.choices(kept)));
                    }
                }
            }
        }
        return Optional.empty();
    }

    private Optional<BookingDraft.Choice> pickZoneByWords(
            List<BookingDraft.Choice> choices, BookingUtterance u, String loose) {
        if (u.maxPriceVnd() != null) {
            List<BookingDraft.Choice> within =
                    choices.stream().filter(c -> priceOf(c) <= u.maxPriceVnd()).toList();
            if (within.size() == 1) {
                return Optional.of(within.get(0));
            }
        }
        return pickByWords(choices, tokens(loose));
    }

    /** Chip duy nhất có nhãn chứa mọi từ đặc trưng khách gõ; nhiều chip hoặc không chip nào thì rỗng. */
    private static Optional<BookingDraft.Choice> pickByWords(List<BookingDraft.Choice> choices, List<String> words) {
        List<String> distinct = words.stream()
                .filter(w -> !GENERIC_TIER_WORDS.contains(w) && !FILLER_WORDS.contains(w) && w.length() >= 2)
                .toList();
        if (distinct.isEmpty()) {
            return Optional.empty();
        }
        List<BookingDraft.Choice> hit = choices.stream()
                .filter(c -> {
                    List<String> label = tokens(c.label());
                    return distinct.stream().allMatch(label::contains);
                })
                .toList();
        return hit.size() == 1 ? Optional.of(hit.get(0)) : Optional.empty();
    }

    /** Bước SESSION, khách gõ "suất 20h", "ngày 9/1", "sớm hơn", "suất cuối": lọc các suất theo đúng điều đó. */
    private Optional<Turn> pickSessionByUtterance(BookingDraft draft, BookingUtterance u, Ctx ctx) {
        if (u.date() == null && u.window() == null && u.time() == null && u.sessionOrder() == null) {
            return Optional.empty();
        }
        if (draft.eventSlug() == null) {
            return Optional.empty();
        }
        Optional<EventDetail> event = catalog.findEventBySlug(draft.eventSlug());
        if (event.isEmpty()) {
            return Optional.empty();
        }
        List<EventDetail.Session> open = openSessions(event.get(), ctx.now).stream()
                .filter(s -> sellable(s, ctx))
                .toList();
        List<EventDetail.Session> matching = filterWhen(open, u);
        if (u.sessionOrder() == SessionOrder.FIRST || u.sessionOrder() == SessionOrder.EARLIER) {
            matching = matching.isEmpty() ? List.of() : List.of(matching.get(0));
        } else if (u.sessionOrder() == SessionOrder.LAST || u.sessionOrder() == SessionOrder.LATER) {
            matching = matching.isEmpty() ? List.of() : List.of(matching.get(matching.size() - 1));
        }
        if (matching.isEmpty()) {
            ctx.notes.add("Mình không thấy suất nào như bạn nói.");
            return Optional.of(askSession(draft, event.get(), open, ctx));
        }
        if (matching.size() == 1) {
            return Optional.of(advance(withSession(draft, matching.get(0).id()), ctx));
        }
        return Optional.of(askSession(draft, event.get(), matching, ctx));
    }

    // --- Sửa lựa chọn đang có --------------------------------------------------------------------

    /**
     * Câu không phải lệnh đặt mới, không trả lời bước đang chờ, nhưng nói gì đó về lựa chọn đang có: "đổi thành
     * 3 vé", "loại rẻ hơn", "suất sớm hơn". Chỉ nhận khi đang có bản nháp hoặc đề xuất mở, và không phải câu hỏi.
     */
    private Optional<Turn> edit(
            UUID chatSessionId,
            UUID userId,
            String message,
            BookingUtterance u,
            Optional<BookingDraft> draft,
            Ctx ctx) {
        Optional<BookingProposal> open = openProposal(chatSessionId, userId, ctx.now);
        if (draft.isEmpty() && open.isEmpty()) {
            return Optional.empty();
        }
        BookingDraft base = draft.filter(d -> d.eventSlug() != null)
                .orElseGet(() -> open.map(p -> fromProposal(p, ctx.now)).orElse(null));
        if (base == null) {
            return Optional.empty();
        }
        Optional<Turn> turn = editDraft(base, u, message, false, open, ctx);
        if (turn.isPresent() && open.isPresent() && !ctx.unchanged) {
            // Đề xuất cũ không còn đúng với lựa chọn mới: huỷ để thẻ cũ không còn bấm được. Đề xuất không giữ
            // chỗ nên huỷ không để lại gì.
            proposals.cancel(userId, open.get().id());
        }
        return turn;
    }

    /** Chữ khách gõ có phải tên một hạng vé của sự kiện đang chọn (và KHÔNG khớp tên sự kiện nào khác). */
    private boolean namesTierOf(BookingDraft draft, String query, Ctx ctx) {
        Optional<EventDetail> event = catalog.findEventBySlug(draft.eventSlug());
        if (event.isEmpty()) {
            return false;
        }
        List<EventDetail.Tier> pool = openSessions(event.get(), ctx.now).stream()
                .flatMap(s -> s.tiers().stream())
                .toList();
        return !matchTiers(pool, query).isEmpty();
    }

    private static BookingDraft fromProposal(BookingProposal p, Instant now) {
        return new BookingDraft(
                p.chatSessionId(),
                p.userId(),
                p.eventSlug(),
                p.eventSessionId(),
                p.zoneCode(),
                p.quantity(),
                null,
                List.of(),
                BookingDraft.Step.ZONE,
                now);
    }

    /**
     * Áp những điều khách vừa nói lên {@code base} và tiến tiếp. Chỉ đổi đúng ô được nhắc; rỗng khi câu không
     * nói gì về lựa chọn (để mô hình trả lời).
     */
    private Optional<Turn> editDraft(
            BookingDraft base,
            BookingUtterance u,
            String message,
            boolean explicit,
            Optional<BookingProposal> openProposal,
            Ctx ctx) {
        String folded = fold(message);
        Optional<EventDetail> found = catalog.findEventBySlug(base.eventSlug());
        if (found.isEmpty()) {
            return Optional.empty();
        }
        EventDetail event = found.get();
        List<EventDetail.Session> open = openSessions(event, ctx.now);
        Optional<EventDetail.Session> current =
                open.stream().filter(s -> s.id().equals(base.eventSessionId())).findFirst();

        boolean editVerb = EDIT_VERB.matcher(folded).find();
        boolean wantsChange = u.quantity() != null
                || u.priceOrder() != null
                || u.sessionOrder() != null
                || u.date() != null
                || u.window() != null
                || u.time() != null
                || u.maxPriceVnd() != null;
        // Chữ còn lại trùng tên một hạng của suất đang chọn ("đổi sang VIP", "lấy VIP").
        List<EventDetail.Tier> tierPool = current.map(EventDetail.Session::tiers)
                .orElseGet(() -> open.isEmpty() ? List.of() : open.get(0).tiers());
        List<EventDetail.Tier> namedTiers = matchTiers(tierPool, String.join(" ", u.residualTokens()));
        if (!wantsChange && namedTiers.isEmpty()) {
            return Optional.empty();
        }
        // `explicit`: câu có động từ đặt vé ("mua vé hạng VIP", "đặt 3 vé") giữa lúc đang đặt dở — rõ là muốn sửa.
        if (!explicit) {
            // Câu hỏi ("vé VIP giá bao nhiêu?") không phải lệnh sửa, trừ khi có động từ sửa rõ ràng.
            if (u.question() && !editVerb) {
                return Optional.empty();
            }
            // Chỉ nhắc một hạng vé mà không có động từ sửa ("VIP") thì quá mơ hồ để tự đổi.
            if (!wantsChange && !editVerb) {
                return Optional.empty();
            }
        }

        List<String> changed = new ArrayList<>();
        UUID sessionId = base.eventSessionId();
        String zone = base.zoneCode();
        Integer quantity = base.quantity();

        // Suất ------------------------------------------------------------------------------------
        if (u.sessionOrder() != null || u.date() != null || u.window() != null || u.time() != null) {
            List<EventDetail.Session> sellable =
                    open.stream().filter(s -> sellable(s, ctx)).toList();
            List<EventDetail.Session> matching = filterWhen(sellable, u);
            Optional<EventDetail.Session> pick = Optional.empty();
            if (u.sessionOrder() != null) {
                pick = pickRelativeSession(matching.isEmpty() ? sellable : matching, current, u.sessionOrder());
                if (pick.isEmpty()) {
                    String at = current.map(c -> " suất " + VN_TIME.format(c.startsAt()))
                            .orElse(" suất hiện tại");
                    ctx.notes.add(
                            u.sessionOrder() == SessionOrder.EARLIER || u.sessionOrder() == SessionOrder.FIRST
                                    ? "Mình không có suất nào sớm hơn" + at + "."
                                    : "Mình không có suất nào muộn hơn" + at + ".");
                }
            } else if (matching.size() == 1) {
                pick = Optional.of(matching.get(0));
            }
            if (pick.isPresent()) {
                if (current.isEmpty() || !pick.get().id().equals(current.get().id())) {
                    sessionId = pick.get().id();
                    changed.add("suất " + VN_TIME.format(pick.get().startsAt()));
                }
            } else if (u.sessionOrder() != null) {
                // Đã nói ở trên rằng không có suất sớm/muộn hơn — không bắt khách chọn lại một suất duy nhất.
            } else if (matching.isEmpty()) {
                ctx.notes.add("Mình không thấy suất nào như bạn nói.");
                BookingDraft asking = base.with(base.eventSlug(), null, zone, quantity, ctx.now);
                return Optional.of(askSession(asking, event, sellable.isEmpty() ? open : sellable, ctx));
            } else {
                BookingDraft asking = base.with(base.eventSlug(), null, zone, quantity, ctx.now);
                return Optional.of(askSession(asking, event, matching, ctx));
            }
        }

        // Số vé -----------------------------------------------------------------------------------
        if (u.quantity() != null) {
            Integer next = resolveQuantity(u, quantity);
            if (next != null && next > BookingProposalUseCase.MAX_QUANTITY) {
                ctx.notes.add("Qua chat mình đặt được tối đa " + BookingProposalUseCase.MAX_QUANTITY
                        + " vé một lần, nên mình giữ ở mức đó.");
                next = BookingProposalUseCase.MAX_QUANTITY;
            }
            if (next == null || next < 1) {
                ctx.notes.add("Số vé tối thiểu là 1.");
                next = 1;
            }
            if (!next.equals(quantity)) {
                quantity = next;
                changed.add(next + " vé");
            }
        }

        // Hạng vé ---------------------------------------------------------------------------------
        final UUID targetSession = sessionId;
        Optional<EventDetail.Session> target =
                open.stream().filter(s -> s.id().equals(targetSession)).findFirst();
        if (target.isPresent() && (u.priceOrder() != null || !namedTiers.isEmpty() || u.maxPriceVnd() != null)) {
            Map<String, Integer> left = left(ctx, target.get().id());
            List<EventDetail.Tier> buyable =
                    target.get().tiers().stream().filter(t -> hasLeft(left, t)).toList();
            List<TierGroup> groups = groupTiers(buyable);
            Optional<TierGroup> now = groups.stream()
                    .filter(g -> g.zones().stream().anyMatch(z -> z.zoneCode().equalsIgnoreCase(base.zoneCode())))
                    .findFirst();
            Optional<TierGroup> pick = Optional.empty();
            if (u.priceOrder() != null) {
                pick = pickByPrice(groups, now, u.priceOrder());
                if (pick.isEmpty()) {
                    ctx.notes.add(
                            u.priceOrder() == PriceOrder.CHEAPER || u.priceOrder() == PriceOrder.CHEAPEST
                                    ? "Đây đã là hạng rẻ nhất còn vé."
                                    : "Đây đã là hạng cao nhất còn vé.");
                }
            } else if (!namedTiers.isEmpty()) {
                List<TierGroup> named =
                        groupTiers(namedTiers.stream().filter(buyable::contains).toList());
                if (named.size() == 1) {
                    pick = Optional.of(named.get(0));
                } else if (named.isEmpty()) {
                    ctx.notes.add("Hạng " + namedTiers.get(0).name() + " đã hết vé.");
                }
            } else if (u.maxPriceVnd() != null) {
                List<TierGroup> within = groups.stream()
                        .filter(g -> g.priceVnd() <= u.maxPriceVnd())
                        .toList();
                if (within.size() == 1) {
                    pick = Optional.of(within.get(0));
                } else if (within.isEmpty()) {
                    ctx.notes.add("Chưa có hạng nào dưới " + formatVnd(u.maxPriceVnd()) + ".");
                }
            }
            if (pick.isPresent() && (now.isEmpty() || !now.get().equals(pick.get()))) {
                zone = bestZone(pick.get(), left, quantity).zoneCode();
                changed.add("hạng " + pick.get().name() + " ("
                        + formatVnd(pick.get().priceVnd()) + "/vé)");
            }
        }

        if (changed.isEmpty() && ctx.notes.isEmpty()) {
            return Optional.empty();
        }
        if (changed.isEmpty() && openProposal.isPresent()) {
            // Không đổi gì được: giữ nguyên đề xuất đang mở và hiện lại thẻ của nó, đừng huỷ rồi lập lại y hệt.
            ctx.unchanged = true;
            return Optional.of(new Turn(
                    ctx.lead() + "Mình giữ nguyên đề xuất hiện tại.", ActionCards.proposal(openProposal.get(), event)));
        }
        if (!changed.isEmpty()) {
            ctx.notes.add(0, "Mình đã đổi sang " + String.join(", ", changed) + ".");
        }
        // Đổi suất thì giữ hạng cũ nếu suất mới còn hạng đó: bước tiếp tự kiểm, không còn thì hỏi lại hạng.
        BookingDraft next = new BookingDraft(
                base.chatSessionId(),
                base.userId(),
                base.eventSlug(),
                sessionId,
                zone,
                quantity,
                base.prompt(),
                List.of(),
                base.awaiting(),
                ctx.now,
                base.prefs());
        return Optional.of(advance(next, ctx));
    }

    private static List<EventDetail.Session> filterWhen(List<EventDetail.Session> sessions, BookingUtterance u) {
        List<EventDetail.Session> out = new ArrayList<>();
        Optional<EventLookup.DateWindow> days = u.wantedDays();
        for (EventDetail.Session s : sessions) {
            ZonedDateTime t = s.startsAt().atZone(VN);
            if (days.isPresent()) {
                LocalDate d = t.toLocalDate();
                if (d.isBefore(days.get().from()) || d.isAfter(days.get().to())) {
                    continue;
                }
            }
            if (u.time() != null && !sameTime(t.toLocalTime(), u.time())) {
                continue;
            }
            out.add(s);
        }
        return out;
    }

    private static boolean sameTime(LocalTime actual, LocalTime wanted) {
        return actual.getHour() == wanted.getHour()
                && (wanted.getMinute() == 0 || actual.getMinute() == wanted.getMinute());
    }

    private static boolean matchesWhen(EventDetail.Session s, BookingDraft.Prefs prefs) {
        ZonedDateTime t = s.startsAt().atZone(VN);
        if (prefs.date() != null && !t.toLocalDate().equals(prefs.date())) {
            return false;
        }
        return prefs.time() == null || sameTime(t.toLocalTime(), prefs.time());
    }

    private static String whenLabel(BookingDraft.Prefs prefs) {
        StringBuilder sb = new StringBuilder();
        if (prefs.date() != null) {
            sb.append("ngày ")
                    .append(prefs.date().getDayOfMonth())
                    .append('/')
                    .append(prefs.date().getMonthValue());
        }
        if (prefs.time() != null) {
            sb.append(sb.length() > 0 ? " " : "")
                    .append("lúc ")
                    .append(String.format(
                            "%02d:%02d", prefs.time().getHour(), prefs.time().getMinute()));
        }
        return sb.toString();
    }

    private static Optional<EventDetail.Session> pickRelativeSession(
            List<EventDetail.Session> pool, Optional<EventDetail.Session> current, SessionOrder order) {
        if (pool.isEmpty()) {
            return Optional.empty();
        }
        List<EventDetail.Session> sorted = pool.stream()
                .sorted(Comparator.comparing(EventDetail.Session::startsAt))
                .toList();
        return switch (order) {
            case FIRST -> Optional.of(sorted.get(0));
            case LAST -> Optional.of(sorted.get(sorted.size() - 1));
            case EARLIER -> current.flatMap(c -> sorted.stream()
                    .filter(s -> s.startsAt().isBefore(c.startsAt()))
                    .reduce((a, b) -> b));
            case LATER -> current.flatMap(c -> sorted.stream()
                    .filter(s -> s.startsAt().isAfter(c.startsAt()))
                    .findFirst());
        };
    }

    private static Optional<TierGroup> pickByPrice(
            List<TierGroup> groups, Optional<TierGroup> current, PriceOrder order) {
        List<TierGroup> sorted = groups.stream()
                .sorted(Comparator.comparingLong(TierGroup::priceVnd))
                .toList();
        if (sorted.isEmpty()) {
            return Optional.empty();
        }
        return switch (order) {
            case CHEAPEST -> Optional.of(sorted.get(0));
            case PRICIEST -> Optional.of(sorted.get(sorted.size() - 1));
            case CHEAPER -> current.flatMap(c ->
                    sorted.stream().filter(g -> g.priceVnd() < c.priceVnd()).reduce((a, b) -> b));
            case PRICIER -> current.flatMap(c ->
                    sorted.stream().filter(g -> g.priceVnd() > c.priceVnd()).findFirst());
        };
    }

    /** Số vé mới từ câu nói: đặt thẳng, hoặc cộng/trừ vào số đang có. */
    private static Integer resolveQuantity(BookingUtterance u, Integer current) {
        if (u.quantity() == null) {
            return null;
        }
        int base = current == null ? 0 : current;
        return switch (u.quantityOp()) {
            case SET -> u.quantity();
            case ADD -> base + u.quantity();
            case SUBTRACT -> base - u.quantity();
        };
    }

    // --- Đổi lựa chọn, dừng, đặt lại, trạng thái đơn ---------------------------------------------

    /** Nút "Đổi lựa chọn" trên thẻ đề xuất: huỷ đề xuất đang mở, hỏi lại khu (giữ sự kiện, suất, số vé). */
    private Optional<Turn> changeSelection(UUID chatSessionId, UUID userId, Ctx ctx) {
        Optional<BookingProposal> latest = proposalRepository.recentForSession(chatSessionId, userId, 1).stream()
                .findFirst();
        if (latest.isEmpty() || latest.get().status() == BookingProposalStatus.CONFIRMED) {
            return Optional.empty();
        }
        BookingProposal p = latest.get();
        if (p.status() == BookingProposalStatus.PROPOSED) {
            proposals.cancel(userId, p.id());
        }
        BookingDraft draft = new BookingDraft(
                chatSessionId,
                userId,
                p.eventSlug(),
                p.eventSessionId(),
                null,
                p.quantity(),
                null,
                List.of(),
                BookingDraft.Step.ZONE,
                ctx.now);
        return Optional.of(advance(draft, ctx));
    }

    /** "Thôi", "không đặt nữa": bỏ bản nháp và huỷ đề xuất đang mở. Không có gì để bỏ thì để trợ lý trả lời. */
    private Optional<Turn> stop(UUID chatSessionId, UUID userId, Optional<BookingDraft> draft) {
        Optional<BookingProposal> open = openProposal(chatSessionId, userId, clock.instant());
        if (draft.isEmpty() && open.isEmpty()) {
            return Optional.empty();
        }
        draft.ifPresent(d -> drafts.delete(chatSessionId, userId));
        open.ifPresent(p -> proposals.cancel(userId, p.id()));
        return Optional.of(new Turn(
                "Mình đã dừng việc đặt vé, chưa giữ chỗ hay tạo đơn nào. Khi cần bạn cứ nói \"đặt vé\" kèm tên sự kiện nhé.",
                null));
    }

    /**
     * "Đặt lại", "vé đó", "sự kiện lúc nãy" không kèm tên: dựng lại từ đề xuất gần nhất của phiên. Đề xuất đó
     * còn mở hoặc đơn đang chờ thanh toán thì KHÔNG lập đề xuất mới (tránh đơn trùng) — rỗng để các nhánh khác lo.
     */
    private Optional<Turn> reuseLast(UUID chatSessionId, UUID userId, BookingUtterance u, String query, Ctx ctx) {
        Optional<BookingProposal> last = proposalRepository.recentForSession(chatSessionId, userId, 5).stream()
                .findFirst();
        if (last.isEmpty()) {
            return Optional.empty();
        }
        BookingProposal p = last.get();
        if (!query.isEmpty()) {
            // Có chữ đi kèm: chỉ dựng lại khi nó là tên chính sự kiện của đề xuất cũ.
            Optional<EventDetail> event = catalog.findEventBySlug(p.eventSlug());
            String wanted = fold(query);
            if (event.isEmpty()
                    || !(fold(event.get().title()).contains(wanted)
                            || wanted.contains(fold(event.get().title())))) {
                return Optional.empty();
            }
        }
        if (p.isOpen(ctx.now)) {
            return Optional.empty();
        }
        if (p.status() == BookingProposalStatus.CONFIRMED && p.order() != null) {
            try {
                String status = ordering.fetchOrder(p.order().orderId(), credentials.currentAccessToken())
                        .status();
                if (!"EXPIRED".equals(status) && !"CANCELLED".equals(status)) {
                    // Đơn còn sống (chờ thanh toán / đã trả): lập đề xuất mới là tạo đơn thứ hai cho cùng chỗ.
                    return paymentStatus(chatSessionId, userId, ctx)
                            .map(t -> new Turn(
                                    "Bạn đang có một đơn chưa kết thúc nên mình chưa lập đơn mới. " + t.answer(),
                                    t.card()));
                }
            } catch (OrderNotFoundException | RemoteCallException e) {
                return Optional.empty();
            }
        }
        BookingDraft draft = fromProposal(p, ctx.now);
        Integer qty = u.quantity() == null ? p.quantity() : resolveQuantity(u, p.quantity());
        draft = draft.with(p.eventSlug(), p.eventSessionId(), p.zoneCode(), qty, ctx.now);
        ctx.notes.add("Mình dựng lại đơn lần trước cho bạn.");
        return Optional.of(advance(draft, ctx));
    }

    /**
     * "Mình thanh toán chưa": tra đơn vừa tạo trong phiên này và trả lại thẻ đơn với trạng thái mới.
     * Phiên chưa tạo đơn nào thì để trợ lý trả lời (nó tra được mọi đơn của khách bằng tool).
     */
    private Optional<Turn> paymentStatus(UUID chatSessionId, UUID userId, Ctx ctx) {
        Optional<BookingProposal> confirmed = proposalRepository.recentForSession(chatSessionId, userId, 5).stream()
                .filter(p -> p.status() == BookingProposalStatus.CONFIRMED && p.order() != null)
                .findFirst();
        if (confirmed.isEmpty()) {
            return Optional.empty();
        }
        BookingProposal p = confirmed.get();
        ActionCard.Payment card = proposals.paymentWithEvent(p);
        OrderSummary order;
        try {
            order = ordering.fetchOrder(p.order().orderId(), credentials.currentAccessToken());
        } catch (OrderNotFoundException e) {
            return Optional.empty();
        } catch (RemoteCallException e) {
            // Vẫn trả thẻ (nó tự hỏi lại đơn ở phía giao diện); chỉ câu trả lời là chưa chắc.
            log.warn("Không tra được trạng thái đơn {}: {}", p.order().orderNumber(), e.getMessage());
            return Optional.of(new Turn(
                    "Mình chưa tra được trạng thái đơn " + p.order().orderNumber()
                            + " lúc này — thẻ bên dưới sẽ tự cập nhật khi tiền về.",
                    card));
        }
        String number = p.order().orderNumber();
        String answer =
                switch (order.status()) {
                    case "PAID" -> "Đơn " + number + " đã thanh toán — vé đã có trong mục Vé của tôi.";
                    case "AWAITING_PAYMENT" -> "Đơn " + number + " chưa nhận được thanh toán"
                            + (order.paymentExpiresAt() == null
                                    ? ""
                                    : ", " + remaining(order.paymentExpiresAt(), ctx.now))
                            + ". Tiền về thì thẻ bên dưới tự chuyển sang Đã thanh toán.";
                    case "EXPIRED" -> "Đơn " + number
                            + " đã quá hạn thanh toán nên chỗ đã được mở lại. Bạn muốn mình đặt lại như cũ không?";
                    case "CANCELLED" -> "Đơn " + number + " đã được huỷ. Bạn muốn mình đặt lại như cũ không?";
                    case "MANUAL_REVIEW" -> "Đơn " + number
                            + " đang được đối soát thanh toán — nhân viên sẽ liên hệ bạn.";
                    default -> "Đơn " + number + " đang ở trạng thái " + order.status() + ".";
                };
        if ("EXPIRED".equals(order.status()) || "CANCELLED".equals(order.status())) {
            return Optional.of(offerRebook(p, answer, ctx));
        }
        return Optional.of(new Turn(answer, card.withStatus(order.status())));
    }

    /** Đơn hết hạn: kèm một chip "Đặt lại như cũ" — bấm là lập lại đề xuất cùng sự kiện, suất, hạng, số vé. */
    private Turn offerRebook(BookingProposal p, String answer, Ctx ctx) {
        BookingDraft.Choice again =
                new BookingDraft.Choice("Đặt lại như cũ", "Đặt lại như cũ", null, null, null, null, null);
        BookingDraft draft = new BookingDraft(
                p.chatSessionId(),
                p.userId(),
                p.eventSlug(),
                p.eventSessionId(),
                p.zoneCode(),
                p.quantity(),
                "Đặt lại như cũ?",
                List.of(again),
                BookingDraft.Step.ZONE,
                ctx.now);
        drafts.save(draft);
        return new Turn(answer, ActionCards.choices(draft));
    }

    /** "Còn bao lâu?": đề xuất đang mở còn mấy phút, hoặc đơn đang chờ thanh toán còn mấy phút. */
    private Optional<Turn> holdTime(UUID chatSessionId, UUID userId, Ctx ctx) {
        Optional<BookingProposal> open = openProposal(chatSessionId, userId, ctx.now);
        if (open.isPresent()) {
            BookingProposal p = open.get();
            return Optional.of(new Turn(
                    "Đề xuất của bạn " + remaining(p.expiresAt(), ctx.now)
                            + ". Chỗ chỉ được giữ khi bạn bấm Đồng ý — sau đó thẻ thanh toán sẽ hiện hạn trả tiền.",
                    null));
        }
        Optional<BookingProposal> confirmed = proposalRepository.recentForSession(chatSessionId, userId, 5).stream()
                .filter(p -> p.status() == BookingProposalStatus.CONFIRMED && p.order() != null)
                .findFirst();
        if (confirmed.isEmpty()) {
            // Đang đặt dở mà chưa có đề xuất/đơn: nói chắc là chưa giữ chỗ nào, thay vì để mô hình tự bịa số phút.
            Optional<BookingDraft> draft = drafts.find(chatSessionId, userId).filter(d -> d.isFresh(ctx.now));
            if (draft.isPresent()) {
                return Optional.of(new Turn(
                        "Bạn chưa có đề xuất hay đơn nào đang giữ chỗ — chỗ chỉ được giữ khi bạn bấm Đồng ý trên thẻ đề xuất"
                                + " (đề xuất có hiệu lực " + BookingProposalUseCase.PROPOSAL_TTL.toMinutes()
                                + " phút). Bạn chọn tiếp để mình lập đề xuất nhé.",
                        draft.get().choices().isEmpty() ? null : ActionCards.choices(draft.get())));
            }
            return Optional.empty();
        }
        return paymentStatus(chatSessionId, userId, ctx);
    }

    // --- Tiện ích --------------------------------------------------------------------------------

    private Optional<BookingProposal> openProposal(UUID chatSessionId, UUID userId, Instant now) {
        return proposalRepository.recentForSession(chatSessionId, userId, 3).stream()
                .filter(p -> p.isOpen(now))
                .findFirst();
    }

    /** "còn khoảng 7 phút (tới 14:20)" hoặc "đã quá hạn". */
    private static String remaining(Instant until, Instant now) {
        Duration left = Duration.between(now, until);
        if (left.isNegative() || left.isZero()) {
            return "đã quá hạn";
        }
        long minutes = Math.max(1, (left.getSeconds() + 59) / 60);
        return "còn khoảng " + minutes + " phút (tới "
                + DateTimeFormatter.ofPattern("HH:mm").withZone(VN).format(until) + ")";
    }

    private static String stepLabel(BookingDraft.Step step) {
        return switch (step) {
            case EVENT -> "sự kiện";
            case SESSION -> "suất diễn";
            case ZONE -> "hạng vé";
            case QUANTITY -> "số vé";
        };
    }

    private Map<String, Integer> left(Ctx ctx, UUID sessionId) {
        return ctx.left.computeIfAbsent(sessionId, availability::availableByZone);
    }

    /** Hạng còn vé; không biết số chỗ (inventory không trả lời) thì coi là còn — chốt chặn thật ở lúc giữ chỗ. */
    private static boolean hasLeft(Map<String, Integer> left, EventDetail.Tier tier) {
        return left.getOrDefault(tier.zoneCode(), 1) > 0;
    }

    private boolean sellable(EventDetail.Session session, Ctx ctx) {
        Map<String, Integer> left = left(ctx, session.id());
        return session.tiers().stream().anyMatch(t -> hasLeft(left, t));
    }

    private static List<EventDetail.Session> openSessions(EventDetail event, Instant now) {
        return event.sessions().stream()
                .filter(s -> s.startsAt() != null && s.startsAt().isAfter(now))
                .filter(s -> s.salesCloseAt() == null || s.salesCloseAt().isAfter(now))
                .filter(s -> !s.tiers().isEmpty())
                .sorted(Comparator.comparing(EventDetail.Session::startsAt))
                .toList();
    }

    /**
     * Một hạng vé khách thấy: các khu cùng tên và cùng giá gộp lại. Sự kiện thật có hàng chục khu mà chỉ vài
     * hạng ("Hợp Tâm" có 14 khu) — hiện từng khu là 34 nút trùng tên.
     */
    private record TierGroup(String name, long priceVnd, List<EventDetail.Tier> zones) {}

    private static List<TierGroup> groupTiers(List<EventDetail.Tier> tiers) {
        Map<String, List<EventDetail.Tier>> byKey = new java.util.LinkedHashMap<>();
        for (EventDetail.Tier t : tiers) {
            byKey.computeIfAbsent(fold(t.name()) + "|" + t.priceVnd(), k -> new ArrayList<>())
                    .add(t);
        }
        List<TierGroup> out = new ArrayList<>();
        for (List<EventDetail.Tier> zones : byKey.values()) {
            out.add(new TierGroup(zones.get(0).name(), zones.get(0).priceVnd(), List.copyOf(zones)));
        }
        return out;
    }

    private static TierGroup groupOf(EventDetail.Tier tier, List<EventDetail.Tier> among) {
        return groupTiers(among).stream()
                .filter(g -> g.zones().stream().anyMatch(z -> z.zoneCode().equalsIgnoreCase(tier.zoneCode())))
                .findFirst()
                .orElse(new TierGroup(tier.name(), tier.priceVnd(), List.of(tier)));
    }

    /**
     * Khu của hạng đáng chọn: còn đủ {@code quantity} chỗ thì lấy khu nhiều chỗ nhất trong số đó; không khu nào
     * đủ (hoặc chưa biết số vé) thì lấy khu nhiều chỗ nhất. Không biết số chỗ (inventory im lặng) coi là còn.
     */
    private static EventDetail.Tier bestZone(TierGroup group, Map<String, Integer> left, Integer quantity) {
        Comparator<EventDetail.Tier> byRoom =
                Comparator.comparingInt(t -> left.getOrDefault(t.zoneCode(), Integer.MAX_VALUE));
        List<EventDetail.Tier> fits = quantity == null
                ? group.zones()
                : group.zones().stream()
                        .filter(t -> left.getOrDefault(t.zoneCode(), Integer.MAX_VALUE) >= quantity)
                        .toList();
        return (fits.isEmpty() ? group.zones() : fits)
                .stream().max(byRoom).orElse(group.zones().get(0));
    }

    /** Khu khác cùng hạng với {@code current} còn đủ {@code quantity} chỗ (nhiều chỗ nhất). */
    private static Optional<EventDetail.Tier> zoneWithRoom(
            EventDetail.Tier current, List<EventDetail.Tier> buyable, Map<String, Integer> left, int quantity) {
        return groupOf(current, buyable).zones().stream()
                .filter(t -> !t.zoneCode().equalsIgnoreCase(current.zoneCode()))
                .filter(t -> left.getOrDefault(t.zoneCode(), Integer.MAX_VALUE) >= quantity)
                .max(Comparator.comparingInt(t -> left.getOrDefault(t.zoneCode(), Integer.MAX_VALUE)));
    }

    /** Tổng số chỗ còn của hạng; {@code null} khi không khu nào có số liệu. */
    private static Integer seatsOf(TierGroup group, Map<String, Integer> left) {
        boolean known = group.zones().stream().anyMatch(z -> left.get(z.zoneCode()) != null);
        if (!known) {
            return null;
        }
        return group.zones().stream()
                .mapToInt(z -> left.getOrDefault(z.zoneCode(), 0))
                .sum();
    }

    private static String zoneLabel(EventDetail.Tier tier) {
        return tier.zoneName() == null || tier.zoneName().isBlank() ? tier.zoneCode() : tier.zoneName();
    }

    /** Chữ khách nêu chỉ gồm từ chỉ hạng vé chung ("VIP", "đứng") — không phải tên riêng của một hạng. */
    private static boolean onlyTierWords(String hint) {
        List<String> words = tokens(hint);
        return !words.isEmpty() && TIER_LEXICON.containsAll(words);
    }

    /**
     * Hạng vé khớp chữ khách dùng: hạng có nhiều từ trùng nhất (tên hạng, tên khu, mã khu), bỏ từ chung như
     * "hạng", "vé". Không từ nào khớp thì rỗng — chữ thừa không làm mất hạng nào.
     */
    private static List<EventDetail.Tier> matchTiers(List<EventDetail.Tier> tiers, String hint) {
        if (hint == null || hint.isBlank()) {
            return List.of();
        }
        List<String> want = tokens(hint).stream()
                .filter(w -> !GENERIC_TIER_WORDS.contains(w) && !FILLER_WORDS.contains(w))
                .toList();
        if (want.isEmpty()) {
            return List.of();
        }
        int best = 0;
        List<EventDetail.Tier> top = new ArrayList<>();
        for (EventDetail.Tier tier : tiers) {
            List<String> have = tokens(
                    tier.name() + " " + (tier.zoneName() == null ? "" : tier.zoneName()) + " " + tier.zoneCode());
            int score = (int) want.stream()
                    .filter(w -> (w.length() >= 2 || w.chars().anyMatch(Character::isDigit)) && have.contains(w))
                    .count();
            if (score == 0) {
                continue;
            }
            if (score > best) {
                best = score;
                top.clear();
            }
            if (score == best) {
                top.add(tier);
            }
        }
        return top;
    }

    /** Từ trong câu mà không thuộc tên sự kiện nào trong {@code found} và không phải từ nối — gợi ý hạng vé. */
    private static String leftoverWords(String query, List<EventBrief> found, String city) {
        Set<String> inTitles = new LinkedHashSet<>();
        for (EventBrief event : found) {
            inTitles.addAll(tokens(event.title()));
        }
        Set<String> cityWords = city == null ? Set.of() : Set.copyOf(tokens(city));
        // Giữ nguyên chữ khách gõ (hoa/thường, có dấu) để câu "không có hạng tên …" đọc tự nhiên.
        List<String> left = new ArrayList<>();
        for (String word : query.split("\\s+")) {
            String folded = fold(word);
            if (folded.length() >= 2
                    && !inTitles.contains(folded)
                    && !FILLER_WORDS.contains(folded)
                    && !cityWords.contains(folded)) {
                left.add(word);
            }
        }
        return String.join(" ", left);
    }

    /** Bỏ các chữ chỉ hạng vé ("VIP", "đứng") khỏi tên sự kiện khách gõ. */
    private static String withoutTierWords(String name) {
        List<String> kept = new ArrayList<>();
        for (String word : name.split("\\s+")) {
            if (!TIER_LEXICON.contains(fold(word))) {
                kept.add(word);
            }
        }
        return String.join(" ", kept).strip();
    }

    /**
     * Sự kiện có tên chứa đủ các từ khách gõ ("Bản Tâm" trong "BẢN TÂM - QUANG HÙNG…"). {@link EventLookup}
     * bỏ qua các từ ngắn như "bản", "tâm" vì chúng dễ trùng nhầm; ở đây khách đã cho cả cụm và danh sách là sự
     * kiện đang bán, nên đòi đủ MỌI từ là đủ chặt.
     */
    private static List<EventBrief> titlesContaining(String name, List<EventBrief> scope) {
        List<String> words =
                tokens(name).stream().filter(w -> !FILLER_WORDS.contains(w)).toList();
        if (words.isEmpty() || (words.size() == 1 && words.get(0).length() < 4)) {
            return List.of();
        }
        List<EventBrief> hit =
                scope.stream().filter(e -> tokens(e.title()).containsAll(words)).toList();
        List<EventBrief> upcoming =
                hit.stream().filter(e -> e.nextSessionAt() != null).toList();
        return upcoming.isEmpty() ? hit : upcoming;
    }

    /**
     * "Bản Tâm hạng Hợp Tâm": cụm "Bản Tâm" nằm liền trong tên một sự kiện, phần còn lại ("Hợp") là tên một hạng vé
     * của chính sự kiện đó. Chỉ nhận khi phần còn lại KHỚP một hạng thật — nếu không thì chữ thừa vẫn là chữ sai tên.
     */
    private List<EventBrief> titleRunWithTier(String name, List<EventBrief> scope, Instant now) {
        List<String> words =
                tokens(name).stream().filter(w -> !FILLER_WORDS.contains(w)).toList();
        if (words.size() < 3) {
            return List.of();
        }
        List<EventBrief> hit = new ArrayList<>();
        for (EventBrief event : scope) {
            List<String> title = tokens(event.title());
            int run = longestRun(title, words);
            if (run < 2 || run >= words.size()) {
                continue;
            }
            List<String> rest = new ArrayList<>(words);
            for (int i = 0; i + run <= words.size(); i++) {
                if (isRunAt(title, words, i, run)) {
                    rest = new ArrayList<>(words.subList(0, i));
                    rest.addAll(words.subList(i + run, words.size()));
                    break;
                }
            }
            Optional<EventDetail> detail = catalog.findEventBySlug(event.slug());
            if (detail.isPresent()
                    && !matchTiers(
                                    openSessions(detail.get(), now).stream()
                                            .flatMap(sess -> sess.tiers().stream())
                                            .toList(),
                                    String.join(" ", rest))
                            .isEmpty()) {
                hit.add(event);
            }
        }
        return hit;
    }

    private static int longestRun(List<String> title, List<String> query) {
        int best = 0;
        for (int i = 0; i < query.size(); i++) {
            for (int len = query.size() - i; len > best; len--) {
                if (isRunAt(title, query, i, len)) {
                    best = len;
                    break;
                }
            }
        }
        return best;
    }

    private static boolean isRunAt(List<String> title, List<String> query, int from, int len) {
        if (from + len > query.size()) {
            return false;
        }
        List<String> run = query.subList(from, from + len);
        for (int t = 0; t + len <= title.size(); t++) {
            if (title.subList(t, t + len).equals(run)) {
                return true;
            }
        }
        return false;
    }

    /** Nhiều kết quả nhưng đúng một cái trùng tên với câu khách gõ (không dấu, không hoa thường). */
    private static Optional<EventBrief> exactTitle(List<EventBrief> found, String query) {
        String q = fold(query);
        List<EventBrief> exact =
                found.stream().filter(e -> fold(e.title()).equals(q)).toList();
        return exact.size() == 1 ? Optional.of(exact.get(0)) : Optional.empty();
    }

    private static final Pattern CITY_TAIL = Pattern.compile("(?iu)\\s+(ở|tại|o|tai)\\s+(.+)$");

    /** Bỏ đuôi "ở &lt;thành phố&gt;" khỏi tên sự kiện khách gõ. */
    private static String stripCity(String query) {
        Matcher m = CITY_TAIL.matcher(query);
        if (m.find() && CityNames.mentionedIn(m.group(2)).isPresent()) {
            return query.substring(0, m.start()).strip();
        }
        return query;
    }

    /** Giá đầu tiên trong gợi ý của chip hạng vé ("380.000đ · còn 12 chỗ"). */
    private static long priceOf(BookingDraft.Choice choice) {
        if (choice.hint() == null) {
            return Long.MAX_VALUE;
        }
        Matcher m = Pattern.compile("^([\\d.]+)").matcher(choice.hint().strip());
        return m.find() ? Long.parseLong(m.group(1).replace(".", "")) : Long.MAX_VALUE;
    }

    private static String cleanQuery(String text) {
        String q = text.replaceAll("[\"“”?!.,]", " ").strip();
        q = LEADING_FILLER.matcher(q).replaceFirst("");
        q = TRAILING_FILLER.matcher(q).replaceFirst("");
        return q.replaceAll("\\s+", " ").strip();
    }

    static Integer parseQuantity(String word) {
        if (word == null) {
            return null;
        }
        return switch (word.toLowerCase(Locale.ROOT)) {
            case "một" -> 1;
            case "hai" -> 2;
            case "ba" -> 3;
            case "bốn" -> 4;
            case "năm" -> 5;
            case "sáu" -> 6;
            case "bảy" -> 7;
            case "tám" -> 8;
            case "chín" -> 9;
            case "mười" -> 10;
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

    /** Lý do từ chối của use case viết cho mô hình đọc ("mời khách…"); đổi sang câu nói với khách. */
    private static String friendly(String reason) {
        if (reason.startsWith("Đã có một đề xuất đang mở")) {
            return "Bạn đang có một đề xuất mở cho hạng vé này — bấm Đồng ý hoặc Huỷ trên thẻ đó trước nhé.";
        }
        if (reason.startsWith("Sơ đồ sự kiện không có khu")) {
            return "Hạng vé này chưa đặt được qua chat — bạn chọn hạng khác, hoặc đặt trên trang sự kiện.";
        }
        return "Mình chưa lập được đề xuất cho lựa chọn này.";
    }

    private static List<String> tokens(String text) {
        String f = fold(text);
        if (f.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String t : f.split("[^a-z0-9]+")) {
            if (!t.isBlank()) {
                out.add(t);
            }
        }
        return out;
    }

    private static String fold(String text) {
        return Normalizer.normalize(text == null ? "" : text.strip().toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replace('đ', 'd')
                .replaceAll("\\s+", " ");
    }

    /** "3.600.000đ" — cách khách đọc số tiền. */
    private static String formatVnd(long amount) {
        return String.format(Locale.forLanguageTag("vi-VN"), "%,dđ", amount).replace(',', '.');
    }

    private static BookingDraft withEvent(BookingDraft d, String slug) {
        return d.apply(new BookingDraft.Choice("", "", null, slug, null, null, null), d.updatedAt());
    }

    private static BookingDraft withSession(BookingDraft d, UUID sessionId) {
        return d.apply(new BookingDraft.Choice("", "", null, null, sessionId, null, null), d.updatedAt());
    }

    private static BookingDraft withZone(BookingDraft d, String zoneCode) {
        if (zoneCode == null) {
            return d.with(d.eventSlug(), d.eventSessionId(), null, d.quantity(), d.updatedAt());
        }
        return d.apply(new BookingDraft.Choice("", "", null, null, null, zoneCode, null), d.updatedAt());
    }

    private static BookingDraft withQuantity(BookingDraft d, int quantity) {
        return d.apply(new BookingDraft.Choice("", "", null, null, null, null, quantity), d.updatedAt());
    }
}
