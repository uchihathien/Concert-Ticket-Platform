// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment.application.command;

import com.nexaticket.payment.application.PaymentErrorCode;
import com.nexaticket.payment.domain.model.PaymentIntent;
import com.nexaticket.payment.domain.port.PaymentIntentRepository;
import com.nexaticket.payment.domain.port.PayosGateway;
import com.nexaticket.platform.web.error.ApiException;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Đóng yêu cầu thanh toán khi đơn đóng hoặc checkout hỏng — <b>sau khi hỏi payOS</b>.
 *
 * <h2>Vì sao phải hỏi trước</h2>
 *
 * <p>Bản trước ghi {@code CANCELLED} vào database rồi mới đụng tới payOS, và chỉ log WARN khi payOS
 * nói "link đã thanh toán". Tức là intent bị đóng bằng một câu trả lời mà ta chưa hề nghe: nếu khách
 * vừa trả tiền (webhook chưa tới, hoặc tới trước vài giây), ta xoá trạng thái PENDING của một khoản
 * tiền có thật và để nó trôi vào nhánh "intent đã đóng" — một khoản tiền thật không ai nhận.
 *
 * <p>Thứ tự bây giờ, và nó không được đảo:
 *
 * <ol>
 *   <li><b>Hỏi payOS link này đã thu được gì chưa.</b> Không phản hồi được thì <b>không huỷ</b> — ném
 *       {@code PAYOS_UNAVAILABLE} để người gọi thử lại. Huỷ mù ở đây chính là lỗi cũ.
 *   <li><b>Đã thu tiền (hoặc đang xử lý): không huỷ.</b> Chuyển khoản đó vào đúng đường đối soát
 *       ({@link ConfirmTransferHandler}) — nó sẽ xác nhận đơn nếu đơn còn sống, hoặc treo tiền và đẩy
 *       đơn sang MANUAL_REVIEW nếu đơn đã đóng. Không bao giờ là một dòng log.
 *   <li><b>Đóng link ở phía payOS trước</b>, vì sau khi link đóng thì không còn tiền nào vào được. Chỉ
 *       khi đó mới ghi {@code CANCELLED} vào database.
 * </ol>
 *
 * <p>Vẫn giữ ba tính chất của một bước bù trừ (chạy lại nhiều lần được):
 *
 * <ul>
 *   <li><b>Không có intent cũng là thành công.</b> Saga ghi cờ {@code paymentIntentOpen} TRƯỚC khi gọi,
 *       nên nó có thể bù trừ một việc chưa từng xảy ra.
 *   <li><b>Đã nhận tiền thì không huỷ.</b> Trả về false và để nguyên.
 *   <li><b>Intent không có link payOS</b> (dữ liệu thời SePay) thì không gọi payOS với mã 0.
 * </ul>
 *
 * <p><b>Vì sao không {@code @Transactional}.</b> Việc ghi là đúng một câu UPDATE có điều kiện
 * {@code status = 'PENDING'}, nó tự nguyên tử và tự chống ghi đè. Đổi lại, các lời gọi sang payOS
 * không nằm trong transaction nên không giữ kết nối database suốt mấy giây chờ mạng. Đường đối soát
 * ({@link ConfirmTransferHandler#handle}) có transaction riêng.
 *
 * <p><b>Đánh đổi đã biết:</b> payOS không phản hồi lúc đóng link (sau khi đã hỏi xong) thì ta vẫn
 * ghi {@code CANCELLED} — chặn việc huỷ đơn vì payOS chậm là đổi một lỗi nhỏ lấy một lỗi to. Link còn
 * sống đó, nếu nhận tiền, rơi vào nhánh "intent đã đóng" và được treo; job đối soát cũng quay lại
 * hỏi các intent đã đóng cho tới sau hạn của link.
 */
@Service
public class CancelIntentHandler {

    private static final Logger log = LoggerFactory.getLogger(CancelIntentHandler.class);
    private static final String PROVIDER = "PAYOS";
    private static final String CANCEL_REASON = "Đơn hàng đã đóng trước khi thanh toán";

    private final PaymentIntentRepository intents;
    private final PayosGateway payos;
    private final ConfirmTransferHandler confirmTransfer;
    private final java.time.Clock clock;

    public CancelIntentHandler(
            PaymentIntentRepository intents,
            PayosGateway payos,
            ConfirmTransferHandler confirmTransfer,
            java.time.Clock clock) {
        this.intents = intents;
        this.payos = payos;
        this.confirmTransfer = confirmTransfer;
        this.clock = clock;
    }

    /**
     * @return true nếu lần gọi này thực sự huỷ; false nếu không có gì để huỷ, đã nhận tiền, hoặc payOS
     *     báo link đã có tiền (khi đó khoản tiền đã được đẩy sang đường đối soát)
     * @throws ApiException {@code PAYOS_UNAVAILABLE} khi không hỏi được payOS — <b>không huỷ gì cả</b>
     */
    public boolean handle(UUID orderId) {
        Optional<PaymentIntent> found = intents.findByOrder(orderId);
        if (found.isEmpty()) {
            return false;
        }
        PaymentIntent intent = found.get();
        if (intent.isConfirmed()) {
            log.warn("Bỏ qua yêu cầu huỷ intent của đơn {}: đã nhận tiền lúc {}", orderId, intent.confirmedAt());
            return false;
        }
        if (!intent.isPending()) {
            // Đã CANCELLED/EXPIRED từ trước: không còn gì để làm, và cũng không gọi payOS lần hai.
            return false;
        }

        if (intent.hasPayosLink()) {
            // Hỏi TRƯỚC khi ghi bất cứ gì. Đây là điểm sửa của T2: không có dòng nào ghi CANCELLED
            // trước khi ta biết payOS đã thu tiền hay chưa.
            Optional<PayosGateway.Settlement> settlement = askPayos(intent);
            if (moneyMayBeInFlight(intent, settlement)) {
                return false;
            }
            if (!closePayosLink(intent)) {
                return false;
            }
        }

        // Link đã đóng (hoặc không có link): giờ mới ghi. Ghi có điều kiện PENDING — một webhook vừa
        // xác nhận trong khoảng này vẫn thắng, và lượt huỷ này lùi lại thay vì ghi đè.
        return intent.cancel(clock.instant()) && intents.updateStatusIfPending(intent);
    }

    /**
     * payOS đã nhận tiền, hoặc đang xử lý một giao dịch, cho link này?
     *
     * <p>Nếu có thì <b>không được huỷ</b>; khoản tiền được đẩy sang {@link ConfirmTransferHandler} để
     * nó quyết định: xác nhận đơn, hay treo tiền và đánh dấu đơn.
     */
    private boolean moneyMayBeInFlight(PaymentIntent intent, Optional<PayosGateway.Settlement> found) {
        if (found.isEmpty()) {
            // payOS không biết link này — không có tiền nào có thể đã vào qua nó.
            return false;
        }
        PayosGateway.Settlement settlement = found.get();
        if (settlement.isPaid()) {
            divertToReconciliation(intent, settlement);
            return true;
        }
        if ("PROCESSING".equals(settlement.status())) {
            // Giao dịch đang chạy: kết cục chưa biết. Huỷ lúc này là đoán. Để nguyên PENDING; webhook
            // hoặc job đối soát sẽ chốt, và nếu đơn đã đóng thì khoản tiền sẽ được treo.
            log.warn(
                    "payOS báo link {} của đơn {} đang PROCESSING — không huỷ, để webhook/đối soát chốt",
                    intent.payosOrderCode(),
                    intent.orderId());
            return true;
        }
        return false;
    }

    /**
     * Link đã thu tiền: đưa nó qua đúng đường mà webhook sẽ đi.
     *
     * <p>Lỗi của Ordering được ném tiếp (503) thay vì nuốt: người gọi cần biết việc huỷ <b>chưa</b>
     * xong để thử lại, và intent vẫn PENDING nên lần thử sau thấy lại đúng tình huống này.
     */
    private void divertToReconciliation(PaymentIntent intent, PayosGateway.Settlement settlement) {
        if (settlement.transactionReference() == null) {
            // Không bịa mã giao dịch: nó là khoá chống ghi trùng. Giữ nguyên PENDING và kêu to.
            log.error(
                    "payOS báo link {} của đơn {} đã PAID nhưng không có mã giao dịch — KHÔNG huỷ, cần đối soát tay",
                    intent.payosOrderCode(),
                    intent.orderId());
            return;
        }
        log.error(
                "Đơn {} đóng nhưng payOS báo link {} đã thu {}đ (giao dịch {}) — không huỷ, chuyển sang đối soát",
                intent.orderId(),
                intent.payosOrderCode(),
                settlement.amountPaidVnd(),
                settlement.transactionReference());
        confirmTransfer.handle(new ConfirmTransferHandler.Command(
                PROVIDER,
                settlement.transactionReference(),
                intent.payosOrderCode(),
                settlement.amountPaidVnd(),
                rawJson(settlement)));
    }

    /**
     * Đóng link phía payOS.
     *
     * @return true nếu an toàn để ghi CANCELLED; false nếu payOS cho thấy link đã có tiền (đã đẩy sang
     *     đối soát)
     */
    private boolean closePayosLink(PaymentIntent intent) {
        try {
            payos.cancelPaymentLink(intent.payosOrderCode(), CANCEL_REASON);
            return true;
        } catch (PayosGateway.Rejected e) {
            // payOS nói không: hoặc link đã thanh toán (tiền vào giữa lúc ta hỏi và lúc ta đóng), hoặc
            // link đã huỷ / hết hạn. Hai trường hợp đòi hỏi hai việc khác hẳn, nên hỏi lại để phân biệt.
            log.warn(
                    "payOS không cho đóng link {} của đơn {}: [{}] {}",
                    intent.payosOrderCode(),
                    intent.orderId(),
                    e.code(),
                    e.getMessage());
            return !moneyMayBeInFlight(intent, askPayos(intent));
        } catch (PayosGateway.Unavailable e) {
            log.warn(
                    "Không đóng được link payOS {} của đơn {} — nó sẽ tự hết hạn lúc {}; tiền vào muộn sẽ được treo",
                    intent.payosOrderCode(),
                    intent.orderId(),
                    intent.expiresAt(),
                    e);
            return true;
        }
    }

    private Optional<PayosGateway.Settlement> askPayos(PaymentIntent intent) {
        try {
            return payos.fetchSettlement(intent.payosOrderCode());
        } catch (PayosGateway.Unavailable e) {
            log.warn(
                    "payOS không phản hồi khi kiểm link {} của đơn {} — không huỷ mù",
                    intent.payosOrderCode(),
                    intent.orderId(),
                    e);
            throw new ApiException(PaymentErrorCode.PAYOS_UNAVAILABLE, "payOS unavailable, intent not cancelled");
        }
    }

    /** Payload nguyên văn cho nhật ký: nói rõ đây là đường kiểm trước khi huỷ, không phải một webhook. */
    private static String rawJson(PayosGateway.Settlement settlement) {
        return "{\"source\":\"cancel-check\",\"status\":\"%s\",\"amountPaid\":%d,\"reference\":\"%s\"}"
                .formatted(settlement.status(), settlement.amountPaidVnd(), settlement.transactionReference());
    }
}
