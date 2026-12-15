// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ledger.infrastructure.amqp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexaticket.kernel.money.Money;
import com.nexaticket.ledger.application.command.RecordSuspenseReceiptHandler;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;

/**
 * Consumer {@code payment.unmatched}: dịch message thành lệnh treo tiền, và với message hỏng thì <b>ack rồi
 * log</b> thay vì ném — một message ném mãi sẽ được giao lại mãi và chặn cả hàng đợi tuần tự phía sau.
 */
@ExtendWith(MockitoExtension.class)
class UnmatchedPaymentListenerTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final UUID UNMATCHED = UUID.fromString("5b1c2f0e-1111-4222-8333-944455556666");

    @Mock
    RecordSuspenseReceiptHandler recordSuspense;

    UnmatchedPaymentListener listener;

    @BeforeEach
    void setUp() {
        listener = new UnmatchedPaymentListener(recordSuspense, JSON);
    }

    private static Message message(String body) {
        MessageProperties props = new MessageProperties();
        props.setMessageId(UUID.randomUUID().toString());
        props.setHeader("eventType", "payment.unmatched");
        props.setHeader("aggregateId", UNMATCHED.toString());
        return new Message(body.getBytes(StandardCharsets.UTF_8), props);
    }

    private static String payload(String id, String receivedAt, String amount) {
        return """
                {"unmatchedPaymentId":%s,"provider":"PAYOS","providerTxnId":"TF1","payosOrderCode":1000001,
                 "orderId":"7a1c2f0e-1111-4222-8333-944455556666","amountVnd":%s,"reason":"LATE_PAYMENT",
                 "receivedAt":%s}
                """
                .formatted(quote(id), amount, quote(receivedAt));
    }

    private static String quote(String value) {
        return value == null ? "null" : "\"" + value + "\"";
    }

    @Test
    @DisplayName(
            "Message hợp lệ: lệnh treo mang đúng id, SỐ TIỀN THỰC NHẬN, thời điểm nhận và mô tả cho người đối soát")
    void dich_dung() {
        when(recordSuspense.handle(any())).thenReturn(UUID.randomUUID());

        listener.onUnmatchedPayment(message(payload(UNMATCHED.toString(), "2026-09-09T03:05:00Z", "2999999")));

        ArgumentCaptor<RecordSuspenseReceiptHandler.Command> captor =
                ArgumentCaptor.forClass(RecordSuspenseReceiptHandler.Command.class);
        verify(recordSuspense).handle(captor.capture());
        RecordSuspenseReceiptHandler.Command command = captor.getValue();
        assertThat(command.unmatchedPaymentId()).isEqualTo(UNMATCHED);
        assertThat(command.amount()).isEqualTo(Money.ofVnd(2_999_999));
        assertThat(command.receivedAt()).isEqualTo(Instant.parse("2026-09-09T03:05:00Z"));
        assertThat(command.idempotencyKey()).isEqualTo("suspense:" + UNMATCHED);
        assertThat(command.memo()).contains("LATE_PAYMENT").contains("TF1").contains("1000001");
    }

    @Test
    @DisplayName("Không có messageId: ack, không ghi sổ")
    void khong_message_id() {
        Message message = new Message(
                payload(UNMATCHED.toString(), "2026-09-09T03:05:00Z", "1000").getBytes(StandardCharsets.UTF_8),
                new MessageProperties());

        assertThatCode(() -> listener.onUnmatchedPayment(message)).doesNotThrowAnyException();
        verifyNoInteractions(recordSuspense);
    }

    @Test
    @DisplayName("Body không phải JSON: ack, không ghi sổ")
    void body_khong_phai_json() {
        assertThatCode(() -> listener.onUnmatchedPayment(message("{oops"))).doesNotThrowAnyException();
        verifyNoInteractions(recordSuspense);
    }

    @Test
    @DisplayName("Thiếu id, thiếu hoặc sai mốc thời gian: ack, không đoán mà ghi")
    void thieu_hoac_sai_truong() {
        listener.onUnmatchedPayment(message(payload(null, "2026-09-09T03:05:00Z", "1000")));
        listener.onUnmatchedPayment(message(payload(UNMATCHED.toString(), null, "1000")));
        listener.onUnmatchedPayment(message(payload(UNMATCHED.toString(), "09/09/2026", "1000")));
        listener.onUnmatchedPayment(message(payload("khong-phai-uuid", "2026-09-09T03:05:00Z", "1000")));

        verifyNoInteractions(recordSuspense);
    }

    @Test
    @DisplayName("Số tiền 0, âm hoặc vắng: ack, KHÔNG ghi — bút toán sai còn khó gỡ hơn bút toán thiếu")
    void so_tien_khong_hop_le() {
        listener.onUnmatchedPayment(message(payload(UNMATCHED.toString(), "2026-09-09T03:05:00Z", "0")));
        listener.onUnmatchedPayment(message(payload(UNMATCHED.toString(), "2026-09-09T03:05:00Z", "-5")));
        listener.onUnmatchedPayment(message(
                "{\"unmatchedPaymentId\":\"%s\",\"receivedAt\":\"2026-09-09T03:05:00Z\"}".formatted(UNMATCHED)));

        verifyNoInteractions(recordSuspense);
    }
}
