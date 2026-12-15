// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment.application.command;

import com.nexaticket.payment.application.PaymentErrorCode;
import com.nexaticket.payment.application.ReconcileProperties;
import com.nexaticket.payment.domain.model.PaymentIntent;
import com.nexaticket.payment.domain.port.JobLease;
import com.nexaticket.payment.domain.port.OrderingPort;
import com.nexaticket.payment.domain.port.PaymentIntentRepository;
import com.nexaticket.payment.domain.port.UnmatchedPayments;
import com.nexaticket.platform.web.error.ApiException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Đối soát định kỳ với payOS: lưới an toàn cho mọi khoản tiền webhook không mang về được.
 *
 * <h2>Nó bắt những gì</h2>
 *
 * <ul>
 *   <li><b>Webhook mất</b> (deploy đúng lúc tiền vào, payOS hết lượt giao lại, môi trường không có
 *       URL công khai): intent PENDING mà payOS báo đã thu thì được xác nhận như thể webhook tới.
 *   <li><b>Tiền vào link đã đóng</b>: intent CANCELLED/EXPIRED mà payOS báo đã thu thì đi qua
 *       {@link ConfirmTransferHandler} và rơi vào nhánh tiền treo + MANUAL_REVIEW — thay vì chỉ lộ ra
 *       khi khách gọi lên khiếu nại.
 *   <li><b>Đơn chưa kịp chuyển sang MANUAL_REVIEW</b> vì Ordering không phản hồi lúc khoản treo được
 *       ghi: job gọi lại.
 * </ul>
 *
 * <h2>Chạy nhiều instance, chạy chồng, chạy lại</h2>
 *
 * <p>Ba lớp, từ ngoài vào trong, và chỉ lớp trong cùng là lớp <b>đúng đắn</b>:
 *
 * <ol>
 *   <li><b>Khoá thuê</b> ({@link JobLease}): một lần chạy tại một thời điểm trên toàn cụm. Có hạn nên
 *       instance chết giữa chừng không treo job. Đây là lớp tối ưu — tránh hai instance cùng gọi
 *       payOS cho cùng một tập intent.
 *   <li><b>Mốc {@code last_reconciled_at}</b>: intent vừa hỏi không bị hỏi lại ngay, và intent đóng
 *       rời danh sách sau một lần hỏi muộn hơn hạn link. Hạn chế số lời gọi, không phải tính đúng.
 *   <li><b>Idempotency theo giao dịch</b>: {@code unique (provider, provider_txn_id)} trên
 *       {@code unmatched_payments} và {@code payment_intents}, cùng câu UPDATE có điều kiện
 *       {@code status = 'PENDING'}. Hai lần chạy chồng nhau, hoặc job chạy cùng lúc với webhook, cho
 *       cùng kết quả như một lần: một khoản tiền chỉ được xác nhận hoặc treo một lần.
 * </ol>
 *
 * <p>Vì lớp trong cùng, hạn của khoá thuê có thể hết giữa lần chạy mà không gây hậu quả gì ngoài vài
 * lời gọi thừa. Cũng vì vậy job tự dừng ở nửa hạn khoá thay vì cố chạy cho hết.
 *
 * <p><b>payOS không phản hồi thì dừng cả lượt</b>, không bỏ qua từng intent: gọi tiếp một dịch vụ đang
 * hỏng chỉ làm chậm lượt chạy và ngập log. Các intent chưa được hỏi (chưa có mốc) tự nằm lại danh sách.
 */
@Service
public class ReconcilePaymentsJob {

    static final String LEASE_NAME = "payment-reconcile";

    private static final Logger log = LoggerFactory.getLogger(ReconcilePaymentsJob.class);

    private final PaymentIntentRepository intents;
    private final ReconcileIntentHandler reconcile;
    private final UnmatchedPayments unmatched;
    private final OrderingPort ordering;
    private final JobLease lease;
    private final Clock clock;
    private final ReconcileProperties props;

    public ReconcilePaymentsJob(
            PaymentIntentRepository intents,
            ReconcileIntentHandler reconcile,
            UnmatchedPayments unmatched,
            OrderingPort ordering,
            JobLease lease,
            Clock clock,
            ReconcileProperties props) {
        this.intents = intents;
        this.reconcile = reconcile;
        this.unmatched = unmatched;
        this.ordering = ordering;
        this.lease = lease;
        this.clock = clock;
        this.props = props;
    }

    /**
     * @param ran false nếu một lần chạy khác đang giữ khoá thuê
     * @param checked số intent đã hỏi payOS xong
     * @param recovered intent PENDING mà payOS báo đã thu và nay đã được xác nhận
     * @param quarantined khoản tiền vào link đã đóng / thiếu tiền, nay nằm trong tài khoản treo
     * @param failed intent hỏng vì lỗi tạm thời (Ordering, mạng) — không có mốc nên lượt sau thử lại
     * @param ordersFlagged đơn vừa được chuyển sang MANUAL_REVIEW ở lượt thử lại
     * @param providerDown payOS không phản hồi nên lượt chạy bị cắt ngang
     */
    public record Summary(
            boolean ran,
            int checked,
            int recovered,
            int quarantined,
            int failed,
            int ordersFlagged,
            boolean providerDown) {

        static Summary skipped() {
            return new Summary(false, 0, 0, 0, 0, 0, false);
        }
    }

    /** @return kết quả để test khẳng định được, thay vì phải chờ và đoán */
    public Summary runOnce() {
        Instant started = clock.instant();
        String owner = UUID.randomUUID().toString();
        if (!lease.tryAcquire(LEASE_NAME, owner, started, props.leaseTtl())) {
            log.debug("Đối soát payOS: có lần chạy khác đang giữ khoá, bỏ qua");
            return Summary.skipped();
        }
        try {
            return reconcileAll(started);
        } finally {
            lease.release(LEASE_NAME, owner, clock.instant());
        }
    }

    private Summary reconcileAll(Instant started) {
        // Dừng ở nửa hạn khoá: sau đó khoá có thể đã hết và instance khác bắt đầu chạy.
        Instant deadline = started.plus(props.leaseTtl().dividedBy(2));

        List<PaymentIntent> candidates = intents.findReconcileCandidates(
                new PaymentIntentRepository.ReconcileWindow(
                        started, props.pendingGrace(), props.recheckInterval(), props.closedGrace(), props.lookback()),
                props.batchSize());

        int checked = 0;
        int recovered = 0;
        int quarantined = 0;
        int failed = 0;
        boolean providerDown = false;

        for (PaymentIntent intent : candidates) {
            if (clock.instant().isAfter(deadline)) {
                log.info("Đối soát payOS: hết nửa hạn khoá, dừng ở {}/{} intent", checked, candidates.size());
                break;
            }
            try {
                ConfirmTransferHandler.Result result = reconcile.handle(intent.orderId());
                intents.markReconciled(intent.orderId(), clock.instant());
                checked++;
                switch (result.outcome()) {
                    case "CONFIRMED" -> {
                        recovered++;
                        log.warn("Đối soát: đơn {} đã trả tiền mà webhook không tới — đã xác nhận", intent.orderId());
                    }
                    case "NOT_PENDING", "AMOUNT_MISMATCH" -> {
                        quarantined++;
                        log.error(
                                "Đối soát: link của đơn {} có tiền nhưng không xác nhận được ({}) — đã treo, cần đối soát tay",
                                intent.orderId(),
                                result.outcome());
                    }
                    default -> {
                        // NOT_PAID, UNKNOWN_REFERENCE, DUPLICATE: không có tiền nào cần xử lý.
                    }
                }
            } catch (ApiException e) {
                if (e.errorCode() == PaymentErrorCode.PAYOS_UNAVAILABLE) {
                    providerDown = true;
                    log.warn("Đối soát payOS: payOS không phản hồi, dừng lượt này");
                    break;
                }
                failed++;
                log.warn("Đối soát đơn {} chưa xong ({}), lượt sau thử lại", intent.orderId(), e.errorCode());
            } catch (RuntimeException e) {
                failed++;
                log.warn("Đối soát đơn {} hỏng, lượt sau thử lại", intent.orderId(), e);
            }
        }

        int flagged = retryOrderFlags();
        Summary summary = new Summary(true, checked, recovered, quarantined, failed, flagged, providerDown);
        if (checked > 0 || failed > 0 || flagged > 0) {
            log.info("Đối soát payOS xong: {}", summary);
        }
        return summary;
    }

    /**
     * Gọi lại Ordering cho những khoản treo mà lúc webhook tới Ordering không phản hồi.
     *
     * <p>Dừng ở lỗi đầu tiên: Ordering đang hỏng thì gọi tiếp những khoản còn lại chỉ là chờ hết
     * timeout nhiều lần. Chúng vẫn ở trong hàng đợi và lượt sau thử lại.
     */
    private int retryOrderFlags() {
        int flagged = 0;
        for (UnmatchedPayments.Unmatched row : unmatched.findAwaitingOrderFlag(props.batchSize())) {
            try {
                ordering.flagForReview(row.orderId(), row.note());
                unmatched.markOrderFlagged(row.id());
                flagged++;
            } catch (OrderingPort.OrderingUnavailableException e) {
                log.warn("Chưa đưa được đơn {} vào MANUAL_REVIEW, lượt sau thử lại", row.orderId(), e);
                break;
            }
        }
        return flagged;
    }
}
