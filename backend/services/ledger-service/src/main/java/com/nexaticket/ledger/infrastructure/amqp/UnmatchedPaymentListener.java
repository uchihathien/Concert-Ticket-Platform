// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ledger.infrastructure.amqp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexaticket.kernel.money.Money;
import com.nexaticket.ledger.application.command.RecordSuspenseReceiptHandler;
import com.nexaticket.platform.idempotency.ConsumedEvent;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Nhận {@code payment.unmatched} và treo khoản tiền vào tài khoản 2030.
 *
 * <p>payment-service phát sự kiện này (qua transactional outbox, cùng transaction với dòng
 * {@code unmatched_payments}) mỗi khi có tiền vào mà không thành vé: trả muộn, trả thiếu, mã đơn lạ,
 * chuyển lần hai. Trước consumer này, những khoản đó nằm trong ngân hàng mà sổ cái không biết.
 *
 * <p><b>Chạy tuần tự</b> ({@code concurrency = 1}) cùng lý do với {@link OrderPaidListener}: sổ cái kép
 * có ràng buộc cân bằng ở mức transaction, song song chỉ thêm tranh chấp khoá.
 *
 * <p><b>Message hỏng: ack rồi log ERROR, không ném.</b> Giao lại không làm trường thiếu xuất hiện, và
 * một message không bao giờ xử lý được sẽ chặn đầu hàng đợi tuần tự. Mức ERROR vì đây là một khoản
 * tiền thật không vào được sổ — khác với các message hỏng thông thường.
 */
@Component
public class UnmatchedPaymentListener {

    private static final Logger log = LoggerFactory.getLogger(UnmatchedPaymentListener.class);
    private static final String QUEUE = "ledger.payment.unmatched";

    private final RecordSuspenseReceiptHandler recordSuspense;
    private final ObjectMapper json;

    public UnmatchedPaymentListener(RecordSuspenseReceiptHandler recordSuspense, ObjectMapper json) {
        this.recordSuspense = recordSuspense;
        this.json = json;
    }

    @RabbitListener(queues = QUEUE, concurrency = "1")
    @Transactional
    public void onUnmatchedPayment(Message message) {
        ConsumedEvent event;
        try {
            event = ConsumedEvent.from(message, json);
        } catch (ConsumedEvent.MalformedEventException e) {
            log.error("Bỏ qua message payment.unmatched hỏng — MỘT KHOẢN TIỀN KHÔNG VÀO SỔ: {}", e.getMessage());
            return;
        }

        UUID unmatchedPaymentId = event.uuid("unmatchedPaymentId");
        Instant receivedAt = instantOf(event.text("receivedAt"));
        long amountVnd = event.number("amountVnd");
        if (unmatchedPaymentId == null || receivedAt == null || amountVnd <= 0) {
            // Không đoán số tiền hay mốc thời gian: bút toán sai còn khó gỡ hơn bút toán thiếu.
            log.error(
                    "Message payment.unmatched thiếu unmatchedPaymentId/receivedAt hoặc số tiền không dương"
                            + " (id={}, amount={}) — KHÔNG ghi sổ",
                    unmatchedPaymentId,
                    amountVnd);
            return;
        }

        String memo = "Tiền chưa khớp [%s] %s giao dịch %s, orderCode %s, đơn %s"
                .formatted(
                        event.text("reason"),
                        event.text("provider"),
                        event.text("providerTxnId"),
                        event.text("payosOrderCode"),
                        event.text("orderId"));

        UUID entryId = recordSuspense.handle(
                new RecordSuspenseReceiptHandler.Command(unmatchedPaymentId, Money.ofVnd(amountVnd), receivedAt, memo));

        log.warn(
                "Đã treo {}đ vào tài khoản 2030, bút toán {} (khoản chưa khớp {})",
                amountVnd,
                entryId,
                unmatchedPaymentId);
    }

    /** Mốc thời gian hỏng là message hỏng, không phải lý do để giao lại mãi. */
    private static Instant instantOf(String value) {
        try {
            return value == null ? null : Instant.parse(value);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
