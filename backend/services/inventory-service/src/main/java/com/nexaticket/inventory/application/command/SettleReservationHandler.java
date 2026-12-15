// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.inventory.application.command;

import com.nexaticket.inventory.domain.model.SeatHold;
import com.nexaticket.inventory.domain.port.AvailabilityPublisher;
import com.nexaticket.inventory.domain.port.SeatHoldRepository;
import com.nexaticket.inventory.domain.port.SeatRepository;
import com.nexaticket.inventory.domain.port.SessionInventoryRepository;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * RESERVED → SOLD sau khi thanh toán xác nhận, và huỷ đặt chỗ khi saga hỏng.
 *
 * <p>Cả hai đường đều idempotent: webhook thanh toán có thể đến hai lần (payOS retry cho tới khi
 * nhận 2xx), và bước bù trừ của saga có thể chạy lại. Tính idempotent nằm ở
 * {@code updateReservationStatus} — nó trả 0 khi bản ghi đã ở trạng thái đích, nên lần gọi thứ hai
 * không làm gì thêm.
 *
 * <p><b>Không có đặt chỗ nào cũng là thành công</b>, không phải 404. Hai lý do, và cả hai đều đã
 * cắn thật:
 *
 * <ul>
 *   <li>Saga ghi cờ {@code seatsReserved} TRƯỚC khi gọi Inventory, nên nó có thể bù trừ một việc
 *       chưa từng xảy ra. Ném lỗi ở đây đẩy saga vào {@code COMPENSATION_PENDING} vĩnh viễn vì một
 *       việc vốn không cần làm.
 *   <li>Người gọi giờ là một consumer message nằm trong transaction của chính nó. Một
 *       {@code ApiException} bay qua ranh giới {@code @Transactional} lồng nhau sẽ đánh dấu
 *       transaction là rollback-only; consumer bắt lỗi rồi trả về bình thường vẫn nhận
 *       {@code UnexpectedRollbackException} lúc commit, message bị giao lại, và vòng lặp đó không
 *       bao giờ dừng.
 * </ul>
 */
@Service
public class SettleReservationHandler {

    private final SeatHoldRepository holds;
    private final SeatRepository seats;
    private final SessionInventoryRepository sessions;
    private final AvailabilityPublisher publisher;
    private final Clock clock;

    public SettleReservationHandler(
            SeatHoldRepository holds,
            SeatRepository seats,
            SessionInventoryRepository sessions,
            AvailabilityPublisher publisher,
            Clock clock) {
        this.holds = holds;
        this.seats = seats;
        this.sessions = sessions;
        this.publisher = publisher;
        this.clock = clock;
    }

    /** @return true nếu lần gọi này thực sự chốt chỗ; false nếu đã chốt rồi hoặc không có đặt chỗ */
    @Transactional
    public boolean settle(UUID orderId) {
        SeatHold hold = holdOf(orderId).orElse(null);
        if (hold == null || holds.updateReservationStatus(orderId, "SETTLED", clock.instant()) == 0) {
            return false;
        }
        seats.markSold(hold.seatIds());
        // Không bump version: RESERVED và SOLD đều là "không mua được", client không thấy khác gì.
        return true;
    }

    /**
     * Bù trừ khi saga checkout hỏng, hoặc khi đơn đóng: chỗ về AVAILABLE, hạn mức của khách được
     * trả lại.
     *
     * @return true nếu lần gọi này thực sự nhả chỗ; false nếu đã nhả rồi hoặc không có đặt chỗ nào
     */
    @Transactional
    public boolean cancel(UUID orderId) {
        return release(orderId, "CANCELLED");
    }

    /**
     * Nhả đặt chỗ đã quá hạn mà không ai chốt hay huỷ (G2) — lưới cuối cùng, do job dọn gọi.
     *
     * <p>Khác {@link #cancel} đúng ở trạng thái đích: {@code EXPIRED} nghĩa là "hạn tự dọn, không ai
     * yêu cầu", tức một lưới phía trên (saga của Ordering, hết hạn đơn) đã không chạy. Giữ riêng để
     * người vận hành đếm được và điều tra, thay vì lẫn vào các lần huỷ bình thường.
     *
     * <p>Idempotent và an toàn khi hai instance cùng dọn: điều kiện {@code WHERE status = 'RESERVED'}
     * khiến chỉ một bên đổi được trạng thái; bên kia nhận 0 hàng và dừng.
     *
     * @return true nếu lần gọi này thực sự nhả chỗ; false nếu đã chốt, đã huỷ, hoặc đã nhả rồi
     */
    @Transactional
    public boolean expire(UUID orderId) {
        return release(orderId, "EXPIRED");
    }

    /**
     * Đơn đã được hoàn tiền: ghế về AVAILABLE để bán lại. Đặt chỗ {@code SETTLED} (đơn đã PAID) hoặc còn
     * {@code RESERVED} (đơn MANUAL_REVIEW giữ ghế, hoặc ghế vừa được giành lại) → {@code REFUNDED}.
     *
     * <p>Idempotent bằng {@code WHERE status = ANY(SETTLED, RESERVED)}: sự kiện {@code order.refunded} giao lại,
     * hay hai instance cùng nhận, thì đúng một lần đổi được trạng thái và đúng một lần nhả ghế — lần hai thấy
     * REFUNDED, nhận 0 hàng và dừng, nên ghế đã được bán cho người khác trong khoảng đó không bị nhả lần hai.
     *
     * @return true nếu lần gọi này thực sự nhả ghế
     */
    @Transactional
    public boolean refund(UUID orderId) {
        SeatHold hold = holdOf(orderId).orElse(null);
        if (hold == null
                || holds.transitionReservation(
                                orderId, java.util.List.of("SETTLED", "RESERVED"), "REFUNDED", clock.instant())
                        == 0) {
            return false;
        }
        seats.release(hold.seatIds());
        bumpAndPublish(hold.eventSessionId());
        return true;
    }

    /** Kết cục giành lại ghế. Mọi giá trị đều là thành công; thất bại là {@code ApiException}. */
    public enum Reclaim {
        /** Lần gọi này giành lại (hoặc chốt) được ghế. */
        RECLAIMED,
        /** Đặt chỗ đã SETTLED từ trước — gọi lặp. */
        ALREADY_SETTLED
    }

    /**
     * Giành lại ghế cho một đơn đã bị nhả (EXPIRED/CANCELLED) nhưng admin xác nhận tiền đã vào đúng đơn.
     *
     * <p><b>All-or-nothing</b>: chỉ thành công khi <b>mọi</b> ghế của đơn còn AVAILABLE. Nếu thiếu dù một ghế
     * (đã bán cho người khác) thì ném {@code SEAT_UNAVAILABLE} và <b>rollback toàn bộ</b> — không ghế nào đổi
     * trạng thái, nên không có đơn nào giữ nửa số ghế. Khi đó chỉ còn đường hoàn tiền.
     *
     * <p>Đặt chỗ còn {@code RESERVED} (đơn MANUAL_REVIEW vẫn giữ ghế) thì chỉ chốt như {@link #settle}. Đặt chỗ
     * {@code REFUNDED} không bao giờ được hồi sinh. Idempotent: {@code SETTLED} trả {@link Reclaim#ALREADY_SETTLED}.
     */
    @Transactional
    public Reclaim reclaim(UUID orderId) {
        String status = holds.findReservationStatus(orderId).orElse(null);
        SeatHold hold = holdOf(orderId).orElse(null);
        if (status == null || hold == null) {
            throw new com.nexaticket.platform.web.error.ApiException(
                    com.nexaticket.inventory.application.InventoryErrorCode.SEAT_UNAVAILABLE,
                    "Đơn " + orderId + " không có đặt chỗ nào để giành lại");
        }
        if ("SETTLED".equals(status)) {
            return Reclaim.ALREADY_SETTLED;
        }
        if ("RESERVED".equals(status)) {
            settle(orderId);
            return Reclaim.RECLAIMED;
        }
        if (!"CANCELLED".equals(status) && !"EXPIRED".equals(status)) {
            throw new com.nexaticket.platform.web.error.ApiException(
                    com.nexaticket.inventory.application.InventoryErrorCode.SEAT_UNAVAILABLE,
                    "Đặt chỗ của đơn " + orderId + " đã " + status + ", không giành lại được");
        }

        int reclaimed = seats.reclaim(hold.seatIds(), hold.userId());
        if (reclaimed != hold.seatIds().size()) {
            // Throw để rollback phần ghế đã giành được — all-or-nothing.
            throw new com.nexaticket.platform.web.error.ApiException(
                    com.nexaticket.inventory.application.InventoryErrorCode.SEAT_UNAVAILABLE,
                    "Chỉ giành lại được " + reclaimed + "/" + hold.seatIds().size() + " ghế của đơn " + orderId);
        }
        if (holds.transitionReservation(orderId, java.util.List.of("CANCELLED", "EXPIRED"), "SETTLED", clock.instant())
                == 0) {
            throw new com.nexaticket.platform.web.error.ApiException(
                    com.nexaticket.inventory.application.InventoryErrorCode.SEAT_UNAVAILABLE,
                    "Đặt chỗ của đơn " + orderId + " vừa đổi trạng thái, thử lại");
        }
        bumpAndPublish(hold.eventSessionId());
        return Reclaim.RECLAIMED;
    }

    private void bumpAndPublish(UUID sessionId) {
        long version = sessions.bumpAvailabilityVersion(sessionId);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                publisher.availabilityChanged(sessionId, version);
            }
        });
    }

    private boolean release(UUID orderId, String terminalStatus) {
        SeatHold hold = holdOf(orderId).orElse(null);
        if (hold == null || holds.updateReservationStatus(orderId, terminalStatus, clock.instant()) == 0) {
            return false;
        }
        seats.release(hold.seatIds());

        UUID sessionId = hold.eventSessionId();
        long version = sessions.bumpAvailabilityVersion(sessionId);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                publisher.availabilityChanged(sessionId, version);
            }
        });
        return true;
    }

    private Optional<SeatHold> holdOf(UUID orderId) {
        return holds.findHoldIdByOrder(orderId).flatMap(holds::findById);
    }
}
