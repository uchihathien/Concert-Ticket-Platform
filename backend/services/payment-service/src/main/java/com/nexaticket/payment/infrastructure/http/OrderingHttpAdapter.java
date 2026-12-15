// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment.infrastructure.http;

import com.nexaticket.payment.domain.port.OrderingPort;
import java.time.Duration;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Anti-Corruption Layer sang ordering-service.
 *
 * <p>Timeout ở đây dài hơn hạn 2 giây của saga checkout, và đó là chủ đích: không có người dùng nào
 * đang nhìn màn hình chờ, chỉ có một webhook mà nhà cung cấp sẵn sàng giao lại. Bỏ cuộc sớm chỉ đổi
 * một lần chờ lâu lấy trọn một vòng retry, mà vòng retry thì chậm hơn nhiều.
 */
@Component
public class OrderingHttpAdapter implements OrderingPort {

    private final RestClient client;

    public OrderingHttpAdapter(
            RestClient.Builder builder,
            @Value("${nexaticket.payment.ordering-url:http://localhost:8093}") String baseUrl) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(8));
        // Builder ĐƯỢC TIÊM, không phải RestClient.builder() tĩnh: chỉ bản này mang theo
        // correlation id và trace span sang service được gọi. Xem CorrelationPropagation.
        this.client = builder.baseUrl(baseUrl).requestFactory(factory).build();
    }

    @Override
    public Confirmation confirmPayment(UUID orderId) {
        ConfirmResponse response;
        try {
            response = client.post()
                    .uri("/internal/orders/{orderId}/confirm-payment", orderId)
                    .retrieve()
                    .body(ConfirmResponse.class);
        } catch (RuntimeException e) {
            throw new OrderingUnavailableException("Không xác nhận được thanh toán cho đơn " + orderId, e);
        }

        // Ordering trả 2xx nghĩa là nó đã quyết định xong. Body lạ hoặc rỗng thì coi như PAID —
        // đó là hành vi của phiên bản Ordering cũ (204 không body), và đọc nó thành một lỗi sẽ
        // biến một lần rolling deploy thành một đợt webhook bị giao lại vô tận.
        Confirmation outcome = response == null ? null : response.parse();
        return outcome == null ? Confirmation.PAID : outcome;
    }

    @Override
    public ReviewFlag flagForReview(UUID orderId, String reason) {
        FlagResponse response;
        try {
            response = client.post()
                    .uri("/internal/orders/{orderId}/flag-review", orderId)
                    .body(new FlagRequest(reason))
                    .retrieve()
                    .body(FlagResponse.class);
        } catch (RuntimeException e) {
            // Mọi lỗi, kể cả 404, đều là "chưa biết": 404 có thể là đơn không tồn tại, nhưng cũng có thể
            // là Ordering bản cũ chưa có endpoint này giữa một lần rolling deploy. Đoán sai theo hướng
            // "đơn không có" là đánh rơi một khoản tiền; đoán theo hướng "thử lại sau" chỉ tốn vài lần
            // gọi thừa của job đối soát.
            throw new OrderingUnavailableException("Không đưa được đơn " + orderId + " vào đối soát tay", e);
        }
        ReviewFlag outcome = response == null ? null : response.parse();
        if (outcome == null) {
            throw new OrderingUnavailableException(
                    "Ordering trả lời lạ khi đưa đơn " + orderId + " vào đối soát tay", null);
        }
        return outcome;
    }

    @Override
    public SuspenseResolution confirmResolved(UUID orderId, UUID unmatchedPaymentId, long amountVnd) {
        return resolve(
                "/internal/orders/{orderId}/confirm-resolved",
                orderId,
                java.util.Map.of("unmatchedPaymentId", unmatchedPaymentId, "amountVnd", amountVnd));
    }

    @Override
    public SuspenseResolution refundResolved(UUID orderId, UUID unmatchedPaymentId, String reason) {
        java.util.Map<String, Object> body = new java.util.HashMap<>();
        body.put("unmatchedPaymentId", unmatchedPaymentId);
        body.put("reason", reason);
        return resolve("/internal/orders/{orderId}/refund-resolved", orderId, body);
    }

    /**
     * Phân biệt hai loại hỏng — đó là điều cả luồng giải quyết tiền treo dựa vào:
     *
     * <ul>
     *   <li>4xx <b>có mã nghiệp vụ</b> (body RFC 7807) ⇒ Ordering đã quyết là KHÔNG và chưa đổi gì: nhả chốt
     *       quyết định để admin chọn cách khác (ví dụ ghế đã bán thì chuyển sang hoàn tiền).
     *   <li>mọi thứ khác (5xx, timeout, 404 trơn của bản Ordering cũ chưa có endpoint) ⇒ chưa biết kết cục: giữ
     *       chốt và để gọi lại — đoán "không" ở đây có thể bỏ rơi một đơn đã thành PAID.
     * </ul>
     */
    private SuspenseResolution resolve(String uri, UUID orderId, Object body) {
        try {
            return client.post().uri(uri, orderId).body(body).exchange((request, response) -> {
                if (response.getStatusCode().is2xxSuccessful()) {
                    ResolveResponse parsed = response.bodyTo(ResolveResponse.class);
                    SuspenseResolution outcome = parsed == null ? null : parsed.parse();
                    if (outcome == null) {
                        throw new OrderingUnavailableException("Ordering trả lời lạ khi giải quyết tiền treo", null);
                    }
                    return outcome;
                }
                if (response.getStatusCode().is4xxClientError()) {
                    String code = codeOf(response);
                    if (code != null) {
                        throw new OrderingRejectedException(code, "Ordering từ chối: " + code);
                    }
                }
                throw new OrderingUnavailableException("Ordering trả " + response.getStatusCode(), null);
            });
        } catch (OrderingRejectedException | OrderingUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new OrderingUnavailableException("Không giải quyết được tiền treo cho đơn " + orderId, e);
        }
    }

    private static String codeOf(
            org.springframework.web.client.RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse response) {
        try {
            java.util.Map<?, ?> body = response.bodyTo(java.util.Map.class);
            Object code = body == null ? null : body.get("code");
            return code == null ? null : code.toString();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Phải khớp {@code InternalOrderController.ResolveResponse} của ordering-service. */
    private record ResolveResponse(String outcome) {

        SuspenseResolution parse() {
            if (outcome == null || outcome.isBlank()) {
                return null;
            }
            try {
                return SuspenseResolution.valueOf(outcome);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
    }

    /** Phải khớp {@code InternalOrderController.FlagReviewRequest} của ordering-service. */
    private record FlagRequest(String reason) {}

    /** Phải khớp {@code InternalOrderController.FlagReviewResponse} của ordering-service. */
    private record FlagResponse(String outcome) {

        ReviewFlag parse() {
            if (outcome == null || outcome.isBlank()) {
                return null;
            }
            try {
                return ReviewFlag.valueOf(outcome);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
    }

    /** Phải khớp {@code InternalOrderController.ConfirmPaymentResponse} của ordering-service. */
    private record ConfirmResponse(String outcome) {

        Confirmation parse() {
            if (outcome == null || outcome.isBlank()) {
                return null;
            }
            try {
                return Confirmation.valueOf(outcome);
            } catch (IllegalArgumentException e) {
                // Giá trị mới mà bản payment-service này chưa biết. Không đoán: coi như đã xử lý
                // xong theo đường thường, và dòng nhật ký webhook vẫn giữ nguyên payload.
                return null;
            }
        }
    }
}
