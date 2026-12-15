// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.application.command;

import com.nexaticket.ordering.domain.model.CheckoutSaga;
import com.nexaticket.ordering.domain.port.CheckoutSagaRepository;
import com.nexaticket.ordering.domain.port.InventoryPort;
import com.nexaticket.ordering.domain.port.PaymentPort;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Bù trừ lại các saga mà bù trừ đồng bộ không hoàn tất — lưới an toàn thứ hai (sagas.md §2).
 *
 * <p>Chạy mỗi 30 giây. Có hai nguồn saga cần dọn:
 *
 * <ol>
 *   <li><b>{@code COMPENSATION_PENDING}</b> — bù trừ đã thử và hỏng (inventory-service không phản
 *       hồi đúng lúc rollback). Không có job này ghế kẹt ở {@code RESERVED} cho tới khi
 *       {@code payment_expires_at} hết hạn 15 phút sau.
 *   <li><b>{@code STARTED} quá hạn (G2)</b> — tiến trình chết <i>giữa chừng</i>, trước cả khi kịp
 *       đánh dấu {@code COMPENSATION_PENDING}. Nhóm này nguy hiểm hơn nhóm trên: đơn chưa được ghi
 *       nên {@code payment_expires_at} — lưới thứ ba — <b>không tồn tại</b>, và ghế {@code RESERVED}
 *       ở inventory-service không có hạn nào. Nếu job không nhìn tới chúng thì ghế mất vĩnh viễn.
 * </ol>
 *
 * <h2>Vì sao tin được rằng saga STARTED quá hạn là đã chết</h2>
 *
 * <p>Mỗi bước saga ghi {@code updated_at} <i>trước</i> khi gọi mạng, nên saga còn sống không nằm yên
 * lâu hơn một lời gọi (tối đa vài chục giây). {@link OrderingProperties#sagaStartedTimeout()} được
 * ép dài hơn mức đó. Nếu dù vậy vẫn nhầm một saga chỉ chậm, an toàn vẫn được giữ ở
 * {@link OrderTransactions#persistOrder}: việc nhận saga đổi {@code STARTED → COMPENSATION_PENDING}
 * nên tiến trình gốc đến muộn không chốt được {@code COMPLETED}, đơn của nó rollback, và khách chỉ
 * phải thử lại — còn hơn một đơn nằm trên ghế đã bị nhả cho người khác.
 *
 * <p>Không có {@code @Transactional} bao ngoài, cùng lý do với {@link PlaceOrderHandler}: các lời
 * gọi mạng ở đây không được giữ kết nối database. Nhiều instance chạy cùng lúc là an toàn: việc nhận
 * saga {@code STARTED} là một câu {@code UPDATE ... RETURNING} nguyên tử, và mọi bù trừ đều idempotent.
 */
@Service
public class CompensationSweeper {

    private static final Logger log = LoggerFactory.getLogger(CompensationSweeper.class);
    private static final int BATCH_SIZE = 50;

    /** Chờ một nhịp trước khi thử lại: bù trừ vừa hỏng thì bên kia nhiều khả năng vẫn đang hỏng. */
    private static final Duration BACKOFF = Duration.ofSeconds(30);

    static final String STALE_REASON = "Saga kẹt ở STARTED quá hạn: tiến trình nghi đã chết giữa chừng";

    private final CheckoutSagaRepository sagas;
    private final InventoryPort inventory;
    private final PaymentPort payments;
    private final OrderTransactions tx;
    private final Clock clock;
    private final Duration startedTimeout;

    public CompensationSweeper(
            CheckoutSagaRepository sagas,
            InventoryPort inventory,
            PaymentPort payments,
            OrderTransactions tx,
            Clock clock,
            OrderingProperties properties) {
        this.sagas = sagas;
        this.inventory = inventory;
        this.payments = payments;
        this.tx = tx;
        this.clock = clock;
        this.startedTimeout = properties.sagaStartedTimeout();
    }

    /**
     * @return số saga đã bù trừ xong ở lượt này
     */
    public int runOnce() {
        Instant now = clock.instant();

        // Nhận saga STARTED quá hạn TRƯỚC: việc nhận đẩy chúng sang COMPENSATION_PENDING với
        // updated_at = bây giờ, nên truy vấn thứ hai (updated_at <= now - 30s) không nhận trùng.
        List<CheckoutSaga> stale = sagas.claimStaleStarted(now.minus(startedTimeout), BATCH_SIZE, STALE_REASON);
        for (CheckoutSaga saga : stale) {
            log.warn(
                    "Saga {} kẹt ở STARTED quá {} (ghế đã đặt: {}, intent đã mở: {}) — bù trừ",
                    saga.orderId(),
                    startedTimeout,
                    saga.isSeatsReserved(),
                    saga.isPaymentIntentOpen());
        }

        List<CheckoutSaga> work = new ArrayList<>(stale);
        work.addAll(sagas.claimCompensationPending(now.minus(BACKOFF), BATCH_SIZE));

        int compensated = 0;
        for (CheckoutSaga saga : work) {
            try {
                if (saga.isPaymentIntentOpen()) {
                    payments.cancelIntent(saga.orderId());
                }
                if (saga.isSeatsReserved()) {
                    inventory.cancelReservation(saga.orderId());
                }
                saga.compensated();
                compensated++;
            } catch (RuntimeException e) {
                log.warn("Bù trừ lại saga {} vẫn hỏng (lần {})", saga.orderId(), saga.attempts() + 1, e);
                saga.compensationFailed(e.toString());
            }
            tx.updateSaga(saga);
        }
        return compensated;
    }
}
