// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.inventory.application.command;

import com.nexaticket.inventory.domain.port.SeatHoldRepository;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Nhả các đặt chỗ đã quá hạn mà vẫn {@code RESERVED} — lưới cuối cùng của G2.
 *
 * <p>Bốn lưới nhả ghế sau khi đã đặt chỗ, theo thứ tự tin cậy giảm dần: Ordering bù trừ đồng bộ →
 * job quét saga của Ordering → đơn hết hạn sau 15 phút → <b>job này</b>. Ba lưới đầu đều nằm ở
 * Ordering và cùng chết nếu Ordering chết; job này nằm ở Inventory, dựa vào dữ liệu của chính
 * Inventory, nên không phụ thuộc vào việc Ordering còn nhớ gì.
 *
 * <p>Mỗi đặt chỗ được nhả trong transaction riêng ({@link SettleReservationHandler#expire}), nên một
 * dòng hỏng không chặn cả lô và nhiều instance chạy song song là an toàn: điều kiện
 * {@code WHERE status = 'RESERVED'} chỉ cho một bên thắng.
 *
 * <p>Việc nhả được ghi mức {@code WARN}: một đặt chỗ hết hạn là dấu hiệu một lưới phía trên đã hỏng,
 * không phải sinh hoạt bình thường.
 */
@Service
public class ExpireReservationsJob {

    private static final Logger log = LoggerFactory.getLogger(ExpireReservationsJob.class);
    private static final int BATCH_SIZE = 100;

    private final SeatHoldRepository holds;
    private final SettleReservationHandler settle;
    private final Clock clock;

    public ExpireReservationsJob(SeatHoldRepository holds, SettleReservationHandler settle, Clock clock) {
        this.holds = holds;
        this.settle = settle;
        this.clock = clock;
    }

    /**
     * @return số đặt chỗ lần này thực sự nhả — trả về để test khẳng định được, không phải chờ và đoán
     */
    public int runOnce() {
        List<UUID> due = holds.findExpiredReservations(clock.instant(), BATCH_SIZE);
        int released = 0;
        for (UUID orderId : due) {
            try {
                if (settle.expire(orderId)) {
                    released++;
                    log.warn("Đặt chỗ của đơn {} quá hạn mà vẫn RESERVED — đã nhả ghế (EXPIRED)", orderId);
                }
            } catch (RuntimeException e) {
                // Một dòng hỏng không được chặn cả lô; lượt sau sẽ thử lại vì nó vẫn RESERVED.
                log.error("Không nhả được đặt chỗ quá hạn của đơn {}", orderId, e);
            }
        }
        return released;
    }
}
