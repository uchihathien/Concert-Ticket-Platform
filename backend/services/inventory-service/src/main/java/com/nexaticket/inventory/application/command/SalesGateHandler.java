// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.inventory.application.command;

import com.nexaticket.inventory.domain.port.SessionSalesGate;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Dừng và mở lại việc nhận người mua mới cho một suất, theo lệnh của Catalog.
 *
 * <p><b>Dừng bán không đụng tới một chỗ nào.</b> Ghế đã bán vẫn là của người mua, giữ chỗ đang sống
 * vẫn sống tới hết hạn của nó, đặt chỗ đang chờ thanh toán vẫn chờ. Thứ duy nhất đổi là cửa giữ chỗ
 * — nơi mọi lượt mua mới phải đi qua. Nhả ghế hay hoàn tiền cho một sự kiện đã huỷ là nghiệp vụ
 * khác, có chủ khác, và không được rơi ra như tác dụng phụ của một message.
 */
@Service
public class SalesGateHandler {

    private final SessionSalesGate gate;

    public SalesGateHandler(SessionSalesGate gate) {
        this.gate = gate;
    }

    @Transactional
    public void halt(UUID eventSessionId, Instant haltedAt, String reason) {
        gate.halt(eventSessionId, haltedAt, reason);
    }

    @Transactional
    public void resume(UUID eventSessionId, Instant publishedAt) {
        gate.resume(eventSessionId, publishedAt);
    }
}
