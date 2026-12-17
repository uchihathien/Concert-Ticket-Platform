// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.aichatbox.application.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexaticket.aichatbox.application.booking.ActionCards;
import com.nexaticket.aichatbox.application.booking.BookingProposalUseCase;
import com.nexaticket.aichatbox.application.preference.CustomerPreferenceUseCase;
import com.nexaticket.aichatbox.domain.model.ActionCard;
import com.nexaticket.aichatbox.domain.model.CustomerProfile;
import com.nexaticket.aichatbox.domain.model.EventBrief;
import com.nexaticket.aichatbox.domain.model.EventDetail;
import com.nexaticket.aichatbox.domain.model.EventRef;
import com.nexaticket.aichatbox.domain.model.EventRules;
import com.nexaticket.aichatbox.domain.model.OrderSummary;
import com.nexaticket.aichatbox.domain.model.SessionEvent;
import com.nexaticket.aichatbox.domain.model.ToolInvocation;
import com.nexaticket.aichatbox.domain.model.ToolOutcome;
import com.nexaticket.aichatbox.domain.port.CallerCredentialsPort;
import com.nexaticket.aichatbox.domain.port.CatalogClientPort;
import com.nexaticket.aichatbox.domain.port.CustomerProfilePort;
import com.nexaticket.aichatbox.domain.port.OrderNotFoundException;
import com.nexaticket.aichatbox.domain.port.OrderingClientPort;
import com.nexaticket.aichatbox.domain.port.RemoteCallException;
import com.nexaticket.aichatbox.domain.port.SeatAvailabilityPort;
import com.nexaticket.aichatbox.domain.port.VectorStorePort;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Chạy tool mà mô hình yêu cầu và biến kết quả thành thứ mô hình đọc được.
 *
 * <h2>Ba loại kết cục, ba cách trả lời khác nhau</h2>
 *
 * Đây là toàn bộ giá trị của lớp này, và nhầm lẫn giữa chúng là cách agent nói dối khách hàng:
 *
 * <ul>
 *   <li><b>Có dữ liệu</b> — JSON của dữ liệu.
 *   <li><b>Không có dữ liệu</b> (đơn không tồn tại, hoặc không phải của khách) — vẫn là kết quả
 *       <i>thành công</i>, với {@code found: false}. Đánh dấu lỗi ở đây thì mô hình nói "hệ thống
 *       đang bận" trong khi sự thật là không có đơn nào như vậy.
 *   <li><b>Không tra được</b> (quá hạn, 5xx) — kết quả <i>lỗi</i>. Trả về {@code found: false} ở
 *       đây tệ hơn nhiều: khách nghe "không tìm thấy đơn của bạn" và tin rằng đơn đã biến mất.
 * </ul>
 *
 * <p>Ngoại lệ <b>không</b> được ném ra khỏi lớp này. Một tool hỏng không làm hỏng cả lượt chat —
 * mô hình cần biết là hỏng để nói cho khách, và mọi lời gọi trong một lượt đều phải có kết quả trả
 * về, nếu không request kế tiếp sai định dạng.
 *
 * <p>Tool điều khiển ({@link SupportAgentTools#CONTROL_TOOLS}) <b>không</b> đi qua đây — xem
 * {@code CustomerSupportAgentUseCase}.
 */
@Component
public class ToolDispatcher {

    private static final Logger log = LoggerFactory.getLogger(ToolDispatcher.class);

    /** Số đơn gần nhất đưa cho mô hình. Khách hỏi "đơn của tôi" thì gần như luôn là một trong số này. */
    private static final int RECENT_ORDERS = 5;

    /**
     * Giờ trả cho mô hình là giờ Việt Nam, đã định dạng sẵn.
     *
     * <p>Catalog lưu và trả {@link java.time.Instant} theo UTC. Đưa nguyên chuỗi UTC cho mô hình là
     * giao cho nó một phép đổi múi giờ — và một mô hình 7B làm sai phép đó thì khách nhận giờ diễn
     * lệch 7 tiếng, nghe vẫn rất tự tin. Đổi ở đây là đổi một lần, đúng mọi lần.
     */
    private static final DateTimeFormatter VN_TIME =
            DateTimeFormatter.ofPattern("HH:mm 'ngày' d/M/yyyy").withZone(ZoneId.of("Asia/Ho_Chi_Minh"));

    private final OrderingClientPort ordering;
    private final CatalogClientPort catalog;
    private final VectorStorePort knowledge;
    private final CallerCredentialsPort credentials;
    private final CustomerProfilePort profiles;
    private final BookingProposalUseCase proposals;
    private final CustomerPreferenceUseCase preferences;
    private final ObjectMapper json;
    private final AgentMetrics metrics;
    /** Số chỗ còn theo khu — {@code null} ở test cũ thì chi tiết sự kiện không kèm số vé còn. */
    private final SeatAvailabilityPort availability;

    public ToolDispatcher(
            OrderingClientPort ordering,
            CatalogClientPort catalog,
            VectorStorePort knowledge,
            CallerCredentialsPort credentials,
            CustomerProfilePort profiles,
            BookingProposalUseCase proposals,
            CustomerPreferenceUseCase preferences,
            ObjectMapper json,
            AgentMetrics metrics) {
        this(ordering, catalog, knowledge, credentials, profiles, proposals, preferences, json, metrics, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ToolDispatcher(
            OrderingClientPort ordering,
            CatalogClientPort catalog,
            VectorStorePort knowledge,
            CallerCredentialsPort credentials,
            CustomerProfilePort profiles,
            BookingProposalUseCase proposals,
            CustomerPreferenceUseCase preferences,
            ObjectMapper json,
            AgentMetrics metrics,
            SeatAvailabilityPort availability) {
        this.availability = availability;
        this.ordering = ordering;
        this.catalog = catalog;
        this.knowledge = knowledge;
        this.credentials = credentials;
        this.profiles = profiles;
        this.proposals = proposals;
        this.preferences = preferences;
        this.json = json;
        this.metrics = metrics;
    }

    /**
     * Kết quả một lời gọi tool: thứ mô hình đọc, kèm thứ GIAO DIỆN cần.
     *
     * <p>Hai thứ khác nhau và không thay thế nhau được. {@code outcome.payload()} là JSON cho mô
     * hình. {@code events} là những sự kiện catalog vừa trả về — giao diện dùng chúng để dựng đường
     * dẫn mua vé, và chúng phải đi ra khỏi đây dưới dạng dữ liệu có kiểu chứ không phải bằng cách
     * đọc lại chuỗi JSON ở tầng trên.
     */
    public record DispatchResult(ToolOutcome outcome, List<EventRef> events, ActionCard action) {

        /** Kết quả chỉ có dữ liệu cho mô hình, kèm sự kiện cho giao diện gắn link. */
        public DispatchResult(ToolOutcome outcome, List<EventRef> events) {
            this(outcome, events, null);
        }

        static DispatchResult of(ToolOutcome outcome) {
            return new DispatchResult(outcome, List.of(), null);
        }

        /**
         * Kết quả kèm THẺ cho giao diện. Thẻ đi theo kênh có kiểu này, không nằm trong
         * {@code outcome.payload()}: giao diện không parse chữ của mô hình, và chuỗi VietQR (thẻ
         * PAYMENT) không bao giờ đi qua mô hình.
         */
        static DispatchResult withAction(ToolOutcome outcome, ActionCard action) {
            return new DispatchResult(outcome, List.of(), action);
        }
    }

    /**
     * @param turn phiên và người hỏi của lượt đang chạy — tool đặt vé cần, và mô hình không được điền
     */
    public DispatchResult dispatch(TurnContext turn, ToolInvocation call) {
        // DEBUG: tham số mô hình đã chọn — cách duy nhất để biết vì sao một lần tra ra rỗng.
        log.debug("Tool {} {}", call.toolName(), call.arguments());
        DispatchResult result = run(turn, call);
        metrics.recordTool(call.toolName(), result.outcome().failed() ? "failed" : "ok");
        return result;
    }

    private DispatchResult run(TurnContext turn, ToolInvocation call) {
        try {
            return switch (call.toolName()) {
                case SupportAgentTools.GET_ORDER_STATUS -> getOrderStatus(call);
                case SupportAgentTools.GET_EVENT_RULES -> getEventRules(call);
                case SupportAgentTools.FIND_EVENTS -> findEvents(call);
                case SupportAgentTools.GET_EVENT_DETAILS -> getEventDetails(call);
                case SupportAgentTools.GET_CUSTOMER_PROFILE_AND_HISTORY -> getCustomerProfileAndHistory(turn, call);
                case SupportAgentTools.REMEMBER_CUSTOMER_PREFERENCES -> rememberPreferences(turn, call);
                case SupportAgentTools.FORGET_CUSTOMER_PREFERENCES -> forgetPreferences(turn, call);
                case SupportAgentTools.PROPOSE_BOOKING -> proposeBooking(turn, call);
                    // Mô hình gọi một tool không tồn tại. Hiếm, nhưng xảy ra — và im lặng ở đây
                    // biến nó thành một request sai định dạng ở vòng sau.
                default -> DispatchResult.of(
                        ToolOutcome.error(call.callId(), "Tool không tồn tại: " + call.toolName()));
            };
        } catch (RuntimeException e) {
            // Lưới cuối. Bất cứ thứ gì lọt tới đây là lỗi lập trình, nhưng nó vẫn không được phép
            // làm hỏng lượt chat của khách.
            log.error("Tool {} ném ngoại lệ không lường trước", call.toolName(), e);
            return DispatchResult.of(
                    ToolOutcome.error(call.callId(), "Hệ thống tra cứu gặp sự cố. Hãy nói với khách là thử lại sau."));
        }
    }

    private DispatchResult getOrderStatus(ToolInvocation call) {
        UUID orderId = parseUuid(call.stringArg("orderId"));
        if (orderId == null) {
            // Không phải lỗi hệ thống: mô hình đưa sai tham số, và nó tự sửa được nếu ta nói rõ.
            return DispatchResult.of(ToolOutcome.ok(
                    call.callId(),
                    write(Map.of(
                            "found",
                            false,
                            "reason",
                            "MÃ ĐƠN KHÔNG HỢP LỆ",
                            "hint",
                            "Gọi getCustomerProfileAndHistory để lấy orderId của các đơn gần nhất."))));
        }
        try {
            OrderSummary order = ordering.fetchOrder(orderId, credentials.currentAccessToken());
            return DispatchResult.of(ToolOutcome.ok(call.callId(), write(describe(order))));
        } catch (OrderNotFoundException e) {
            return DispatchResult.of(ToolOutcome.ok(
                    call.callId(),
                    write(Map.of("found", false, "reason", "KHÔNG CÓ ĐƠN NÀY TRONG TÀI KHOẢN CỦA KHÁCH"))));
        } catch (RemoteCallException e) {
            log.warn("Không tra được đơn {}: {}", orderId, e.getMessage());
            return DispatchResult.of(ToolOutcome.error(
                    call.callId(),
                    "Hệ thống đơn hàng tạm thời không phản hồi. ĐỪNG nói là không tìm thấy đơn — "
                            + "hãy mời khách thử lại sau ít phút."));
        }
    }

    /**
     * Hồ sơ và đơn gần nhất của chính khách.
     *
     * <p>Hai lời gọi, hai service, và chúng hỏng độc lập: identity sập thì vẫn trả đơn kèm cờ nói
     * rõ là chưa lấy được tên, và ngược lại. Khách hỏi "đơn của tôi đâu" không cần biết tên mình để
     * nhận câu trả lời.
     *
     * <p><b>Email và số điện thoại được che bớt</b> trước khi vào prompt. Khách đang đọc dữ liệu
     * của chính mình, nhưng dữ liệu ấy đi qua nhà cung cấp mô hình và nằm lại trong hội thoại đã
     * lưu; "th***@gmail.com" đủ để khách nhận ra tài khoản mà không chép trọn một địa chỉ vào hai
     * nơi không cần nó.
     */
    private DispatchResult getCustomerProfileAndHistory(TurnContext turn, ToolInvocation call) {
        String token = credentials.currentAccessToken();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("found", true);

        try {
            CustomerProfile profile = profiles.currentProfile(token);
            Map<String, Object> customer = new LinkedHashMap<>();
            customer.put("fullName", profile.fullName());
            customer.put("emailMasked", maskEmail(profile.email()));
            customer.put("phoneMasked", maskPhone(profile.phone()));
            out.put("customer", customer);
        } catch (RemoteCallException e) {
            log.warn("Không tra được hồ sơ khách: {}", e.getMessage());
            out.put("customer", Map.of("error", "CHƯA LẤY ĐƯỢC HỒ SƠ — đừng gọi tên khách, cứ trả lời về đơn"));
        }

        try {
            List<OrderSummary> orders = ordering.listMyOrders(token, RECENT_ORDERS);
            out.put("orderCount", orders.size());
            if (orders.isEmpty()) {
                out.put("orders", List.of());
                out.put("hint", "Khách chưa có đơn nào. Nếu họ nói đã mua thì hỏi xem có dùng tài khoản khác không.");
            } else {
                out.put(
                        "orders",
                        orders.stream().map(ToolDispatcher::describeBrief).toList());
                List<String> purchased = purchasedEventTitles(orders);
                if (!purchased.isEmpty()) {
                    out.put("purchasedEvents", purchased);
                }
            }
        } catch (RemoteCallException e) {
            log.warn("Không tra được danh sách đơn: {}", e.getMessage());
            return DispatchResult.of(ToolOutcome.error(
                    call.callId(),
                    "Hệ thống đơn hàng tạm thời không phản hồi. ĐỪNG nói là khách không có đơn — "
                            + "hãy mời khách thử lại sau ít phút."));
        }
        out.put("preferences", preferencesFor(turn));
        return DispatchResult.of(ToolOutcome.ok(call.callId(), write(out)));
    }

    /**
     * Sở thích khách đã tự nói, hoặc một gợi ý hỏi khi chưa có.
     *
     * <p>Không có thì vẫn có khoá {@code preferences} — với lời dặn hỏi một hai câu — thay vì bỏ trống:
     * mô hình thấy khoá vắng thì không biết là "chưa có" hay "quên tra".
     */
    private Object preferencesFor(TurnContext turn) {
        return preferences
                .view(turn.userId())
                .<Object>map(view -> {
                    Map<String, Object> p = new LinkedHashMap<>();
                    p.put("categories", view.categories());
                    p.put("cities", view.cities());
                    if (view.maxBudgetVnd() != null) {
                        p.put("maxBudgetVnd", view.maxBudgetVnd());
                    }
                    if (view.note() != null) {
                        p.put("note", view.note());
                    }
                    return p;
                })
                .orElse(Map.of(
                        "none",
                        true,
                        "hint",
                        "Chưa biết sở thích. Khách muốn gợi ý thì hỏi 1–2 câu (thể loại, thành phố, ngân sách), "
                                + "rồi gọi rememberCustomerPreferences với điều khách nói."));
    }

    /**
     * Tên các sự kiện khách đã mua vé, mới nhất trước, không trùng — từ suất diễn của các đơn ĐÃ THANH TOÁN.
     *
     * <p>Đơn chỉ mang {@code eventSessionId}, nên mỗi suất là một lần hỏi catalog. Catalog sập thì bỏ phần
     * này đi chứ không làm hỏng cả hồ sơ: khách hỏi về đơn vẫn nhận câu trả lời về đơn.
     */
    private List<String> purchasedEventTitles(List<OrderSummary> orders) {
        Set<String> titles = new LinkedHashSet<>();
        for (OrderSummary order : orders) {
            if (!"PAID".equals(order.status()) || order.eventSessionId() == null) {
                continue;
            }
            try {
                catalog.findSessionEvent(order.eventSessionId())
                        .map(SessionEvent::eventTitle)
                        .ifPresent(titles::add);
            } catch (RemoteCallException e) {
                log.warn("Không tra được sự kiện của suất {}: {}", order.eventSessionId(), e.getMessage());
                return List.copyOf(titles);
            }
        }
        return List.copyOf(titles);
    }

    /**
     * Ghi nhớ điều khách vừa nói về sở thích. Giá trị lạ không làm hỏng lời gọi: phần hợp lệ được lưu,
     * phần còn lại trả về trong {@code ignored} để mô hình hỏi lại khách.
     */
    private DispatchResult rememberPreferences(TurnContext turn, ToolInvocation call) {
        String rawCategories = call.stringArg("categories");
        List<String> categories = rawCategories == null
                ? List.of()
                : Arrays.stream(rawCategories.split("[,;/]"))
                        .map(String::trim)
                        .filter(c -> !c.isEmpty())
                        .toList();
        Integer budget = call.intArg("maxBudgetVnd");

        CustomerPreferenceUseCase.Remembered result = preferences.remember(
                turn.userId(),
                new CustomerPreferenceUseCase.Update(
                        categories,
                        call.stringArg("city"),
                        budget == null ? null : budget.longValue(),
                        call.stringArg("note")));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("saved", result.saved().isPresent());
        result.saved().ifPresent(view -> out.put("preferences", view));
        if (!result.ignored().isEmpty()) {
            out.put("ignored", result.ignored());
        }
        if (result.saved().isEmpty()) {
            out.put("hint", "Không có gì hợp lệ để lưu. Hỏi lại khách cho rõ, đừng nói là đã ghi nhớ.");
        }
        return DispatchResult.of(ToolOutcome.ok(call.callId(), write(out)));
    }

    private DispatchResult forgetPreferences(TurnContext turn, ToolInvocation call) {
        boolean deleted = preferences.forget(turn.userId());
        return DispatchResult.of(
                ToolOutcome.ok(
                        call.callId(),
                        write(
                                Map.of(
                                        "deleted",
                                        deleted,
                                        "hint",
                                        deleted
                                                ? "Đã xoá hết sở thích đã lưu. Xác nhận với khách."
                                                : "Không có sở thích nào được lưu. Nói với khách là trợ lý không lưu gì về sở thích của họ."))));
    }

    /**
     * Lập ĐỀ XUẤT đặt vé — không giữ chỗ, không tạo đơn (ADR-2001).
     *
     * <p>"Không lập được vì nghiệp vụ" (quá 6 vé, khu không có) vẫn là kết quả <i>thành công</i> với
     * {@code proposed: false} và lý do — mô hình đọc rồi nói lại; chỉ catalog không phản hồi mới là
     * lỗi. Payload KHÔNG có đường dẫn thanh toán — chưa có đơn nào để thanh toán — và dặn mô hình nói
     * khách bấm Xác nhận trên thẻ. Bản cũ ({@code initiateTicketBooking}) để mô hình quyết "khách đã
     * đồng ý" rồi giữ chỗ, tạo đơn ngay: một lần đọc sai ý là một đơn không ai bấm.
     */
    private DispatchResult proposeBooking(TurnContext turn, ToolInvocation call) {
        String slug = call.stringArg("slug");
        UUID sessionId = parseUuid(call.stringArg("sessionId"));
        String zoneCode = call.stringArg("zoneCode");
        Integer quantity = call.intArg("quantity");

        if (slug == null || slug.isBlank()) {
            return DispatchResult.of(ToolOutcome.ok(
                    call.callId(),
                    write(Map.of(
                            "proposed",
                            false,
                            "reason",
                            "THIẾU SLUG",
                            "hint",
                            "Gọi findEvents với tên sự kiện khách nói để lấy slug, rồi gọi lại proposeBooking."))));
        }
        // Mô hình nhỏ hay bỏ qua getEventDetails và gọi thẳng tool này chỉ với slug và tên hạng vé. Thay
        // vì trả "thiếu tham số" — rồi mô hình quay sang hỏi KHÁCH mã sessionId, thứ khách không thể biết —
        // tự tra: suất duy nhất thì chọn luôn, hạng vé khớp tên thì lấy mã khu. Chỉ khi thật sự mơ hồ
        // (nhiều suất, không khớp hạng) mới trả danh sách để mô hình hỏi khách bằng lời.
        if (sessionId == null || zoneCode == null || zoneCode.isBlank() || looksLikeName(zoneCode)) {
            Resolution resolved;
            try {
                resolved = resolveSessionAndZone(slug.trim(), sessionId, zoneCode, call.stringArg("ticketType"));
            } catch (RemoteCallException e) {
                log.warn("Không tra được chi tiết {} để lập đề xuất: {}", slug, e.getMessage());
                return DispatchResult.of(ToolOutcome.error(
                        call.callId(), "Hệ thống danh mục tạm thời không phản hồi. Mời khách thử lại sau ít phút."));
            }
            if (resolved.unresolved() != null) {
                return DispatchResult.of(ToolOutcome.ok(call.callId(), write(resolved.unresolved())));
            }
            sessionId = resolved.sessionId();
            zoneCode = resolved.zoneCode();
        }
        if (quantity == null) {
            return DispatchResult.of(ToolOutcome.ok(
                    call.callId(),
                    write(Map.of("proposed", false, "reason", "THIẾU SỐ LƯỢNG", "hint", "Hỏi khách muốn mấy vé."))));
        }

        try {
            BookingProposalUseCase.ProposalOutcome outcome = proposals.propose(
                    turn.userId(), turn.sessionId(), slug.trim(), sessionId, zoneCode.trim(), quantity);
            return switch (outcome) {
                case BookingProposalUseCase.ProposalOutcome.Rejected rejected -> DispatchResult.of(
                        ToolOutcome.ok(call.callId(), write(Map.of("proposed", false, "reason", rejected.reason()))));
                case BookingProposalUseCase.ProposalOutcome.Proposed proposed -> {
                    var proposal = proposed.proposal();
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("proposed", true);
                    out.put("proposalId", proposal.id());
                    out.put("eventTitle", proposed.event().title());
                    proposed.event().sessions().stream()
                            .filter(session -> proposal.eventSessionId().equals(session.id()))
                            .findFirst()
                            .filter(session -> session.startsAt() != null)
                            .ifPresent(session -> out.put("sessionVietnamTime", VN_TIME.format(session.startsAt())));
                    out.put("zoneCode", proposal.zoneCode());
                    out.put("tierName", proposed.tier().name());
                    out.put("quantity", proposal.quantity());
                    out.put("unitPriceVnd", proposal.unitPriceVnd());
                    out.put("totalVnd", proposal.totalVnd());
                    out.put("expiresVietnamTime", VN_TIME.format(proposal.expiresAt()));
                    out.put(
                            "nextStep",
                            "Nhắc lại tóm tắt và nói khách bấm Xác nhận trên thẻ bên dưới trong 10 phút. "
                                    + "ĐỪNG nói là đã đặt hay đã giữ chỗ, ĐỪNG tự viết đường dẫn thanh toán.");
                    // Không kèm EventRef: thẻ xác nhận là đường đi tiếp; "xem chỗ và mua vé" lúc này là
                    // mời khách mua lần nữa. Thẻ đi riêng, có kiểu — không nằm trong JSON cho mô hình.
                    yield DispatchResult.withAction(
                            ToolOutcome.ok(call.callId(), write(out)),
                            ActionCards.proposal(proposal, proposed.event()));
                }
            };
        } catch (RemoteCallException e) {
            log.warn("Không lập được đề xuất ({} / {}): {}", slug, zoneCode, e.getMessage());
            return DispatchResult.of(ToolOutcome.error(
                    call.callId(),
                    "Hệ thống danh mục tạm thời không phản hồi. ĐỪNG nói là hết vé — hãy mời khách thử lại "
                            + "sau ít phút hoặc đặt trên trang sự kiện."));
        }
    }

    /** Kết quả tự tra suất/khu: hoặc đủ hai mã, hoặc một payload "chưa rõ" cho mô hình hỏi khách. */
    private record Resolution(UUID sessionId, String zoneCode, Map<String, Object> unresolved) {}

    /** Mã khu thật ngắn, không dấu cách ("GA", "VIP", "FLR-16"); tên hạng vé thì có dấu cách hoặc dấu. */
    private static boolean looksLikeName(String zoneCode) {
        return zoneCode.trim().contains(" ") || !zoneCode.trim().matches("[A-Za-z0-9_-]{1,20}");
    }

    private Resolution resolveSessionAndZone(String slug, UUID sessionId, String zoneArg, String ticketType) {
        Optional<EventDetail> found = catalog.findEventBySlug(slug);
        if (found.isEmpty()) {
            return new Resolution(
                    null,
                    null,
                    Map.of(
                            "proposed",
                            false,
                            "reason",
                            AnswerGrounding.REASON_NO_EVENT_FOR_SLUG,
                            "hint",
                            "Gọi findEvents để lấy slug đúng, đừng tự dựng."));
        }
        EventDetail event = found.get();
        List<EventDetail.Session> sessions = event.sessions();
        EventDetail.Session session;
        if (sessionId != null) {
            session = sessions.stream()
                    .filter(s -> sessionId.equals(s.id()))
                    .findFirst()
                    .orElse(null);
        } else {
            session = sessions.size() == 1 ? sessions.get(0) : null;
        }
        if (session == null) {
            return new Resolution(
                    null,
                    null,
                    Map.of(
                            "proposed",
                            false,
                            "reason",
                            "CHƯA RÕ SUẤT",
                            "sessions",
                            sessions.stream()
                                    .map(s -> Map.of(
                                            "sessionId",
                                            s.id(),
                                            "vietnamTime",
                                            s.startsAt() == null ? "" : VN_TIME.format(s.startsAt())))
                                    .toList(),
                            "hint",
                            "Hỏi khách muốn suất nào (nói theo ngày giờ), rồi gọi lại với sessionId tương ứng."));
        }
        String wanted = ticketType != null && !ticketType.isBlank() ? ticketType : zoneArg;
        EventDetail.Tier tier = matchTier(session.tiers(), wanted);
        if (tier == null) {
            return new Resolution(
                    null,
                    null,
                    Map.of(
                            "proposed",
                            false,
                            "reason",
                            "CHƯA RÕ HẠNG VÉ",
                            "tiers",
                            session.tiers().stream()
                                    .map(t -> Map.of(
                                            "ticketType", t.name(), "zoneCode", t.zoneCode(), "priceVnd", t.priceVnd()))
                                    .toList(),
                            "hint",
                            "Hỏi khách chọn hạng vé nào trong danh sách, rồi gọi lại với zoneCode tương ứng."));
        }
        return new Resolution(session.id(), tier.zoneCode(), null);
    }

    /** Khớp theo mã khu trước, rồi theo tên hạng vé hoặc tên khu (gập dấu, chứa nhau). */
    private static EventDetail.Tier matchTier(List<EventDetail.Tier> tiers, String wanted) {
        if (wanted == null || wanted.isBlank()) {
            return null;
        }
        for (EventDetail.Tier t : tiers) {
            if (wanted.trim().equalsIgnoreCase(t.zoneCode())) {
                return t;
            }
        }
        String w = TextFolding.fold(wanted).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
        EventDetail.Tier match = null;
        for (EventDetail.Tier t : tiers) {
            String name = TextFolding.fold(t.name() + " " + (t.zoneName() == null ? "" : t.zoneName()))
                    .replaceAll("[^\\p{L}\\p{N}]+", " ")
                    .trim();
            String tierName = TextFolding.fold(t.name())
                    .replaceAll("[^\\p{L}\\p{N}]+", " ")
                    .trim();
            if (!w.isEmpty() && (name.contains(w) || w.contains(tierName))) {
                if (match != null) {
                    return null; // khớp nhiều hạng — mơ hồ, hỏi khách
                }
                match = t;
            }
        }
        return match;
    }

    /**
     * Tìm sự kiện theo tên.
     *
     * <p>Không có kết quả là kết quả <b>thành công</b> với {@code found: false} — y như đơn hàng
     * không tồn tại. Đánh dấu lỗi ở đây thì mô hình nói "hệ thống đang bận" trong khi sự thật là
     * NexaTicket không bán vé sự kiện đó, và khách sẽ chờ rồi hỏi lại.
     *
     * <p>Kèm {@code hint} khi rỗng: một mô hình nhỏ rất dễ gọi lại đúng tham số vừa trượt. Nói
     * trước cho nó biết nên thử cách khác sẽ cắt được một vòng lặp có tính tiền.
     */
    private DispatchResult findEvents(ToolInvocation call) {
        String query = call.stringArg("query");
        String city = call.stringArg("city");
        String category = call.stringArg("category");
        EventLookup.DateWindow window = EventLookup.dateWindow(call.stringArg("fromDate"), call.stringArg("toDate"))
                .orElse(null);

        try {
            Integer maxPrice = call.intArg("maxPrice");
            List<EventBrief> found = search(query, city, category, window, maxPrice);
            if (found.isEmpty()) {
                return DispatchResult.of(ToolOutcome.ok(
                        call.callId(),
                        write(Map.of(
                                "found",
                                false,
                                "reason",
                                AnswerGrounding.REASON_NO_EVENT_MATCH,
                                "hint",
                                maxPrice != null
                                        ? "Không có sự kiện nào có vé từ " + maxPrice + "đ trở xuống khớp điều kiện. "
                                                + "Nói thật với khách và gợi ý nới ngân sách."
                                        : window != null
                                                ? "Không có sự kiện nào có suất trong khoảng " + window.from() + " – "
                                                        + window.to()
                                                        + " khớp điều kiện. Nói thật với khách và gợi ý bỏ "
                                                        + "điều kiện ngày, KHÔNG tự đưa sự kiện ngoài khoảng ngày như thể "
                                                        + "nó nằm trong khoảng ấy."
                                                : "Thử lại với ít chữ hơn trong query, hoặc bỏ trống city. "
                                                        + "Nếu vẫn không có thì nói thẳng với khách là NexaTicket "
                                                        + "chưa bán vé sự kiện này."))));
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("found", true);
            out.put("count", found.size());
            out.put("events", found.stream().map(ToolDispatcher::describe).toList());
            // Mọi sự kiện tìm được đều đi kèm ra ngoài: giao diện dựng một đường dẫn mua vé cho từng
            // cái, và khách chọn bằng cách bấm thay vì gõ lại tên.
            return new DispatchResult(
                    ToolOutcome.ok(call.callId(), write(out)),
                    found.stream()
                            .map(event -> new EventRef(event.slug(), event.title()))
                            .toList());
        } catch (RemoteCallException e) {
            log.warn("Không tra được danh mục sự kiện: {}", e.getMessage());
            return DispatchResult.of(ToolOutcome.error(
                    call.callId(),
                    "Hệ thống danh mục tạm thời không phản hồi. ĐỪNG nói là không có sự kiện nào — "
                            + "hãy mời khách thử lại sau ít phút."));
        }
    }

    /**
     * Tìm có chịu lỗi chính tả thành phố, và lọc được theo ngày.
     *
     * <p>Chỉ có tên: dùng bộ lọc của catalog (đã bỏ dấu), không ra thì dò tên trên cả danh mục. Có thành
     * phố, nhóm hay ngày mà không có tên: lọc tại chỗ trên danh mục đang bán — bộ lọc city của catalog
     * so khớp đúng từng ký tự, còn ở đây "Sài Gòn" và "TP. Hồ Chí Minh" là một.
     */
    /**
     * Số sự kiện đưa cho mô hình mỗi lần tìm. Bằng đúng luật "liệt kê tối đa 3 mục" của prompt: đưa 5
     * thì mô hình 7B liệt kê đủ 5, câu trả lời chạm trần num_predict (bị cắt cụt) và mất ~35 giây
     * chỉ để sinh chữ ở ~9 token/giây.
     */
    static final int SEARCH_RESULTS = 3;

    List<EventBrief> search(String query, String city, String category, EventLookup.DateWindow window) {
        return search(query, city, category, window, null);
    }

    /**
     * @param maxPrice trần của giá thấp nhất ("dưới 300 nghìn"), null là không lọc. Lọc TRƯỚC khi cắt
     *     còn {@link #SEARCH_RESULTS} mục: cắt trước thì ba sự kiện gần nhất có thể đều đắt hơn ngân sách,
     *     và mô hình kết luận "không có" trong khi danh mục có hàng chục cái vừa túi tiền.
     */
    List<EventBrief> search(
            String query, String city, String category, EventLookup.DateWindow window, Integer maxPrice) {
        java.util.function.Predicate<EventBrief> affordable =
                e -> maxPrice == null || (e.fromPriceVnd() != null && e.fromPriceVnd() <= maxPrice);
        boolean hasQuery = query != null && !query.isBlank();
        if (!hasQuery) {
            return EventLookup.filter(catalog.listOnSale(), city, category, window, Integer.MAX_VALUE).stream()
                    .filter(affordable)
                    .limit(SEARCH_RESULTS)
                    .toList();
        }
        List<EventBrief> found = catalog.searchEvents(query, city, category, maxPrice == null ? 5 : 60);
        if (found.isEmpty()) {
            List<EventBrief> scope = EventLookup.filter(catalog.listOnSale(), city, category, null, Integer.MAX_VALUE);
            found = EventLookup.mentionedByName(query, scope);
        }
        if (window != null) {
            found = found.stream()
                    .filter(e -> window.contains(e.nextSessionAt()))
                    .toList();
        }
        return found.stream().filter(affordable).limit(SEARCH_RESULTS).toList();
    }

    /** Danh mục đang bán, cho phần tra trước ({@link TurnPrefetch}). */
    List<EventBrief> listOnSale() {
        return catalog.listOnSale();
    }

    /** Kết quả dạng findEvents cho những sự kiện code đã tự dò ra trong câu khách. */
    DispatchResult describeEvents(String callId, List<EventBrief> found) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("found", true);
        out.put("count", found.size());
        out.put("events", found.stream().map(ToolDispatcher::describe).toList());
        return new DispatchResult(
                ToolOutcome.ok(callId, write(out)),
                found.stream()
                        .map(event -> new EventRef(event.slug(), event.title()))
                        .toList());
    }

    private DispatchResult getEventDetails(ToolInvocation call) {
        String slug = call.stringArg("slug");
        if (slug == null || slug.isBlank()) {
            return DispatchResult.of(ToolOutcome.ok(
                    call.callId(),
                    write(Map.of(
                            "found",
                            false,
                            "reason",
                            AnswerGrounding.REASON_MISSING_SLUG,
                            "hint",
                            "Gọi findEvents trước để lấy slug."))));
        }
        try {
            return catalog.findEventBySlug(slug.trim())
                    .map(detail -> new DispatchResult(
                            ToolOutcome.ok(call.callId(), write(describe(detail, this::stockFor))),
                            List.of(new EventRef(detail.slug(), detail.title()))))
                    .orElseGet(() -> DispatchResult.of(ToolOutcome.ok(
                            call.callId(),
                            write(Map.of(
                                    "found",
                                    false,
                                    "reason",
                                    AnswerGrounding.REASON_NO_EVENT_FOR_SLUG,
                                    "hint",
                                    "Đừng tự dựng slug từ tên. Gọi findEvents để lấy slug đúng.")))));
        } catch (RemoteCallException e) {
            log.warn("Không tra được chi tiết sự kiện {}: {}", slug, e.getMessage());
            return DispatchResult.of(ToolOutcome.error(
                    call.callId(), "Hệ thống danh mục tạm thời không phản hồi. Hãy mời khách thử lại sau ít phút."));
        }
    }

    /**
     * Quy định của một sự kiện, theo slug (thứ mô hình có từ findEvents) hoặc eventId.
     *
     * <p>Bản trước CHỈ nhận eventId dạng UUID — mà không tool nào trả eventId cho mô hình, nên tool này
     * chưa bao giờ chạy được. Slug được đổi ra eventId qua suất diễn đầu tiên của sự kiện (catalog công
     * khai không trả id sự kiện, còn đường nội bộ /internal/sessions/{id} thì có).
     */
    private DispatchResult getEventRules(ToolInvocation call) {
        UUID eventId = parseUuid(call.stringArg("eventId"));
        String slug = call.stringArg("slug");
        if (eventId == null && slug != null && !slug.isBlank()) {
            try {
                eventId = catalog.findEventBySlug(slug.trim())
                        .flatMap(detail -> detail.sessions().stream().findFirst())
                        .flatMap(session -> catalog.findSessionEvent(session.id()))
                        .map(SessionEvent::eventId)
                        .orElse(null);
            } catch (RemoteCallException e) {
                log.warn("Không đổi được slug {} ra mã sự kiện: {}", slug, e.getMessage());
                return DispatchResult.of(ToolOutcome.error(
                        call.callId(), "Hệ thống danh mục tạm thời không phản hồi. Mời khách thử lại sau ít phút."));
            }
        }
        if (eventId == null) {
            return DispatchResult.of(ToolOutcome.ok(
                    call.callId(),
                    write(Map.of(
                            "found",
                            false,
                            "reason",
                            "CHƯA XÁC ĐỊNH ĐƯỢC SỰ KIỆN",
                            "hint",
                            "Gọi findEvents để lấy slug của sự kiện khách nói, rồi gọi lại getEventRules với slug."))));
        }
        Optional<EventRules> rules = knowledge.findRules(eventId);
        return DispatchResult.of(rules.map(r -> {
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("found", true);
                    out.put("eventTitle", r.eventTitle());
                    out.put("rules", r.content());
                    // Chính sách hoàn vé nói bằng câu, không bằng cờ: mô hình đọc "không nhận hoàn
                    // vé" đúng hơn đọc `refundAllowed: false` rồi tự diễn giải.
                    out.put("refundPolicy", describeRefund(r));
                    return ToolOutcome.ok(call.callId(), write(out));
                })
                .orElseGet(() -> ToolOutcome.ok(
                        call.callId(),
                        write(Map.of(
                                "found",
                                false,
                                "reason",
                                "CHƯA CÓ QUY ĐỊNH RIÊNG CHO SỰ KIỆN NÀY",
                                "hint",
                                "Nói với khách là ban tổ chức chưa công bố quy định riêng; nêu quy định CHUNG của "
                                        + "NexaTicket nếu có trong tài liệu, và mời khách xem trang sự kiện hoặc gặp "
                                        + "nhân viên hỗ trợ. KHÔNG tự đoán độ tuổi hay vật phẩm được mang vào.")))));
    }

    private static String describeRefund(EventRules rules) {
        var policy = rules.refundPolicy();
        if (!policy.allowed()) {
            return "Sự kiện KHÔNG nhận hoàn vé.";
        }
        return policy.windowHours() == 0
                ? "Nhận yêu cầu hoàn vé; nhân viên xem xét từng trường hợp."
                : "Nhận yêu cầu hoàn vé trong " + policy.windowHours()
                        + " giờ kể từ lúc thanh toán; nhân viên xem xét từng trường hợp.";
    }

    /** Một dòng trong kết quả tìm kiếm. Giá kèm đơn vị trong TÊN khoá, để mô hình không tự đoán. */
    private static Map<String, Object> describe(EventBrief event) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("slug", event.slug());
        out.put("title", event.title());
        out.put("city", event.city());
        out.put("venueName", event.venueName());
        if (event.nextSessionAt() != null) {
            out.put("nextSessionVietnamTime", VN_TIME.format(event.nextSessionAt()));
        }
        if (event.fromPriceVnd() != null) {
            out.put("fromPriceVnd", event.fromPriceVnd());
        }
        out.put("sessionCount", event.sessionCount());
        if (event.nextSessionAt() == null) {
            out.put("onSale", "KHÔNG — sự kiện đã diễn ra hết, không còn bán vé. ĐỪNG mời khách đặt vé hay báo giá.");
        }
        // Nhiều suất thì nói THẲNG trong dữ liệu rằng ngày của các suất còn lại không có ở đây.
        //
        // Đo được lỗi thật: sự kiện hai suất (2/10 và 9/10) chỉ trả về ngày suất gần nhất kèm
        // sessionCount=2, và mô hình lấp chỗ trống bằng một ngày nó tự nghĩ ra — "2/10 và 7/10",
        // nghe rất tự tin. Một khoảng trống trong dữ liệu là lời mời bịa; bịt nó bằng câu chữ
        // trong chính kết quả tool đáng tin hơn hẳn một dòng cấm trong prompt hệ thống.
        if (event.sessionCount() > 1) {
            out.put(
                    "otherSessionDates",
                    "KHÔNG CÓ Ở ĐÂY — còn " + (event.sessionCount() - 1)
                            + " suất khác. Gọi getEventDetails để biết ngày, ĐỪNG tự nêu ngày nào.");
        }
        return out;
    }

    /**
     * Chi tiết một sự kiện.
     *
     * <p>Kèm {@code customerUrl} vì đó là thứ hữu ích nhất mà mô hình có thể đưa cho khách: một
     * đường dẫn bấm được để tự chọn chỗ. Không kèm thì mô hình tự dựng đường dẫn, và nó dựng sai.
     *
     * <p>Kèm {@code sessionId} và {@code zoneCode} vì đó là hai thứ {@code proposeBooking}
     * cần — và là cách duy nhất để chúng vào prompt từ nguồn thật thay vì từ trí tưởng tượng.
     */
    /**
     * Số chỗ còn theo khu của một suất CÒN BÁN, đọc từ inventory lúc khách hỏi — để trợ lý trả lời
     * "còn vé không" bằng số thật thay vì đoán. Suất đã diễn hay đã đóng bán thì không hỏi.
     */
    private Map<String, Integer> stockFor(EventDetail.Session session) {
        java.time.Instant now = java.time.Instant.now();
        if (availability == null
                || (session.startsAt() != null && !session.startsAt().isAfter(now))
                || (session.salesCloseAt() != null && !session.salesCloseAt().isAfter(now))) {
            return Map.of();
        }
        return availability.availableByZone(session.id());
    }

    static Map<String, Object> describe(EventDetail event) {
        return describe(event, session -> Map.of());
    }

    static Map<String, Object> describe(
            EventDetail event, java.util.function.Function<EventDetail.Session, Map<String, Integer>> stock) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("found", true);
        out.put("slug", event.slug());
        out.put("title", event.title());
        if (event.summary() != null) {
            out.put("summary", event.summary());
        }
        if (event.description() != null) {
            out.put("description", event.description());
        }
        out.put("city", event.city());
        out.put("venueName", event.venueName());
        if (event.venueAddress() != null) {
            out.put("venueAddress", event.venueAddress());
        }
        out.put(
                "sessions",
                event.sessions().stream()
                        .map(session -> {
                            Map<String, Object> s = new LinkedHashMap<>();
                            s.put("sessionId", session.id());
                            if (session.startsAt() != null) {
                                s.put("startsVietnamTime", VN_TIME.format(session.startsAt()));
                                // Nói thẳng trong dữ liệu: mô hình từng báo giá một suất đã diễn hai tháng
                                // trước như thể còn bán.
                                if (session.startsAt().isBefore(java.time.Instant.now())) {
                                    s.put("status", "ĐÃ DIỄN RA — không còn bán vé");
                                }
                            }
                            if (session.salesCloseAt() != null) {
                                s.put("ticketSalesCloseVietnamTime", VN_TIME.format(session.salesCloseAt()));
                            }
                            Map<String, Integer> left = stock.apply(session);
                            s.put(
                                    "tiers",
                                    session.tiers().stream()
                                            .map(tier -> {
                                                Map<String, Object> t = new LinkedHashMap<>();
                                                t.put("name", tier.name());
                                                t.put("priceVnd", tier.priceVnd());
                                                t.put("zoneCode", tier.zoneCode());
                                                Integer free = left.get(tier.zoneCode());
                                                if (free != null) {
                                                    // Số thật của inventory ngay lúc này. Ghế đang có người
                                                    // giữ chỗ không tính là còn.
                                                    t.put("availableNow", free);
                                                    t.put(
                                                            "stock",
                                                            free > 0
                                                                    ? "còn " + free + " vé"
                                                                    : "HẾT VÉ KHẢ DỤNG lúc này (đã có người giữ"
                                                                            + " chỗ hoặc đã bán) — không đặt được");
                                                }
                                                return t;
                                            })
                                            .toList());
                            return s;
                        })
                        .toList());
        boolean anyUpcoming = event.sessions().stream()
                .anyMatch(session ->
                        session.startsAt() != null && session.startsAt().isAfter(java.time.Instant.now()));
        if (!anyUpcoming) {
            out.put(
                    "onSale",
                    "KHÔNG — mọi suất đã diễn ra. Nói rõ với khách là sự kiện đã kết thúc, ĐỪNG báo giá như còn bán.");
        }
        out.put("customerUrl", "/events/" + event.slug());
        return out;
    }

    /**
     * Chỉ những trường khách được thấy, tên tiếng Anh và phẳng.
     *
     * <p>{@code LinkedHashMap} chứ không phải {@code Map.of}: thứ tự khoá ổn định giữa các request
     * là điều kiện để phần đầu prompt còn cache được, và {@code Map.of} không hứa thứ tự nào cả.
     */
    private static Map<String, Object> describe(OrderSummary order) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("found", true);
        out.put("orderId", order.orderId());
        out.put("orderNumber", order.orderNumber());
        out.put("status", order.status());
        out.put("totalVnd", order.totalVnd());
        if (order.paymentExpiresAt() != null) {
            out.put("paymentExpiresVietnamTime", VN_TIME.format(order.paymentExpiresAt()));
        }
        if (order.paidAt() != null) {
            out.put("paidVietnamTime", VN_TIME.format(order.paidAt()));
        }
        out.put(
                "items",
                order.items().stream()
                        .map(i -> Map.of("description", i.description(), "unitPriceVnd", i.unitPriceVnd()))
                        .toList());
        return out;
    }

    /** Một dòng trong lịch sử đơn — đủ để khách chọn, không đủ để chiếm cả prompt. */
    private static Map<String, Object> describeBrief(OrderSummary order) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("orderId", order.orderId());
        out.put("orderNumber", order.orderNumber());
        out.put("status", order.status());
        out.put("totalVnd", order.totalVnd());
        out.put("ticketCount", order.items().size());
        if (order.paidAt() != null) {
            out.put("paidVietnamTime", VN_TIME.format(order.paidAt()));
        } else if (order.paymentExpiresAt() != null) {
            out.put("paymentExpiresVietnamTime", VN_TIME.format(order.paymentExpiresAt()));
        }
        return out;
    }

    /** "thien.lu@gmail.com" → "th***@gmail.com". Null hoặc không có @ thì trả về null. */
    static String maskEmail(String email) {
        if (email == null || email.isBlank()) {
            return null;
        }
        int at = email.indexOf('@');
        if (at <= 0) {
            return null;
        }
        String local = email.substring(0, at);
        String kept = local.substring(0, Math.min(2, local.length()));
        return kept + "***" + email.substring(at);
    }

    /** "0912345678" → "09*****678". Giữ đầu và đuôi vì đó là phần khách nhớ. */
    static String maskPhone(String phone) {
        if (phone == null || phone.isBlank()) {
            return null;
        }
        String digits = phone.replaceAll("[^0-9+]", "");
        if (digits.length() < 6) {
            return "***";
        }
        return digits.substring(0, 2) + "*".repeat(digits.length() - 5) + digits.substring(digits.length() - 3);
    }

    private static UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private String write(Map<String, Object> payload) {
        try {
            return json.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Không tuần tự hoá được kết quả tool", e);
        }
    }
}
