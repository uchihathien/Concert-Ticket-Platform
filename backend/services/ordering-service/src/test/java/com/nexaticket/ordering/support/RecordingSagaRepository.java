// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.support;

import com.nexaticket.ordering.domain.model.CheckoutSaga;
import com.nexaticket.ordering.domain.model.SagaStatus;
import com.nexaticket.ordering.domain.port.CheckoutSagaRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Kho saga trong bộ nhớ, ghi lại <b>ảnh chụp</b> trạng thái ở từng lần ghi.
 *
 * <p>Saga là đối tượng khả biến: mock thường chỉ thấy trạng thái cuối cùng. Thứ cần khẳng định ở
 * đây là cờ đã được ghi xuống TRƯỚC lời gọi mạng — nên phải chụp lại ngay lúc ghi.
 */
public class RecordingSagaRepository implements CheckoutSagaRepository {

    /** Ảnh chụp một lần ghi. */
    public record Snapshot(String op, SagaStatus status, boolean seatsReserved, boolean intentOpen, int attempts) {}

    public final List<Snapshot> writes = new ArrayList<>();
    public final List<CheckoutSaga> pending = new ArrayList<>();
    public Instant lastNotUpdatedSince;
    public int lastBatchSize;

    /** Saga STARTED quá hạn mà lần quét kế tiếp sẽ nhận. */
    public final List<CheckoutSaga> stale = new ArrayList<>();

    public Instant lastStaleBefore;
    public int lastStaleBatchSize;
    public String lastStaleReason;

    /** Đặt false để mô phỏng "job quét đã nhận saga này" — {@code updateIfStatus} thua. */
    public boolean completionWins = true;

    @Override
    public void save(CheckoutSaga saga) {
        writes.add(snapshot("save", saga));
    }

    @Override
    public List<CheckoutSaga> claimStaleStarted(Instant notUpdatedSince, int batchSize, String reason) {
        this.lastStaleBefore = notUpdatedSince;
        this.lastStaleBatchSize = batchSize;
        this.lastStaleReason = reason;
        return List.copyOf(stale);
    }

    @Override
    public boolean updateIfStatus(CheckoutSaga saga, SagaStatus expected) {
        if (!completionWins) {
            return false;
        }
        writes.add(snapshot("updateIfStatus", saga));
        return true;
    }

    @Override
    public void update(CheckoutSaga saga) {
        writes.add(snapshot("update", saga));
    }

    @Override
    public Optional<CheckoutSaga> findByOrderId(UUID orderId) {
        return Optional.empty();
    }

    @Override
    public List<CheckoutSaga> claimCompensationPending(Instant notUpdatedSince, int batchSize) {
        this.lastNotUpdatedSince = notUpdatedSince;
        this.lastBatchSize = batchSize;
        return List.copyOf(pending);
    }

    public Snapshot last() {
        return writes.get(writes.size() - 1);
    }

    private static Snapshot snapshot(String op, CheckoutSaga saga) {
        return new Snapshot(op, saga.status(), saga.isSeatsReserved(), saga.isPaymentIntentOpen(), saga.attempts());
    }
}
