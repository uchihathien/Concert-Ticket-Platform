// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ledger.infrastructure.amqp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexaticket.kernel.money.Money;
import com.nexaticket.ledger.application.command.RecordRefundHandler;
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
 * Ba consumer của luồng hoàn tiền, mỗi consumer một queue riêng và <b>tuần tự</b> ({@code concurrency = 1}, ADR-1009
 * §4) — cùng lý do {@link OrderPaidListener}.
 *
 * <ul>
 *   <li>{@code ledger.ordering.refunded} ← {@code order.refunded}: đảo N1 vào 2020.
 *   <li>{@code ledger.payment.unmatched-resolved} ← {@code payment.unmatched-resolved}: chỉ quyết định
 *       {@code REFUND} ghi sổ (2030 → 2020). {@code CONFIRM_PAID} đã được hạch toán qua {@code order.paid} kèm
 *       {@code unmatchedPaymentId}; {@code REJECT} cố ý không hạch toán.
 *   <li>{@code ledger.payment.refund-transferred} ← {@code payment.refund-transferred}: 2020 → 1010.
 * </ul>
 *
 * <p>Idempotent bằng khoá của chính bút toán (không dùng {@code ProcessedEvents}), và message hỏng thì ack rồi log
 * ERROR — một message không bao giờ xử lý được sẽ chặn đầu hàng đợi tuần tự, còn log ERROR là thứ con người nhìn.
 */
@Component
public class RefundListeners {

    private static final Logger log = LoggerFactory.getLogger(RefundListeners.class);

    private final RecordRefundHandler recordRefund;
    private final ObjectMapper json;

    public RefundListeners(RecordRefundHandler recordRefund, ObjectMapper json) {
        this.recordRefund = recordRefund;
        this.json = json;
    }

    @RabbitListener(queues = "ledger.ordering.refunded", concurrency = "1")
    @Transactional
    public void onOrderRefunded(Message message) {
        ConsumedEvent event = parse(message, "order.refunded");
        if (event == null) {
            return;
        }
        UUID refundRequestId = event.uuid("refundRequestId");
        UUID orderId = event.uuid("orderId");
        UUID organizationId = event.uuid("organizationId");
        Instant refundedAt = instantOf(event.text("refundedAt"));
        long refundVnd = event.number("refundAmountVnd");
        long commissionVnd = event.number("commissionVnd");
        if (refundRequestId == null
                || orderId == null
                || organizationId == null
                || refundedAt == null
                || refundVnd <= 0
                || commissionVnd < 0
                || commissionVnd > refundVnd) {
            log.error(
                    "order.refunded không hợp lệ (request={}, order={}, org={}, hoàn={}, hoa hồng={}) — KHÔNG ghi sổ",
                    refundRequestId,
                    orderId,
                    organizationId,
                    refundVnd,
                    commissionVnd);
            return;
        }
        UUID entryId = recordRefund.reverseOrderPayment(new RecordRefundHandler.OrderRefund(
                refundRequestId,
                orderId,
                organizationId,
                Money.ofVnd(refundVnd),
                Money.ofVnd(commissionVnd),
                refundedAt,
                "Hoàn tiền đơn %s (yêu cầu %s): %s".formatted(orderId, refundRequestId, event.text("reason"))));
        log.info("Đã đảo N1 của đơn {} vào 2020, bút toán {} ({}đ)", orderId, entryId, refundVnd);
    }

    @RabbitListener(queues = "ledger.payment.unmatched-resolved", concurrency = "1")
    @Transactional
    public void onUnmatchedResolved(Message message) {
        ConsumedEvent event = parse(message, "payment.unmatched-resolved");
        if (event == null) {
            return;
        }
        String decision = event.text("decision");
        if (!"REFUND".equals(decision)) {
            log.debug(
                    "Khoản treo {} quyết định {} — không có bút toán riêng",
                    event.text("unmatchedPaymentId"),
                    decision);
            return;
        }
        UUID unmatchedId = event.uuid("unmatchedPaymentId");
        Instant resolvedAt = instantOf(event.text("resolvedAt"));
        long amountVnd = event.number("amountVnd");
        if (unmatchedId == null || resolvedAt == null || amountVnd <= 0) {
            log.error(
                    "payment.unmatched-resolved REFUND không hợp lệ (id={}, amount={}) — KHÔNG ghi sổ",
                    unmatchedId,
                    amountVnd);
            return;
        }
        UUID entryId = recordRefund.reclassifySuspenseToRefund(new RecordRefundHandler.SuspenseRefund(
                unmatchedId, Money.ofVnd(amountVnd), resolvedAt, "Hoàn khoản tiền treo " + unmatchedId));
        log.info("Đã chuyển khoản treo {} sang 2020, bút toán {} ({}đ)", unmatchedId, entryId, amountVnd);
    }

    @RabbitListener(queues = "ledger.payment.refund-transferred", concurrency = "1")
    @Transactional
    public void onRefundTransferred(Message message) {
        ConsumedEvent event = parse(message, "payment.refund-transferred");
        if (event == null) {
            return;
        }
        UUID transferId = event.uuid("refundTransferId");
        Instant transferredAt = instantOf(event.text("transferredAt"));
        long amountVnd = event.number("amountVnd");
        if (transferId == null || transferredAt == null || amountVnd <= 0) {
            log.error(
                    "payment.refund-transferred không hợp lệ (id={}, amount={}) — KHÔNG ghi sổ", transferId, amountVnd);
            return;
        }
        UUID entryId = recordRefund.recordRefundTransfer(new RecordRefundHandler.RefundTransfer(
                transferId,
                Money.ofVnd(amountVnd),
                transferredAt,
                "Chuyển khoản hoàn tiền %s, mã ngân hàng %s".formatted(transferId, event.text("bankReference"))));
        log.info("Đã ghi nhận chuyển khoản hoàn {}, bút toán {} ({}đ)", transferId, entryId, amountVnd);
    }

    private ConsumedEvent parse(Message message, String type) {
        try {
            return ConsumedEvent.from(message, json);
        } catch (ConsumedEvent.MalformedEventException e) {
            log.error("Bỏ qua message {} hỏng — MỘT KHOẢN HOÀN KHÔNG VÀO SỔ: {}", type, e.getMessage());
            return null;
        }
    }

    private static Instant instantOf(String value) {
        try {
            return value == null ? null : Instant.parse(value);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
