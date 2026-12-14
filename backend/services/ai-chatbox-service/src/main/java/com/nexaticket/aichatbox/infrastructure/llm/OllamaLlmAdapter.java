// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.aichatbox.infrastructure.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexaticket.aichatbox.domain.model.Exchange;
import com.nexaticket.aichatbox.domain.model.ToolInvocation;
import com.nexaticket.aichatbox.domain.model.ToolOutcome;
import com.nexaticket.aichatbox.domain.model.ToolSpec;
import com.nexaticket.aichatbox.domain.port.LlmProviderPort;
import com.nexaticket.aichatbox.domain.port.LlmUnavailableException;
import com.nexaticket.aichatbox.infrastructure.http.PooledHttpFactory;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Mô hình chạy trên hạ tầng của chính mình, qua Ollama.
 *
 * <p>Không có SDK: Ollama là một API HTTP/JSON nhỏ, và kéo về một thư viện client cho bốn trường
 * JSON là thêm một thứ phải nâng cấp. Đổi lại, phần dịch qua lại nằm ngay ở đây và đọc được.
 *
 * <h2>Ba chỗ khác Anthropic mà vòng ReAct không được thấy</h2>
 *
 * <ol>
 *   <li><b>Không có {@code providerEcho}.</b> Ollama không trả khối suy luận cần gửi lại nguyên
 *       vẹn, nên lượt gọi tool dựng lại được đầy đủ từ {@code calls}. Ta vẫn điền
 *       {@code providerEcho} bằng chính danh sách message đã dựng — hợp đồng của
 *       {@code Exchange.AssistantRequestedTools} đòi một giá trị, và để {@code null} thì vòng sau
 *       không phân biệt được "không có" với "đánh rơi".
 *   <li><b>Không có {@code callId}.</b> Ollama ghép kết quả tool theo <b>thứ tự</b>, không theo id.
 *       Ta tự sinh id để phần còn lại của hệ thống không phải biết điều đó, rồi bỏ id đi lúc gửi.
 *   <li><b>Tham số có thể thiếu.</b> Mô hình 7B bỏ sót tham số thường xuyên hơn hẳn. Không sửa ở
 *       đây: tool tự kiểm và trả lỗi, rồi mô hình đọc lỗi đó — đúng đường đã có sẵn.
 * </ol>
 */
@Component
// RỖNG PHẢI ĐƯỢC COI NHƯ THIẾU — cùng lý do và cùng cách với OllamaEmbeddingAdapter (17 lần restart
// trên production): @ConditionalOnProperty thấy AI_PROVIDER="" là "có mặt nhưng không khớp", nên không
// adapter nào được dựng. Tên property là LlmProvider.PROPERTY; annotation chỉ nhận hằng chuỗi.
@ConditionalOnExpression(
        "'${nexaticket.aichatbox.provider:local}'.isEmpty() or '${nexaticket.aichatbox.provider:local}' == 'local'")
public class OllamaLlmAdapter implements LlmProviderPort {

    private static final Logger log = LoggerFactory.getLogger(OllamaLlmAdapter.class);

    /** Chỉ dùng để đổi object/array của tham số tool sang Map/List — không cấu hình gì thêm. */
    private static final ObjectMapper JSON = new ObjectMapper();

    private final RestClient client;
    private final OllamaProperties properties;

    public OllamaLlmAdapter(RestClient.Builder builder, OllamaProperties properties) {
        this.client = builder.baseUrl(properties.baseUrl())
                .requestFactory(PooledHttpFactory.create(java.time.Duration.ofSeconds(5), properties.timeout()))
                .build();
        this.properties = properties;
    }

    @Override
    public LlmTurn complete(LlmRequest request) {
        List<Map<String, Object>> messages = toMessages(request);

        JsonNode response;
        try {
            response = client.post()
                    .uri("/api/chat")
                    .body(Map.of(
                            "model",
                            properties.chatModel(),
                            "messages",
                            messages,
                            "tools",
                            toTools(request.tools()),
                            // Bắt buộc: mặc định của Ollama là trả từng mẩu (stream). Vòng ReAct
                            // cần trọn một lượt mới quyết định được, nên stream ở đây chỉ làm phần
                            // đọc phức tạp hơn mà không sớm hơn một giây nào.
                            "stream",
                            false,
                            // Giữ mô hình trong bộ nhớ qua những khoảng lặng — xem OllamaProperties.keepAlive.
                            "keep_alive",
                            properties.keepAliveSeconds(),
                            // `num_predict` là CHỐT CHẶN, không phải cách định hình câu trả lời —
                            // việc đó thuộc về luật "tối đa 120 từ" trong prompt hệ thống.
                            //
                            // Vì sao vẫn cần: Ollama không giới hạn độ dài sinh chữ, và một mô hình
                            // nhỏ có thể lặp vòng tới hàng nghìn token. Trên CPU đo được ~1,1
                            // token/giây, nên một câu trả lời dài chắc chắn vượt hạn 120 giây của
                            // nhà cung cấp — và lúc đó khách nhận 503 sau hai phút chờ, không nhận
                            // được phần chữ đã sinh ra. Cắt ở 320 token thì trường hợp xấu nhất
                            // vẫn trả về một câu trả lời, dù cụt.
                            //
                            // `num_ctx`: thiếu thì Ollama dùng cửa sổ mặc định và cắt im lặng — xem
                            // OllamaProperties.numCtx.
                            "options",
                            Map.of(
                                    "temperature",
                                    0.2,
                                    "num_predict",
                                    properties.maxOutputTokens(),
                                    "num_ctx",
                                    properties.numCtx())))
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RuntimeException e) {
            // Gói lại thành ngoại lệ của domain: tầng application dịch nó thành 503 "trợ lý đang
            // bận". Ollama chưa chạy hoặc chưa pull model đều rơi vào đây, và cả hai đều là "thử
            // lại sau" với khách.
            throw new LlmUnavailableException("Không gọi được Ollama tại " + properties.baseUrl(), e);
        }

        // Phần đọc phản hồi cũng bọc: một hình dạng lạ không được thoát ra dưới dạng 500 không phiếu.
        try {
            return interpret(
                    response,
                    messages,
                    request.tools().stream().map(ToolSpec::name).collect(java.util.stream.Collectors.toSet()));
        } catch (LlmUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new LlmUnavailableException("Không đọc được phản hồi của Ollama", e);
        }
    }

    /**
     * Một dòng cho mỗi lời gọi: biết một lượt chat chậm vì đâu — prompt dài phải đọc lại (prompt
     * cache trượt), hay sinh nhiều chữ, hay số vòng ReAct. Ollama trả các số này trong mọi phản hồi
     * không stream; đơn vị là nano giây.
     */
    private static void logTiming(JsonNode response) {
        if (!log.isInfoEnabled()) {
            return;
        }
        long promptTokens = response.path("prompt_eval_count").asLong(0);
        long outputTokens = response.path("eval_count").asLong(0);
        log.info(
                "Ollama: tổng {} ms · đọc prompt {} token / {} ms · sinh {} token / {} ms",
                response.path("total_duration").asLong(0) / 1_000_000,
                promptTokens,
                response.path("prompt_eval_duration").asLong(0) / 1_000_000,
                outputTokens,
                response.path("eval_duration").asLong(0) / 1_000_000);
    }

    private LlmTurn interpret(JsonNode response, List<Map<String, Object>> messages, java.util.Set<String> toolNames) {
        if (response == null || !response.has("message")) {
            throw new LlmUnavailableException("Ollama trả phản hồi không có message", null);
        }
        warnIfContextNearlyFull(response);
        logTiming(response);
        JsonNode message = response.get("message");

        List<ToolInvocation> calls = toolCalls(message);
        if (!calls.isEmpty()) {
            return new LlmTurn.ToolRequest(calls, messages);
        }

        String text = message.path("content").asText("");
        // qwen2.5 đôi khi viết lệnh gọi tool vào PHẦN CHỮ thay vì trường tool_calls — đo được khách nhận
        // nguyên "<tools></tools>" hay một khối JSON. Đọc lại thành lời gọi thật nếu tên tool có thật.
        List<ToolInvocation> textual = textualToolCalls(text, toolNames);
        if (!textual.isEmpty()) {
            return new LlmTurn.ToolRequest(textual, messages);
        }
        if (text.isBlank()) {
            // Không lời, không tool. Với mô hình nhỏ thì đây là một kết cục có thật, và trả về một
            // câu rỗng sẽ hiện lên màn hình chat như một bong bóng trắng.
            throw new LlmUnavailableException("Ollama trả lượt rỗng", null);
        }
        return new LlmTurn.Answer(text);
    }

    /**
     * Ollama không báo khi cắt ngữ cảnh. {@code prompt_eval_count} sát trần là dấu hiệu duy nhất —
     * ghi lại để thấy được trước khi khách thấy câu trả lời không khớp câu hỏi. Không log nội dung.
     */
    private void warnIfContextNearlyFull(JsonNode response) {
        long promptTokens = response.path("prompt_eval_count").asLong(0);
        if (promptTokens >= properties.numCtx() * 9L / 10) {
            log.warn(
                    "Ngữ cảnh gần chạm trần: prompt_eval_count={} / num_ctx={} (model {}) — Ollama có thể đã cắt message cũ",
                    promptTokens,
                    properties.numCtx(),
                    properties.chatModel());
        }
    }

    /** Ollama không có id lời gọi; ta sinh id để phần còn lại của hệ thống không phải biết. */
    private static List<ToolInvocation> toolCalls(JsonNode message) {
        JsonNode toolCalls = message.path("tool_calls");
        if (!toolCalls.isArray() || toolCalls.isEmpty()) {
            return List.of();
        }

        List<ToolInvocation> calls = new ArrayList<>(toolCalls.size());
        for (JsonNode call : toolCalls) {
            JsonNode function = call.path("function");
            Map<String, Object> arguments = new LinkedHashMap<>();
            function.path("arguments").fields().forEachRemaining(entry -> {
                Object value = plain(entry.getValue());
                if (value != null) {
                    arguments.put(entry.getKey(), value);
                }
            });

            calls.add(new ToolInvocation(
                    UUID.randomUUID().toString(), function.path("name").asText(""), arguments));
        }
        return calls;
    }

    /**
     * Một tham số JSON sang kiểu Java thuần, hoặc {@code null} khi nó không mang giá trị.
     *
     * <p>Trước đây {@code NullNode} được giữ nguyên rồi {@code toString()} thành chuỗi {@code "null"}
     * — {@code findEvents(city="null")} không ra gì và mô hình nói "chưa bán sự kiện này"; {@code
     * reportIncident(description="null")} qua được kiểm "không rỗng". Số thực có phần lẻ bằng 0
     * ({@code 2.0}) về {@code Long} vì Ollama trả số nguyên theo kiểu đó.
     */
    private static final java.util.regex.Pattern TOOL_CALL_BLOCK = java.util.regex.Pattern.compile(
            "<tool_call>\\s*(\\{.*?\\})\\s*</tool_call>", java.util.regex.Pattern.DOTALL);

    /**
     * Lời gọi tool viết trong phần chữ: {@code <tool_call>{"name":…,"arguments":{…}}</tool_call>}, hoặc
     * cả câu trả lời chỉ là một object JSON như vậy. Tên tool lạ thì bỏ qua — chữ đó là lời của mô hình.
     */
    static List<ToolInvocation> textualToolCalls(String text, java.util.Set<String> toolNames) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<String> candidates = new ArrayList<>();
        java.util.regex.Matcher m = TOOL_CALL_BLOCK.matcher(text);
        while (m.find()) {
            candidates.add(m.group(1));
        }
        String trimmed = text.strip();
        if (candidates.isEmpty() && trimmed.startsWith("{") && trimmed.endsWith("}")) {
            candidates.add(trimmed);
        }
        List<ToolInvocation> calls = new ArrayList<>();
        for (String candidate : candidates) {
            try {
                JsonNode node = JSON.readTree(candidate);
                String name = node.path("name").asText("");
                if (!toolNames.contains(name)) {
                    continue;
                }
                Map<String, Object> arguments = new LinkedHashMap<>();
                JsonNode args = node.has("arguments") ? node.get("arguments") : node.path("parameters");
                if (args.isTextual()) {
                    args = JSON.readTree(args.asText());
                }
                args.fields().forEachRemaining(entry -> {
                    Object value = plain(entry.getValue());
                    if (value != null) {
                        arguments.put(entry.getKey(), value);
                    }
                });
                calls.add(new ToolInvocation(UUID.randomUUID().toString(), name, arguments));
            } catch (com.fasterxml.jackson.core.JsonProcessingException | RuntimeException e) {
                // Không phải JSON hợp lệ: coi là chữ thường của mô hình.
            }
        }
        return calls;
    }

    static Object plain(JsonNode value) {
        if (value == null || value.isNull() || value.isMissingNode()) {
            return null;
        }
        if (value.isTextual()) {
            return value.asText();
        }
        if (value.isBoolean()) {
            return value.asBoolean();
        }
        if (value.isIntegralNumber()) {
            return value.asLong();
        }
        if (value.isNumber()) {
            double number = value.asDouble();
            return number == Math.rint(number) && !Double.isInfinite(number) ? (Object) (long) number : number;
        }
        return JSON.convertValue(value, Object.class);
    }

    /**
     * Dịch bản ghi hội thoại sang định dạng message của Ollama.
     *
     * <p>{@code ToolsReturned} trải thành <b>nhiều</b> message vai {@code tool}, mỗi kết quả một
     * message — Ollama không có khái niệm "một message chứa nhiều kết quả" như Anthropic. Thứ tự
     * phải khớp thứ tự lời gọi ở lượt ngay trước, vì đó là cách duy nhất nó ghép được.
     */
    private List<Map<String, Object>> toMessages(LlmRequest request) {
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", request.systemPrompt()));

        for (Exchange exchange : request.transcript()) {
            switch (exchange) {
                case Exchange.UserSaid user -> messages.add(Map.of("role", "user", "content", user.text()));
                case Exchange.AssistantSaid assistant -> messages.add(
                        Map.of("role", "assistant", "content", assistant.text()));
                case Exchange.AssistantRequestedTools requested -> {
                    List<Map<String, Object>> calls = requested.calls().stream()
                            .map(call -> Map.<String, Object>of(
                                    "function", Map.of("name", call.toolName(), "arguments", call.arguments())))
                            .toList();
                    messages.add(Map.of("role", "assistant", "content", "", "tool_calls", calls));
                }
                case Exchange.ToolsReturned returned -> {
                    for (ToolOutcome outcome : returned.outcomes()) {
                        // Lỗi đi vào cùng một chỗ với kết quả, chỉ khác nội dung: Ollama không có
                        // cờ "is_error". Chuỗi bên dưới là thứ mô hình đọc, nên nó phải nói rõ đây
                        // là lỗi — nếu không mô hình coi thông báo lỗi là dữ liệu.
                        String content = outcome.failed() ? "LỖI: " + outcome.payload() : outcome.payload();
                        messages.add(Map.of("role", "tool", "content", content));
                    }
                }
            }
        }
        return messages;
    }

    /** Dựng JSON Schema từ {@link ToolSpec} — cùng hình dạng OpenAI dùng, Ollama theo chuẩn đó. */
    private static List<Map<String, Object>> toTools(List<ToolSpec> tools) {
        List<Map<String, Object>> out = new ArrayList<>(tools.size());
        for (ToolSpec tool : tools) {
            Map<String, Object> properties = new LinkedHashMap<>();
            List<String> required = new ArrayList<>();
            for (ToolSpec.Param param : tool.params()) {
                properties.put(param.name(), Map.of("type", param.type(), "description", param.description()));
                if (param.required()) {
                    required.add(param.name());
                }
            }
            out.add(Map.of(
                    "type",
                    "function",
                    "function",
                    Map.of(
                            "name", tool.name(),
                            "description", tool.description(),
                            "parameters", Map.of("type", "object", "properties", properties, "required", required))));
        }
        return out;
    }

    /** Ghi một lần lúc khởi động để nhật ký nói rõ đang chạy bằng mô hình nào. */
    @jakarta.annotation.PostConstruct
    void announce() {
        log.info("Trợ lý dùng mô hình local {} qua Ollama tại {}", properties.chatModel(), properties.baseUrl());
    }
}
