// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.aichatbox.application.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexaticket.aichatbox.application.AiChatboxErrorCode;
import com.nexaticket.aichatbox.application.booking.ChatBookingFlow;
import com.nexaticket.aichatbox.application.handoff.HandoffUseCase;
import com.nexaticket.aichatbox.application.handoff.SupportCaseUseCase;
import com.nexaticket.aichatbox.domain.model.ActionCard;
import com.nexaticket.aichatbox.domain.model.ChatRole;
import com.nexaticket.aichatbox.domain.model.EventRef;
import com.nexaticket.aichatbox.domain.model.Exchange;
import com.nexaticket.aichatbox.domain.model.Handoff;
import com.nexaticket.aichatbox.domain.model.HandoffTrigger;
import com.nexaticket.aichatbox.domain.model.IncidentKind;
import com.nexaticket.aichatbox.domain.model.KnowledgeChunk;
import com.nexaticket.aichatbox.domain.model.ToolInvocation;
import com.nexaticket.aichatbox.domain.model.ToolOutcome;
import com.nexaticket.aichatbox.domain.port.ChatHistoryPort;
import com.nexaticket.aichatbox.domain.port.EmbeddingPort;
import com.nexaticket.aichatbox.domain.port.LlmProviderPort;
import com.nexaticket.aichatbox.domain.port.LlmUnavailableException;
import com.nexaticket.aichatbox.domain.port.RemoteCallException;
import com.nexaticket.aichatbox.domain.port.SessionNotOwnedException;
import com.nexaticket.aichatbox.domain.port.VectorStorePort;
import com.nexaticket.platform.web.error.ApiException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Agent hỗ trợ khách hàng — vòng ReAct.
 *
 * <p>Vòng lặp nằm ở đây chứ không nằm trong adapter LLM, vì những gì nó quyết định đều là quyết
 * định nghiệp vụ: lặp bao nhiêu lần thì dừng, tool nào được phép chạy, hỏng thì nói gì với khách.
 * Giao chúng cho "tool runner" dựng sẵn của SDK nghĩa là không test được nếu không gọi API thật.
 *
 * <h2>Ba điều tuyệt đối không nhường cho mô hình</h2>
 *
 * <ol>
 *   <li><b>Danh tính.</b> {@code userId} đến từ JWT đã xác thực, không bao giờ từ câu chữ của
 *       khách hay từ tham số mô hình sinh ra.
 *   <li><b>Phân quyền.</b> Không có bước nào ở đây kiểm "đơn này có phải của khách không" — việc
 *       đó do ordering-service làm, vì token đi kèm là của chính khách. Xem {@code
 *       OrderingClientPort}.
 *   <li><b>Điểm dừng.</b> {@code maxToolIterations} là chốt chặn cứng. Mỗi vòng là một lần gọi API
 *       có tính tiền, và một mô hình gọi tool lòng vòng sẽ chạy tới khi hết hạn mức.
 * </ol>
 *
 * <h2>Tool điều khiển được xử lý ở đây, không ở dispatcher</h2>
 *
 * <p>{@code escalateToHuman}, {@code requestTicketRefund}, {@code reportIncident} đổi trạng thái
 * của chính cuộc hội thoại — chúng cần phiên và người dùng, hai thứ dispatcher cố ý không biết. Và
 * khi một trong chúng mở được phiếu thì lượt kết thúc ngay: mọi kết quả tra cứu thêm đều đi vào
 * một câu trả lời sẽ không bao giờ được gửi. Riêng hoàn vé bị <i>từ chối</i> theo chính sách thì
 * không kết thúc lượt: đó là dữ liệu cho mô hình nói lại với khách, như mọi kết quả tool khác.
 */
@Service
public class CustomerSupportAgentUseCase {

    private static final Logger log = LoggerFactory.getLogger(CustomerSupportAgentUseCase.class);

    private final ChatHistoryPort history;
    private final EmbeddingPort embeddings;
    private final VectorStorePort knowledge;
    private final LlmProviderPort llm;
    private final ToolDispatcher tools;
    private final HandoffUseCase handoffs;
    private final SupportCaseUseCase supportCases;
    private final AgentProperties properties;
    private final AgentMetrics metrics;
    private final ObjectMapper json;
    /** Luồng đặt vé bằng chip — {@code null} ở các test chỉ thử vòng ReAct. */
    private final ChatBookingFlow bookingFlow;

    /**
     * Đoạn tri thức chỉ được trích nguyên văn làm câu trả lời khi nó THẬT gần câu hỏi — chặt hơn ngưỡng đưa
     * vào prompt: đưa thừa một đoạn vào prompt thì mô hình tự bỏ qua, còn trích sai đoạn thì khách đọc
     * một câu trả lời lạc đề. Đo được: "chính sách hoàn vé" ↔ đoạn hoàn vé = 0,31.
     */
    private static final double KNOWLEDGE_FALLBACK_MAX_DISTANCE = 0.4;

    /** Tra cứu trước khi hỏi mô hình — xem TurnPrefetch. */
    private final TurnPrefetch prefetch;

    public CustomerSupportAgentUseCase(
            ChatHistoryPort history,
            EmbeddingPort embeddings,
            VectorStorePort knowledge,
            LlmProviderPort llm,
            ToolDispatcher tools,
            HandoffUseCase handoffs,
            SupportCaseUseCase supportCases,
            AgentProperties properties,
            AgentMetrics metrics,
            ObjectMapper json) {
        this(history, embeddings, knowledge, llm, tools, handoffs, supportCases, properties, metrics, json, null);
    }

    @Autowired
    public CustomerSupportAgentUseCase(
            ChatHistoryPort history,
            EmbeddingPort embeddings,
            VectorStorePort knowledge,
            LlmProviderPort llm,
            ToolDispatcher tools,
            HandoffUseCase handoffs,
            SupportCaseUseCase supportCases,
            AgentProperties properties,
            AgentMetrics metrics,
            ObjectMapper json,
            ChatBookingFlow bookingFlow) {
        this.bookingFlow = bookingFlow;
        this.prefetch = new TurnPrefetch(tools, java.time.Clock.systemUTC());
        this.history = history;
        this.embeddings = embeddings;
        this.knowledge = knowledge;
        this.llm = llm;
        this.tools = tools;
        this.handoffs = handoffs;
        this.supportCases = supportCases;
        this.properties = properties;
        this.metrics = metrics;
        this.json = json;
    }

    /**
     * @param sessionId phiên do client gửi lên — <b>dữ liệu chưa tin được</b>, được kiểm chủ sở hữu
     *     ở bước đầu tiên
     * @param userId lấy từ JWT đã xác thực
     */
    /**
     * Trợ lý KHÔNG dùng được thì chuyển thẳng cho người thật, thay vì trả 503 cho khách.
     *
     * <p>Trước đây nhánh này kết thúc bằng {@code ASSISTANT_UNAVAILABLE} và không để lại dấu vết nào:
     * câu hỏi KHÔNG được lưu (lịch sử chỉ ghi sau khi mô hình trả lời xong — xem {@code appendTurn}
     * bên dưới), nên phiên chat không tồn tại, nút "gặp nhân viên" trả 404 vì không có phiên để mở
     * phiếu, và bàn hỗ trợ không bao giờ biết có người vừa hỏi. Khách gặp một cánh cửa đóng, không
     * phải một hàng chờ.
     *
     * <p>Nay: ghi câu hỏi, mở phiếu, trả lời bình thường. Khách thấy "đã chuyển cho nhân viên", người
     * trực thấy phiếu kèm câu hỏi và tên người hỏi. Hệ thống không có trợ lý vẫn là một hệ thống hỗ
     * trợ khách hàng chạy được — chỉ chậm hơn.
     *
     * <p>Bắt theo MÃ LỖI, không theo kiểu ngoại lệ: {@code ask()} đã dịch
     * {@code LlmUnavailableException} thành {@code ApiException} trước khi ném, và bắt lại
     * {@code ApiException} chung chung sẽ nuốt cả những lỗi phải nổi lên (phiên không thuộc về
     * người gọi, tham số sai).
     */
    public AgentReply executeAgentProcess(UUID sessionId, UUID userId, String userQuery) {
        try {
            return runAgent(sessionId, userId, userQuery);
        } catch (ApiException e) {
            if (e.errorCode() != AiChatboxErrorCode.ASSISTANT_UNAVAILABLE) {
                throw e;
            }
            log.warn("Trợ lý không dùng được — chuyển phiên {} cho nhân viên hỗ trợ", sessionId);
            history.append(sessionId, userId, ChatRole.USER, userQuery);
            handoffs.escalate(
                    sessionId,
                    userId,
                    HandoffTrigger.ASSISTANT_UNAVAILABLE,
                    "Trợ lý không dùng được — chuyển thẳng cho nhân viên",
                    userQuery);
            return new AgentReply(sessionId, SupportAgentPrompts.assistantUnavailableMessage(), List.of());
        }
    }

    private AgentReply runAgent(UUID sessionId, UUID userId, String userQuery) {
        // Bước 1 — lịch sử. Đặt trước mọi thứ khác vì nó cũng là bước kiểm quyền: hỏi lịch sử của
        // một phiên không phải của mình thì dừng ngay, trước khi tiêu một đồng nào cho embedding
        // hay cho mô hình.
        List<Exchange> transcript;
        try {
            transcript = new ArrayList<>(history.recentTurns(sessionId, userId, properties.historyTurns()));
        } catch (SessionNotOwnedException e) {
            throw new ApiException(AiChatboxErrorCode.CHAT_SESSION_NOT_FOUND, "Không tìm thấy phiên chat");
        }
        // Lịch sử lưu NGUYÊN VĂN chữ khách gõ (màn hình hai phía phải thấy đúng chữ ấy), nên thoát lúc
        // đọc: không thì một thẻ <tai_lieu> khách gõ ở lượt trước quay lại prompt ở mọi lượt sau
        // (R-24). Lời trợ lý và nhân viên không thuộc mô hình đe doạ này.
        transcript.replaceAll(exchange -> exchange instanceof Exchange.UserSaid said
                ? new Exchange.UserSaid(SupportAgentPrompts.neutralizeMarkup(said.text()))
                : exchange);

        // Bước 1b — người thật đang cầm cuộc hội thoại?
        //
        // Đặt TRƯỚC mọi thứ tốn tiền, và trước cả phát hiện ý định: khi đã có phiếu mở thì không
        // có nhánh nào bên dưới còn đúng. Trợ lý trả lời xen vào giữa nghĩa là khách nhận hai câu
        // trả lời khác nhau cho cùng một câu hỏi và không biết tin câu nào.
        if (handoffs.openFor(sessionId).isPresent()) {
            // Ghi lời khách, KHÔNG ghi câu báo đang chờ — và sự bất đối xứng đó là có chủ đích.
            //
            // `handoffOpenedMessage` được lưu (xem escalate) vì nó đánh dấu một SỰ KIỆN trong hội
            // thoại: từ đây người thật tiếp quản. Câu báo đang chờ thì không đánh dấu gì — nó là
            // một lời xác nhận lặp lại, và lưu nó nghĩa là người trực mở phiếu ra đọc phải lội qua
            // năm dòng "bạn chờ giúp mình một chút nhé" để tìm ba câu khách thật sự nói. Đúng chỗ
            // cần đọc nhanh nhất thì lại nhiều nhiễu nhất.
            //
            // Cái giá: hội thoại của khách có những lượt không kèm trả lời. Giao diện đã nói ra
            // điều đó bằng dải "đang chờ nhân viên hỗ trợ" (xem SupportChat), nên nó không gây bối
            // rối — nhưng nó là một đánh đổi, không phải một thiếu sót.
            history.append(sessionId, userId, ChatRole.USER, userQuery);
            return new AgentReply(sessionId, SupportAgentPrompts.waitingForAgentMessage(), List.of());
        }

        // Bước 1c — khách nói thẳng là muốn gặp người.
        //
        // Không hỏi mô hình cho việc này: xem HandoffIntent. Cắt trọn một lượt gọi API, và không
        // bắt một người đang bực phải chờ thêm một lượt suy luận để nhận đúng thứ họ vừa yêu cầu.
        if (HandoffIntent.isExplicitRequest(userQuery)) {
            return escalate(sessionId, userId, userQuery, HandoffTrigger.CUSTOMER_REQUEST, "Khách yêu cầu gặp người");
        }

        // Bước 1d — đặt vé bằng chip: "cho mình 2 vé …", khách bấm chip suất/khu/số vé, "mình thanh
        // toán chưa". Không hỏi mô hình — xem ChatBookingFlow: mỗi bước là một tra cứu có đáp án duy
        // nhất, và mô hình 7B làm sai đúng những bước ấy. Câu không thuộc luồng thì đi tiếp như cũ.
        if (bookingFlow != null) {
            Optional<ChatBookingFlow.Turn> booking = bookingFlow.handle(sessionId, userId, userQuery);
            if (booking.isPresent()) {
                history.appendTurn(
                        sessionId,
                        userId,
                        userQuery,
                        ChatRole.ASSISTANT,
                        booking.get().answer());
                return new AgentReply(
                        sessionId,
                        booking.get().answer(),
                        List.of(),
                        booking.get().card());
            }
        }

        // Bước 2 — RAG.
        List<KnowledgeChunk> context = retrieve(userQuery);

        // Bước 3 — ghép prompt. Ngữ cảnh đi vào MESSAGE, không vào prompt hệ thống: prompt hệ
        // thống là phần được cache giữa mọi request, và một đoạn RAG khác nhau mỗi lượt sẽ phá
        // cache đó mà không để lại dấu vết nào ngoài hoá đơn.
        // Mốc ranh giới: mọi thứ trước đây là hội thoại ĐÃ CÓ; từ đây là lượt này. Các chốt chặn chỉ được
        // coi phần trước mốc là nguồn — bản nháp bị trả lại cũng nằm trong transcript, và nó không được
        // tự làm nguồn cho chính lời bịa của nó.
        // Bước 2b — tra trước những gì code tra được chắc chắn (sự kiện được nhắc tên, thành phố/thời gian,
        // đơn hàng). Mô hình 7B hay bỏ qua tool rồi trả lời từ trí nhớ; dữ liệu có sẵn trong tin nhắn thì
        // nó chỉ còn việc diễn đạt lại. Xem TurnPrefetch.
        TurnPrefetch.Prefetched pre = prefetch.run(new TurnContext(sessionId, userId), userQuery);
        // Khách đang đặt vé dở thì mô hình phải biết — câu hỏi xen ngang ("vé VIP giá bao nhiêu?") mới trả lời
        // đúng sự kiện đang nói tới, và biết mời khách quay lại đặt vé thay vì tự lập đề xuất mới.
        String bookingNote = bookingContextNote(sessionId, userId);
        String prefetchedBlock = bookingNote == null
                ? pre.block()
                : (pre.block() == null || pre.block().isBlank() ? bookingNote : pre.block() + "\n" + bookingNote);
        final int turnStart = transcript.size();
        transcript.add(
                new Exchange.UserSaid(SupportAgentPrompts.userMessageWithContext(userQuery, context, prefetchedBlock)));

        // Bước 4 — vòng ReAct.
        Set<String> toolsUsed = new LinkedHashSet<>();
        // Mọi kết quả tool của lượt, gộp qua các vòng: AnswerGrounding cần đọc chúng để biết câu
        // trả lời có nguồn hay không. Giữ riêng khỏi `transcript` vì transcript là thứ gửi cho mô
        // hình, còn đây là thứ ta tự kiểm.
        List<ToolOutcome> allOutcomes = new ArrayList<>();
        // Sự kiện tra được trong lượt này, theo slug. Dùng để gắn đường dẫn mua vé vào câu trả lời —
        // xem SupportAgentPrompts.withTicketLinks.
        Map<String, EventRef> eventRefs = new LinkedHashMap<>();
        allOutcomes.addAll(pre.outcomes());
        toolsUsed.addAll(pre.toolsUsed());
        for (EventRef ref : pre.events()) {
            eventRefs.putIfAbsent(ref.slug(), ref);
        }
        Map<String, String> prefetchedTools = new java.util.HashMap<>();
        for (int i = 0; i < pre.outcomes().size(); i++) {
            prefetchedTools.put(pre.outcomes().get(i).callId(), pre.toolsUsed().get(i));
        }
        String knowledgeText = SupportAgentPrompts.knowledgeText(context) + "\n" + prefetchedBlock;
        boolean english = TurnPrefetch.looksEnglish(userQuery);
        // Thẻ hành động CUỐI CÙNG của lượt: mô hình gọi proposeBooking hai lần thì đề xuất sau đã thay
        // đề xuất trước (1.2), và thẻ phải là của đề xuất còn sống.
        ActionCard action = null;
        String answer = null;
        // Đếm vòng ĐÃ BẮT ĐẦU, ghi trong `finally`: lượt kết thúc sớm bằng tool điều khiển (return
        // giữa vòng) hay bằng ngoại lệ trước đây không được ghi, nên phân bố số vòng thiếu đúng những
        // lượt đắt nhất.
        int roundsStarted = 0;
        // Một lượt sửa cho câu hỏng hình dạng (AnswerShapeGuard): ô trống, chữ Hán, sự kiện chưa tra.
        // Lượt sửa được cộng thêm vào trần vòng — câu hỏng tới ở vòng cuối vẫn có cơ hội sửa.
        int correctionsLeft = 1;
        int maxRounds = properties.maxToolIterations();
        try {
            for (int round = 0; round < maxRounds && answer == null; round++) {
                roundsStarted++;
                LlmProviderPort.LlmTurn turn = ask(transcript);
                switch (turn) {
                        // Gỡ dấu phân đoạn nội bộ TRƯỚC khi câu trả lời đi đâu cả — trước khi lưu, trước
                        // khi trả về. Lọc ở chỗ khác thì bản đã lưu vẫn còn dấu, và lượt sau mô hình đọc
                        // lại lịch sử rồi học rằng viết như vậy là được.
                    case LlmProviderPort.LlmTurn.Answer a -> {
                        String cleaned = SupportAgentPrompts.normalizeVoice(
                                SupportAgentPrompts.stripInternalMarkers(a.text()), english);
                        // Rỗng sau khi gỡ nghĩa là mô hình chỉ trả về đúng mấy cái dấu phân đoạn. Coi
                        // như CHƯA có câu trả lời: vòng sau thử lại, hết vòng thì chuyển người thật.
                        // Gán chuỗi rỗng ở đây thì khách nhận một bong bóng trống, tệ hơn hẳn.
                        answer = cleaned == null || cleaned.isBlank() ? null : cleaned;
                        if (answer != null) {
                            AnswerShapeGuard.Verdict shape = AnswerShapeGuard.check(
                                    answer,
                                    userQuery,
                                    allOutcomes,
                                    transcript.subList(0, turnStart),
                                    transcript.subList(turnStart, transcript.size()),
                                    new AnswerShapeGuard.Sources(knowledgeText, prefetchedTools, !context.isEmpty()));
                            if (shape instanceof AnswerShapeGuard.Rejected rejected) {
                                // Không log nguyên câu: có thể chứa dữ liệu khách.
                                log.warn(
                                        "Câu trả lời hỏng hình dạng ở phiên {}: {} ({})",
                                        sessionId,
                                        rejected.reason(),
                                        correctionsLeft > 0 ? "trả lại cho mô hình sửa" : "thay bằng câu an toàn");
                                // Nguyên câu chỉ ở DEBUG (máy dev): cần nó để biết vì sao mô hình hỏng.
                                log.debug("Câu bị từ chối ({}): {}", rejected.reason(), answer);
                                metrics.recordAnswerShapeRejected(
                                        rejected.reason(), correctionsLeft > 0 ? "retried" : "replaced");
                                if (correctionsLeft > 0) {
                                    correctionsLeft--;
                                    maxRounds++;
                                    transcript.add(new Exchange.AssistantSaid(answer));
                                    transcript.add(new Exchange.UserSaid(rejected.correction()));
                                    answer = null;
                                } else {
                                    // Đã tra ra sự kiện mà câu viết vẫn hỏng: đưa danh sách sự kiện thật (đường
                                    // dẫn gắn ở dưới) thay vì "chưa trả lời chắc được" kèm ba đường dẫn — hai
                                    // thông điệp trái nhau mà khách từng nhận.
                                    // Thứ tự: sự kiện đã tra ra → kết luận "không có" đã tra chắc → đoạn tri thức
                                    // chính thức → câu xin lỗi chung. Ba nguồn đầu là dữ liệu thật của lượt này.
                                    boolean proposal = AnswerShapeGuard.UNBACKED_PROPOSAL.equals(rejected.reason());
                                    if (!eventRefs.isEmpty() && !proposal) {
                                        answer = SupportAgentPrompts.foundEventsFallback(english);
                                    } else if (pre.emptySearchNote() != null && !proposal) {
                                        answer = pre.emptySearchNote();
                                    } else if (!context.isEmpty()
                                            && context.get(0).distance() <= KNOWLEDGE_FALLBACK_MAX_DISTANCE
                                            && !proposal) {
                                        answer = SupportAgentPrompts.knowledgeFallback(context.get(0));
                                    } else {
                                        answer = SupportAgentPrompts.unverifiedAnswerMessage(rejected.reason());
                                    }
                                }
                            }
                        }
                    }
                    case LlmProviderPort.LlmTurn.ToolRequest request -> {
                        transcript.add(new Exchange.AssistantRequestedTools(request.calls(), request.providerEcho()));
                        List<ToolOutcome> outcomes =
                                new ArrayList<>(request.calls().size());
                        for (ToolInvocation call : request.calls()) {
                            toolsUsed.add(call.toolName());

                            if (SupportAgentTools.CONTROL_TOOLS.contains(call.toolName())) {
                                // Tool điều khiển: hoặc kết thúc lượt bằng một phiếu, hoặc trả về một
                                // kết quả cho mô hình đọc tiếp (hoàn vé bị từ chối theo chính sách,
                                // thiếu tham số). Khi đã mở phiếu thì không chạy nốt những tool còn lại.
                                ControlResult control =
                                        handleControlTool(sessionId, userId, userQuery, call, toolsUsed);
                                if (control.reply() != null) {
                                    return control.reply();
                                }
                                outcomes.add(control.outcome());
                                continue;
                            }

                            ToolDispatcher.DispatchResult result =
                                    tools.dispatch(new TurnContext(sessionId, userId), call);
                            outcomes.add(result.outcome());
                            if (result.action() != null) {
                                action = result.action();
                            }
                            // Gom sự kiện tra được, theo slug để không trùng khi mô hình gọi findEvents
                            // rồi getEventDetails trên cùng một sự kiện. LinkedHashMap giữ thứ tự tìm
                            // thấy — sự kiện khớp nhất đứng đầu, và đó là thứ tự khách nên thấy.
                            for (EventRef ref : result.events()) {
                                eventRefs.putIfAbsent(ref.slug(), ref);
                            }
                        }
                        // MỘT mục cho TẤT CẢ kết quả. Tách ra thì request kế tiếp thiếu kết quả cho
                        // một lời gọi đã có, và mô hình học được rằng gọi song song không được đáp ứng.
                        allOutcomes.addAll(outcomes);
                        transcript.add(new Exchange.ToolsReturned(outcomes));
                    }
                }
            }
        } finally {
            metrics.recordRounds(roundsStarted);
        }

        if (answer == null) {
            // Hết vòng mà chưa có câu trả lời — đây ĐÚNG là định nghĩa của "độ tin cậy thấp", nên
            // nó chuyển sang người thật chứ không còn chỉ xin lỗi rồi bỏ đó. Dòng WARN vẫn giữ: lặp
            // trần thường xuyên nghĩa là mô tả tool đang mơ hồ, và đó là việc phải sửa ở đây chứ
            // không phải việc đẩy sang bàn hỗ trợ.
            log.warn(
                    "Agent hết {} vòng mà chưa trả lời (phiên {}), tool đã gọi: {}",
                    properties.maxToolIterations(),
                    sessionId,
                    toolsUsed);
            return escalate(
                    sessionId,
                    userId,
                    userQuery,
                    HandoffTrigger.LOW_CONFIDENCE,
                    "Trợ lý tra cứu nhiều lần mà vẫn chưa trả lời được");
        }

        // Bước 5 — chốt chặn nguồn.
        //
        // Tra danh mục không ra sự kiện nào mà câu trả lời vẫn có ngày diễn hoặc giá vé thì con số
        // ấy đến từ bộ nhớ của mô hình, không từ NexaTicket. Xem AnswerGrounding: nó thay bằng câu
        // nói thật. Đặt TRƯỚC bước lưu, nếu không hội thoại giữ lại câu bịa và lượt sau mô hình đọc
        // lại chính nó như thể đó là dữ liệu đã xác nhận.
        String grounded = AnswerGrounding.enforce(answer, allOutcomes, context.isEmpty());
        if (!grounded.equals(answer)) {
            log.warn(
                    "Chặn câu trả lời không có nguồn ở phiên {} — tra danh mục không ra gì mà câu trả lời vẫn có ngày/giá",
                    sessionId);
        }

        // Gắn đường dẫn mua vé SAU chốt chặn nguồn, không phải trước.
        //
        // Thứ tự này quan trọng: câu trả lời bị chặn vì bịa thì nó đã được thay bằng câu "chưa thấy
        // sự kiện này", và gắn link vào đó là tự mâu thuẫn. Còn chốt chặn chỉ nổ khi KHÔNG tra được
        // sự kiện nào, nên lúc nó nổ thì cũng chẳng có đường dẫn nào để gắn.
        // Chốt chặn thứ hai (1.9): số đơn phải có nguồn, "đã đặt" phải có đơn thật. Chạy TRƯỚC khi
        // lưu — câu bị chặn không vào lịch sử, để lượt sau mô hình không đọc lại lời bịa như dữ liệu.
        // Thẻ đề xuất của lượt (nếu có) giữ nguyên: thẻ là thật, chỉ lời là bịa.
        String checked = grounded;
        BookingClaimGuard.Verdict verdict =
                BookingClaimGuard.check(grounded, allOutcomes, transcript.subList(0, turnStart));
        if (verdict instanceof BookingClaimGuard.Blocked blocked) {
            boolean proposedThisTurn = allOutcomes.stream()
                    .anyMatch(o ->
                            !o.failed() && o.payload() != null && o.payload().contains("\"proposed\":true"));
            // Không log nguyên câu: có thể chứa dữ liệu khách, và lời bịa là nhiễu trong log.
            log.warn(
                    "Chặn câu trả lời khẳng định giao dịch không có đơn thật ở phiên {}: {}",
                    sessionId,
                    blocked.reason());
            metrics.recordBookingClaimBlocked(blocked.reason());
            checked = SupportAgentPrompts.noOrderYetMessage(proposedThisTurn);
        }

        String withLinks = SupportAgentPrompts.withTicketLinks(checked, eventRefs.values());

        // Bước 6 — lưu. Lưu câu hỏi GỐC, không lưu bản đã ghép ngữ cảnh RAG: ngữ cảnh là thứ dựng
        // lại được và khác nhau mỗi lượt, còn lưu nó nghĩa là lượt sau đọc lại ngữ cảnh cũ như thể
        // khách đã nói ra.
        //
        // Một lệnh cho cả lượt, không phải hai: hỏng ở giữa để lại một câu hỏi không có câu trả
        // lời, và lượt sau mô hình đọc lại hội thoại ấy như thể khách đã bị bỏ qua.
        history.appendTurn(sessionId, userId, userQuery, ChatRole.ASSISTANT, withLinks);
        // Trả lời xong câu hỏi xen ngang mà khách còn đang đặt vé dở: gắn lại chip của bước đang chờ để quay lại
        // bằng một cú bấm. Không ghi đè thẻ mô hình vừa lập (đề xuất mới mới là thứ cần bấm).
        if (action == null) {
            action = resumeCard(sessionId, userId);
        }
        return new AgentReply(sessionId, withLinks, List.copyOf(toolsUsed), action);
    }

    /** Dòng trạng thái đặt vé cho mô hình; {@code null} khi không có gì đang dở hoặc không tra được. */
    private String bookingContextNote(UUID sessionId, UUID userId) {
        if (bookingFlow == null) {
            return null;
        }
        try {
            return bookingFlow
                    .contextNote(sessionId, userId)
                    .map(SupportAgentPrompts::neutralizeMarkup)
                    .orElse(null);
        } catch (RuntimeException e) {
            // Thiếu dòng này chỉ làm mô hình kém ngữ cảnh, không đáng làm hỏng lượt.
            log.warn("Không dựng được trạng thái đặt vé cho phiên {}: {}", sessionId, e.getMessage());
            return null;
        }
    }

    private ActionCard resumeCard(UUID sessionId, UUID userId) {
        if (bookingFlow == null) {
            return null;
        }
        try {
            return bookingFlow.resumeCard(sessionId, userId).orElse(null);
        } catch (RuntimeException e) {
            log.warn("Không dựng được chip quay lại đặt vé cho phiên {}: {}", sessionId, e.getMessage());
            return null;
        }
    }

    /**
     * Kết cục của một tool điều khiển: đúng một trong hai trường khác null.
     *
     * @param reply lượt kết thúc với câu trả lời này (đã mở phiếu, đã ghi hội thoại)
     * @param outcome lượt đi tiếp; mô hình đọc kết quả này ở vòng sau
     */
    private record ControlResult(AgentReply reply, ToolOutcome outcome) {

        static ControlResult ended(AgentReply reply) {
            return new ControlResult(reply, null);
        }

        static ControlResult continued(ToolOutcome outcome) {
            return new ControlResult(null, outcome);
        }
    }

    private ControlResult handleControlTool(
            UUID sessionId, UUID userId, String userQuery, ToolInvocation call, Set<String> toolsUsed) {
        return switch (call.toolName()) {
            case SupportAgentTools.ESCALATE_TO_HUMAN -> ControlResult.ended(
                    escalate(sessionId, userId, userQuery, HandoffTrigger.LOW_CONFIDENCE, reasonOf(call)));
            case SupportAgentTools.REQUEST_TICKET_REFUND -> requestRefund(
                    sessionId, userId, userQuery, call, toolsUsed);
            case SupportAgentTools.REPORT_INCIDENT -> reportIncident(sessionId, userId, userQuery, call, toolsUsed);
            default -> throw new IllegalStateException("Không phải tool điều khiển: " + call.toolName());
        };
    }

    /**
     * Xin hoàn vé.
     *
     * <p>Từ chối theo chính sách là <b>dữ liệu</b>, không phải điểm dừng: mô hình cần đọc lý do để
     * nói lại với khách bằng lời của nó. Mở được phiếu mới là điểm dừng.
     */
    private ControlResult requestRefund(
            UUID sessionId, UUID userId, String userQuery, ToolInvocation call, Set<String> toolsUsed) {
        UUID orderId = parseUuid(call.stringArg("orderId"));
        if (orderId == null) {
            return ControlResult.continued(ToolOutcome.ok(
                    call.callId(),
                    write(Map.of(
                            "opened",
                            false,
                            "reason",
                            "THIẾU MÃ ĐƠN",
                            "hint",
                            "Gọi getCustomerProfileAndHistory để khách chọn đơn, rồi gọi lại với orderId."))));
        }
        SupportCaseUseCase.RefundOutcome outcome;
        try {
            outcome = supportCases.requestRefund(sessionId, userId, orderId, call.stringArg("reason"), userQuery);
        } catch (RemoteCallException e) {
            log.warn("Không xét được hoàn vé cho đơn {}: {}", orderId, e.getMessage());
            return ControlResult.continued(ToolOutcome.error(
                    call.callId(),
                    "Hệ thống đơn hàng tạm thời không phản hồi nên chưa xét được yêu cầu hoàn vé. "
                            + "Mời khách thử lại sau ít phút — ĐỪNG nói là không được hoàn."));
        }
        return switch (outcome) {
            case SupportCaseUseCase.RefundOutcome.Denied denied -> ControlResult.continued(ToolOutcome.ok(
                    call.callId(),
                    write(Map.of("opened", false, "refundable", false, "reason", denied.explanation()))));
            case SupportCaseUseCase.RefundOutcome.Opened opened -> ControlResult.ended(new AgentReply(
                    sessionId,
                    SupportAgentPrompts.refundRequestOpenedMessage(opened.orderNumber()),
                    List.copyOf(toolsUsed)));
        };
    }

    /**
     * Báo sự cố.
     *
     * <p>Thiếu loại hay thiếu mô tả thì không mở phiếu mà trả về hướng dẫn: một phiếu "sự cố khác:
     * (trống)" là phiếu người trực phải mở ra hỏi lại từ đầu. Loại cần đơn mà không có mã đơn thì
     * cũng vậy — người trực không có gì để tra.
     */
    private ControlResult reportIncident(
            UUID sessionId, UUID userId, String userQuery, ToolInvocation call, Set<String> toolsUsed) {
        Optional<IncidentKind> kind = IncidentKind.parse(call.stringArg("kind"));
        String description = call.stringArg("description");
        UUID orderId = parseUuid(call.stringArg("orderId"));

        if (kind.isEmpty()) {
            return ControlResult.continued(ToolOutcome.ok(
                    call.callId(),
                    write(Map.of(
                            "opened",
                            false,
                            "reason",
                            "LOẠI SỰ CỐ KHÔNG HỢP LỆ",
                            "hint",
                            "kind phải là một trong: TICKET_NOT_RECEIVED, PAYMENT_NOT_CONFIRMED, "
                                    + "QR_NOT_SCANNABLE, WRONG_TICKET_DETAILS, EVENT_CHANGED, OTHER."))));
        }
        if (description == null || description.isBlank()) {
            return ControlResult.continued(ToolOutcome.ok(
                    call.callId(),
                    write(Map.of(
                            "opened",
                            false,
                            "reason",
                            "THIẾU MÔ TẢ",
                            "hint",
                            "Hỏi khách chuyện gì xảy ra và lúc nào, rồi gọi lại với description."))));
        }
        if (kind.get().needsOrder() && orderId == null) {
            return ControlResult.continued(ToolOutcome.ok(
                    call.callId(),
                    write(Map.of(
                            "opened",
                            false,
                            "reason",
                            "SỰ CỐ NÀY CẦN MÃ ĐƠN",
                            "hint",
                            "Gọi getCustomerProfileAndHistory để khách chọn đơn, rồi gọi lại với orderId."))));
        }

        Handoff opened = supportCases.reportIncident(sessionId, userId, kind.get(), description, orderId, userQuery);
        // Câu báo đã được SupportCaseUseCase ghi vào hội thoại; ở đây trả về đúng câu ấy. Số đơn
        // đọc lại từ chi tiết phiếu vì chính use case kia mới tra được nó bằng token của khách.
        String orderNumber = opened.details() == null ? null : extractOrderNumber(opened.details());
        return ControlResult.ended(new AgentReply(
                sessionId, SupportAgentPrompts.incidentOpenedMessage(kind.get(), orderNumber), List.copyOf(toolsUsed)));
    }

    /** Đọc {@code orderNumber} từ JSON chi tiết phiếu mà không cần kiểu riêng cho nó. */
    private String extractOrderNumber(String details) {
        try {
            var node = json.readTree(details).get("orderNumber");
            return node == null || node.isNull() ? null : node.asText();
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    /**
     * Mở phiếu, ghi cả hai lượt vào hội thoại, trả câu báo cho khách.
     *
     * <p>Lượt của khách vẫn được ghi: người trực phải đọc được chính câu khiến khách phải nhờ tới
     * mình. Bỏ nó đi thì câu đầu tiên của cuộc hỗ trợ sẽ là "anh/chị cần gì ạ" — đúng câu khách
     * vừa gõ xong.
     *
     * <p>Cả ba lệnh ghi đi trong MỘT transaction của {@code HandoffUseCase}, và lượt chat được ghi
     * trước phiếu. Lý do nằm ở khoá ngoại {@code chat_handoffs.session_id} — xem
     * {@link HandoffUseCase#escalateWithTurn}.
     */
    private AgentReply escalate(UUID sessionId, UUID userId, String userQuery, HandoffTrigger trigger, String reason) {
        String answer = SupportAgentPrompts.handoffOpenedMessage();
        handoffs.escalateWithTurn(sessionId, userId, trigger, reason, userQuery, answer);
        return new AgentReply(sessionId, answer, List.of(SupportAgentTools.ESCALATE_TO_HUMAN));
    }

    /** Mô hình có thể bỏ trống tham số. Một phiếu không có lý do vẫn hơn một lượt chat vỡ. */
    private static String reasonOf(ToolInvocation escalation) {
        String reason = escalation.stringArg("reason");
        return reason == null || reason.isBlank() ? "Trợ lý không xử lý được yêu cầu này" : reason;
    }

    private LlmProviderPort.LlmTurn ask(List<Exchange> transcript) {
        try {
            return metrics.recordLlmCall(() -> llm.complete(new LlmProviderPort.LlmRequest(
                    SupportAgentPrompts.systemPrompt(), transcript, SupportAgentTools.all())));
        } catch (LlmUnavailableException e) {
            // 503, không phải 500: nhà cung cấp quá tải là chuyện tạm thời và client nên hiện
            // "thử lại" chứ không phải "đã có lỗi xảy ra".
            throw new ApiException(
                    AiChatboxErrorCode.ASSISTANT_UNAVAILABLE, "Trợ lý đang bận, bạn thử lại sau ít phút nhé");
        }
    }

    /**
     * Tìm ngữ cảnh, rồi <b>cắt theo ngưỡng</b>.
     *
     * <p>pgvector luôn trả đủ {@code topK} kết quả kể cả khi kho tri thức không có gì dính tới câu
     * hỏi — "gần nhất" trong một kho toàn nội dung lạc đề vẫn là lạc đề. Không cắt thì những đoạn
     * đó đi thẳng vào prompt và trở thành nguyên liệu để mô hình dựng một câu trả lời nghe hợp lý.
     *
     * <p>Hỏng thì trả rỗng, không ném: mất RAG nghĩa là agent kém thông tin, chứ không phải hỏng.
     * Nó vẫn tra được đơn hàng — thứ mà khách hỏi nhiều nhất.
     */
    private List<KnowledgeChunk> retrieve(String question) {
        try {
            float[] embedding = embeddings.embedQuery(question);
            // Phạm vi null = CHỈ tri thức chung của nền tảng. Khung chat hỗ trợ không mang ngữ
            // cảnh sự kiện nào, nên tìm trên cả kho là mời quy định của một sự kiện bất kỳ đi vào
            // câu trả lời cho khách đang hỏi về sự kiện khác. Quy định theo sự kiện có đường
            // riêng và chính xác: tool getEventRules.
            return knowledge.searchSimilar(embedding, null, properties.retrievalTopK()).stream()
                    .filter(chunk -> chunk.distance() <= properties.maxRetrievalDistance())
                    .toList();
        } catch (RuntimeException e) {
            log.warn("Không lấy được ngữ cảnh RAG, trả lời không kèm tri thức nền", e);
            return List.of();
        }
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
