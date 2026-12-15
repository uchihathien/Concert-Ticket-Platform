// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment.application.command;

import com.nexaticket.payment.application.PaymentErrorCode;
import com.nexaticket.payment.domain.model.PaymentIntent;
import com.nexaticket.payment.domain.port.OrderingPort;
import com.nexaticket.payment.domain.port.PaymentIntentRepository;
import com.nexaticket.payment.domain.port.UnmatchedPayments;
import com.nexaticket.payment.domain.port.WebhookLog;
import com.nexaticket.platform.web.error.ApiException;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ghi nhận một lần payOS báo có, rồi báo sang Ordering.
 *
 * <p>Đây là chỗ tiền thật gặp phần mềm, nên thứ tự các bước là cố ý và không được đổi:
 *
 * <ol>
 *   <li><b>Ghi nhật ký ở mọi nhánh.</b> Kể cả khi từ chối. Một giao dịch bị từ chối mà không để lại vết
 *       là một khách gọi lên tổng đài mà không ai trả lời được.
 *   <li><b>Tra intent theo {@code orderCode}.</b> Đây là thay đổi lớn nhất so với thời SePay: payOS trả
 *       về đúng con số ta đã cấp khi tạo link, trong một payload đã ký. Không còn phải rút mã đơn ra
 *       khỏi một câu chữ do khách gõ, nên cũng không còn nhánh "khách gõ thiếu một ký tự".
 *   <li><b>Đối chiếu số tiền ở domain.</b> Không bao giờ tin số tiền trong webhook là số phải trả; nó
 *       chỉ là số đã trả. Trả thiếu thì không phát vé.
 *   <li><b>Báo sang Ordering trong cùng transaction.</b> Gọi hỏng thì ném ra, transaction rollback, ta
 *       trả 5xx, và payOS giao lại webhook. Retry của nhà cung cấp là cơ chế thử lại tốt hơn bất cứ thứ
 *       gì ta tự viết — điều kiện là đừng nuốt lỗi.
 * </ol>
 *
 * <h2>Tiền vào mà không mua được vé: không được chỉ ghi log</h2>
 *
 * <p>Bản trước trả 200 cho mọi nhánh từ chối và để lại một dòng nhật ký. Với payOS, 200 nghĩa là
 * "thôi đừng giao lại" — nên khoản tiền thật nằm trong tài khoản của nền tảng, không bút toán nào
 * ghi nhận nó, không đơn nào bị đánh dấu, và nó chỉ lộ ra khi khách gọi lên khiếu nại.
 *
 * <p>Giờ mọi khoản <b>có tiền thật vào nhưng không thành vé</b> (đến muộn, đến thiếu, orderCode lạ,
 * chuyển lần thứ hai, hoặc intent hợp lệ nhưng Ordering đã đóng đơn) đi qua {@link #quarantine}:
 * ghi vào {@code unmatched_payments} — kéo theo bút toán tài khoản treo ở sổ cái — rồi chuyển đơn
 * liên quan sang MANUAL_REVIEW. Webhook vẫn trả 200: lý do từ chối không đổi ở lần giao lại thứ
 * hai mươi, nhưng giờ có một con người được báo bằng một hàng đợi thật thay vì một dòng log.
 *
 * <p>Dùng chung cho <b>ba</b> nguồn: webhook payOS, lệnh đối soát kéo trạng thái về
 * ({@link ReconcileIntentHandler}), và chuyển khoản giả lập ở sandbox
 * ({@link SimulateTransferHandler}). Cả ba đi qua đúng một đường — cùng phép đối chiếu số tiền, cùng
 * dòng nhật ký, cùng lời gọi sang Ordering. Một nguồn tự viết đường tắt riêng là một nguồn sẽ phát vé
 * theo luật khác.
 */
@Service
public class ConfirmTransferHandler {

    private static final Logger log = LoggerFactory.getLogger(ConfirmTransferHandler.class);

    /** Nhà cung cấp "SANDBOX" là tiền giả — không bao giờ được vào sổ cái. */
    private static final String SANDBOX = "SANDBOX";

    /**
     * Mã đơn nhỏ nhất ta từng cấp ({@code payment_order_code_seq} bắt đầu từ 1.000.000, xem V0101).
     *
     * <p>Webhook thử mà payOS gửi lúc đăng ký URL mang {@code orderCode} 123 — nhỏ hơn mọi mã ta có
     * thể cấp. Không có ranh giới này thì khoản "3.000đ" của webhook thử bị treo thành một khoản tiền
     * thật trong sổ cái ngay lần đăng ký đầu tiên.
     */
    private static final long FIRST_ISSUED_ORDER_CODE = 1_000_000L;

    private final PaymentIntentRepository intents;
    private final OrderingPort ordering;
    private final WebhookLog webhookLog;
    private final UnmatchedPayments unmatched;
    private final Clock clock;

    public ConfirmTransferHandler(
            PaymentIntentRepository intents,
            OrderingPort ordering,
            WebhookLog webhookLog,
            UnmatchedPayments unmatched,
            Clock clock) {
        this.intents = intents;
        this.ordering = ordering;
        this.webhookLog = webhookLog;
        this.unmatched = unmatched;
        this.clock = clock;
    }

    /**
     * @param provider tên nguồn xác nhận; {@code SANDBOX} nghĩa là tiền giả
     * @param providerTxnId mã giao dịch phía ngân hàng — khoá chống ghi nhận trùng
     * @param payosOrderCode mã link payOS; khoá để tìm ra đơn
     * @param amountVnd số tiền payOS báo về
     * @param rawJson payload nguyên văn, để ghi nhật ký
     */
    public record Command(String provider, String providerTxnId, long payosOrderCode, long amountVnd, String rawJson) {}

    /**
     * @param accepted true nghĩa là "thôi giao lại" — gồm cả trường hợp từ chối có lý do rõ ràng. Chỉ
     *     những lỗi tạm thời mới được để cho payOS giao lại.
     */
    public record Result(String outcome, boolean accepted, String note) {}

    @Transactional
    public Result handle(Command cmd) {
        Optional<PaymentIntent> found = intents.findByPayosOrderCode(cmd.payosOrderCode());
        if (found.isEmpty()) {
            // Không phải lỗi hệ thống: payOS gửi một webhook THỬ với orderCode giả (123) ngay lúc đăng
            // ký URL và nó phải nhận được 2xx. Nhưng một orderCode trong dải của ta mà không có intent
            // thì là tiền thật không biết của ai — quarantine tự phân biệt hai trường hợp.
            Result result =
                    reject(cmd, null, "UNKNOWN_REFERENCE", "Không có yêu cầu thanh toán nào mang orderCode này");
            quarantine(
                    cmd,
                    null,
                    UnmatchedPayments.Reason.UNKNOWN_ORDER_CODE,
                    "orderCode " + cmd.payosOrderCode() + " không thuộc yêu cầu thanh toán nào",
                    false);
            return result;
        }

        PaymentIntent intent = found.get();
        String referenceValue = intent.reference().value();

        // Cùng một mã giao dịch nhưng đã ghi nhận cho ĐƠN KHÁC. Không bao giờ là chuyện bình thường:
        // hoặc nhà cung cấp phát lại mã, hoặc ai đó đang phát lại một webhook cũ đã bị sửa. Chặn ở đây
        // thay vì để unique index nổ, vì một ràng buộc vi phạm sẽ làm hỏng transaction và cuốn theo cả
        // dòng nhật ký cần ghi.
        //
        // KHÔNG quarantine: giao dịch này đã được tính cho đơn kia (và đi vào sổ cái qua order.paid
        // của đơn đó). Treo nó thêm lần nữa là ghi trùng một khoản tiền.
        UUID owner =
                intents.orderOfTransaction(cmd.provider(), cmd.providerTxnId()).orElse(null);
        if (owner != null && !owner.equals(intent.orderId())) {
            log.error(
                    "Giao dịch {} của {} đã ghi nhận cho đơn {}, nay lại khớp đơn {} — cần đối soát tay",
                    cmd.providerTxnId(),
                    cmd.provider(),
                    owner,
                    intent.orderId());
            return reject(cmd, referenceValue, "DUPLICATE", "Mã giao dịch đã dùng cho đơn " + owner);
        }

        PaymentIntent.Settlement settlement =
                intent.confirm(cmd.provider(), cmd.providerTxnId(), cmd.amountVnd(), clock.instant());

        return switch (settlement) {
            case CONFIRMED -> confirmAndNotify(cmd, intent, referenceValue);
            case DUPLICATE -> {
                // Cùng giao dịch, cùng đơn: đã được tính rồi. Không có gì để treo.
                webhookLog.record(entry(cmd, referenceValue, "DUPLICATE", null));
                yield new Result("DUPLICATE", true, "Giao dịch này đã được ghi nhận trước đó");
            }
            case ALREADY_CONFIRMED -> {
                String note = "Đơn đã nhận tiền từ giao dịch " + intent.providerTxnId() + " — cần đối soát tay";
                Result result = reject(cmd, referenceValue, "DUPLICATE", note);
                // Khách chuyển lần thứ hai: tiền thật và là tiền THỪA. Đơn vẫn PAID, vé vẫn đúng — chỉ
                // khoản này phải vào tài khoản treo để chờ hoàn.
                quarantine(cmd, intent, UnmatchedPayments.Reason.DUPLICATE_PAYMENT, note, false);
                yield result;
            }
            case NOT_PENDING -> {
                String note = "Yêu cầu thanh toán đã đóng, trạng thái " + intent.status();
                Result result = reject(cmd, referenceValue, "NOT_PENDING", note);
                quarantine(cmd, intent, UnmatchedPayments.Reason.LATE_PAYMENT, note, false);
                yield result;
            }
            case AMOUNT_MISMATCH -> {
                String note = "Chuyển " + cmd.amountVnd() + "đ nhưng đơn cần " + intent.amountVnd() + "đ";
                Result result = reject(cmd, referenceValue, "AMOUNT_MISMATCH", note);
                quarantine(cmd, intent, UnmatchedPayments.Reason.AMOUNT_MISMATCH, note, false);
                yield result;
            }
        };
    }

    private Result confirmAndNotify(Command cmd, PaymentIntent intent, String referenceValue) {
        if (!intents.updateStatusIfPending(intent)) {
            // Ai đó đã đóng intent giữa lúc ta đọc và lúc ta ghi — thường là job quét hết hạn. Câu
            // UPDATE có điều kiện đã chặn việc ghi đè; ở đây chỉ còn việc nói rõ ra. KHÔNG phát vé,
            // nhưng đây là tiền THẬT đã vào một đơn đã đóng, nên nó phải nằm trong nhật ký ở mức ERROR.
            log.error(
                    "Đơn {} không còn PENDING lúc ghi xác nhận (giao dịch {} của {}, {}đ) — cần đối soát tay",
                    intent.orderId(),
                    cmd.providerTxnId(),
                    cmd.provider(),
                    cmd.amountVnd());
            String note = "Yêu cầu thanh toán bị đóng ngay trước khi ghi nhận";
            Result result = reject(cmd, referenceValue, "NOT_PENDING", note);
            quarantine(cmd, intent, UnmatchedPayments.Reason.LATE_PAYMENT, note, false);
            return result;
        }
        try {
            OrderingPort.Confirmation confirmation = ordering.confirmPayment(intent.orderId());
            if (confirmation == OrderingPort.Confirmation.MANUAL_REVIEW) {
                // Tiền có thật và đã ghi nhận — nên nhật ký vẫn là CONFIRMED, không phải một nhánh
                // từ chối. Cái khác là khách sẽ KHÔNG có vé: đơn đã đóng và ghế đã nhả trước khi
                // webhook tới. Ghi note để người đối soát tìm ra bằng một câu SQL, và log ERROR vì
                // đây là khoản tiền duy nhất trong cả luồng cần người can thiệp.
                String note = "Đơn đã đóng trước khi tiền vào — Ordering chuyển sang MANUAL_REVIEW";
                webhookLog.record(entry(cmd, referenceValue, "CONFIRMED", note));
                log.error(
                        "ĐỐI SOÁT TAY: đơn {} nhận {}đ (giao dịch {} của {}) sau khi đã đóng",
                        intent.orderId(),
                        cmd.amountVnd(),
                        cmd.providerTxnId(),
                        cmd.provider());
                // order.paid KHÔNG được bắn cho đơn này nên sổ cái không biết khoản tiền: phải treo ở
                // đây. Ordering đã tự chuyển đơn sang MANUAL_REVIEW nên không cần gọi flag-review.
                quarantine(cmd, intent, UnmatchedPayments.Reason.ORDER_CLOSED, note, true);
                return new Result("CONFIRMED", true, note);
            }
            webhookLog.record(entry(cmd, referenceValue, "CONFIRMED", null));
        } catch (OrderingPort.OrderingUnavailableException e) {
            // Ném ra để transaction rollback: intent quay về PENDING và nhật ký cũng mất dòng vừa ghi.
            // Nghe có vẻ tiếc, nhưng phương án còn lại tệ hơn nhiều — một intent CONFIRMED mà Ordering
            // không biết là một khách đã trả tiền và vĩnh viễn không có vé.
            log.error("Không báo được sang Ordering cho đơn {}, để payOS giao lại", intent.orderId(), e);
            throw new ApiException(
                    PaymentErrorCode.ORDERING_UNAVAILABLE, "Ordering unavailable, webhook will be retried");
        }
        return new Result("CONFIRMED", true, null);
    }

    /**
     * Đưa một khoản tiền thật mà không thành vé vào tài khoản treo, rồi đánh dấu đơn.
     *
     * <p>Hai việc có độ bền khác nhau và cố ý tách ra: việc ghi {@code unmatched_payments} (kéo theo
     * sự kiện sổ cái) nằm trong transaction của webhook nên không bao giờ mất; việc gọi Ordering là
     * một lời gọi mạng có thể hỏng — hỏng thì khoản tiền vẫn được ghi, cờ {@code order_flagged}
     * vẫn là false, và job đối soát gọi lại. Ném lỗi ra để rollback ở đây sẽ làm mất chính khoản tiền
     * ta đang cố bảo vệ.
     *
     * @param orderAlreadyFlagged Ordering đã tự chuyển đơn sang MANUAL_REVIEW
     */
    private void quarantine(
            Command cmd,
            PaymentIntent intent,
            UnmatchedPayments.Reason reason,
            String note,
            boolean orderAlreadyFlagged) {

        if (SANDBOX.equals(cmd.provider())) {
            log.info("Bỏ qua tài khoản treo cho giao dịch SANDBOX {} — đây không phải tiền thật", cmd.providerTxnId());
            return;
        }
        if (cmd.providerTxnId() == null || cmd.providerTxnId().isBlank()) {
            // Không có mã giao dịch thì không có khoá chống treo trùng. Treo "mù" một khoản không chống
            // trùng được còn tệ hơn là để người đối soát đọc nhật ký: một lần giao lại là hai bút toán.
            log.error(
                    "Khoản {}đ của orderCode {} không có mã giao dịch — KHÔNG tự treo được, cần đối soát tay",
                    cmd.amountVnd(),
                    cmd.payosOrderCode());
            return;
        }
        if (intent == null && cmd.payosOrderCode() < FIRST_ISSUED_ORDER_CODE) {
            log.info(
                    "orderCode {} nằm ngoài dải ta cấp — coi là webhook thử của payOS, không treo",
                    cmd.payosOrderCode());
            return;
        }

        // Khoản không cần đánh dấu đơn (không có đơn, hoặc lý do không đổi trạng thái đơn) được ghi sẵn
        // là "đã xong" để chúng không nằm mãi trong hàng đợi thử lại của job đối soát.
        boolean flagged = orderAlreadyFlagged || intent == null || !reason.flagsOrder();

        UnmatchedPayments.Unmatched row = new UnmatchedPayments.Unmatched(
                UUID.randomUUID(),
                cmd.provider(),
                cmd.providerTxnId(),
                cmd.payosOrderCode(),
                intent == null ? null : intent.orderId(),
                intent == null ? null : intent.reference().value(),
                cmd.amountVnd(),
                intent == null ? null : intent.amountVnd(),
                reason,
                flagged,
                cmd.rawJson(),
                note,
                clock.instant());

        if (!unmatched.recordIfAbsent(row)) {
            log.info(
                    "Giao dịch {} của {} đã nằm trong tài khoản treo từ trước, không ghi lần hai",
                    cmd.providerTxnId(),
                    cmd.provider());
            return;
        }

        log.error(
                "TIỀN TREO [{}]: {}đ (giao dịch {} của {}, orderCode {}, đơn {}) — đã ghi vào tài khoản treo, cần đối soát tay",
                reason,
                cmd.amountVnd(),
                cmd.providerTxnId(),
                cmd.provider(),
                cmd.payosOrderCode(),
                row.orderId());

        if (!flagged) {
            flagOrder(row);
        }
    }

    private void flagOrder(UnmatchedPayments.Unmatched row) {
        try {
            OrderingPort.ReviewFlag flag = ordering.flagForReview(row.orderId(), row.note());
            unmatched.markOrderFlagged(row.id());
            log.warn("Đơn {} → đối soát tay ({}) do khoản tiền treo {}", row.orderId(), flag, row.id());
        } catch (OrderingPort.OrderingUnavailableException e) {
            log.error(
                    "Chưa chuyển được đơn {} sang MANUAL_REVIEW (khoản treo {}); job đối soát sẽ thử lại",
                    row.orderId(),
                    row.id(),
                    e);
        }
    }

    private Result reject(Command cmd, String referenceValue, String outcome, String note) {
        webhookLog.record(entry(cmd, referenceValue, outcome, note));
        // accepted = true: đây là những lý do sẽ KHÔNG khác đi ở lần giao lại thứ hai mươi. Trả 4xx chỉ
        // khiến nhà cung cấp giao lại vô ích và làm ngập log — việc cần làm là một con người nhìn vào
        // hàng đợi unmatched_payments, không phải một lần retry nữa.
        log.warn(
                "Từ chối webhook {} (orderCode {}): {} ({})", cmd.providerTxnId(), cmd.payosOrderCode(), outcome, note);
        return new Result(outcome, true, note);
    }

    private static WebhookLog.Entry entry(Command cmd, String referenceValue, String outcome, String note) {
        return new WebhookLog.Entry(
                cmd.provider(),
                cmd.providerTxnId(),
                cmd.payosOrderCode(),
                referenceValue,
                cmd.amountVnd(),
                cmd.rawJson(),
                outcome,
                note);
    }
}
