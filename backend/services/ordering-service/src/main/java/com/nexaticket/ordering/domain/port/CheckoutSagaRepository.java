// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.domain.port;

import com.nexaticket.ordering.domain.model.CheckoutSaga;
import com.nexaticket.ordering.domain.model.SagaStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CheckoutSagaRepository {

    void save(CheckoutSaga saga);

    void update(CheckoutSaga saga);

    Optional<CheckoutSaga> findByOrderId(UUID orderId);

    /**
     * Các saga cần bù trừ lại — lưới an toàn thứ hai (sagas.md §2).
     *
     * <p>{@code FOR UPDATE SKIP LOCKED} để nhiều instance chạy job cùng lúc mà không bù trừ trùng.
     */
    List<CheckoutSaga> claimCompensationPending(Instant notUpdatedSince, int batchSize);

    /**
     * Nhận các saga kẹt ở {@code STARTED} quá hạn — tiến trình đã chết giữa chừng (G2).
     *
     * <p>Khác {@link #claimCompensationPending}: việc nhận là <b>một câu {@code UPDATE ... RETURNING}
     * nguyên tử</b> chuyển {@code STARTED → COMPENSATION_PENDING} và đẩy {@code updated_at} lên bây
     * giờ. Hai instance cùng quét thì mỗi saga chỉ về một bên, và chính việc đổi trạng thái là chốt
     * chặn tiến trình gốc (nếu thực ra chỉ chậm chứ chưa chết) ghi tiếp {@code COMPLETED} — xem
     * {@link #updateIfStatus}.
     *
     * @param notUpdatedSince chỉ nhận saga mà bước gần nhất đã cũ hơn mốc này
     * @param reason lý do ghi vào {@code last_error} để người vận hành biết saga này do job quét nhận
     * @return các saga vừa được nhận, đã ở trạng thái {@code COMPENSATION_PENDING}
     */
    List<CheckoutSaga> claimStaleStarted(Instant notUpdatedSince, int batchSize, String reason);

    /**
     * Ghi trạng thái saga <b>chỉ khi</b> trong database nó vẫn đang ở {@code expected}.
     *
     * <p>Dùng để chốt {@code COMPLETED}: nếu job quét đã nhận saga này (coi như đã chết) và nhả ghế,
     * tiến trình gốc đến muộn không được ghi đơn lên trên ghế đã nhả.
     *
     * @return false nếu saga đã bị đổi trạng thái bởi bên khác — người gọi phải coi như thua
     */
    boolean updateIfStatus(CheckoutSaga saga, SagaStatus expected);
}
