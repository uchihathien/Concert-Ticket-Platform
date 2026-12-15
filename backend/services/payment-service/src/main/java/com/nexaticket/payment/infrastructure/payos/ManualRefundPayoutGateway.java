// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment.infrastructure.payos;

import com.nexaticket.payment.domain.port.RefundPayoutGateway;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Hoàn tiền bằng chuyển khoản tay — vì payOS (cấu hình hiện tại) không có API hoàn tiền hay chi hộ.
 *
 * <p>Không chuyển đồng nào. Chỉ báo lệnh cần được người chuyển; admin chuyển từ internet banking rồi xác nhận
 * với mã giao dịch ngân hàng ở {@code POST /v1/platform/refund-transfers/{id}/complete}. Đây là chỗ sẽ thay
 * khi có provider hoàn tiền thật.
 */
@Component
public class ManualRefundPayoutGateway implements RefundPayoutGateway {

    @Override
    public String providerName() {
        return "MANUAL";
    }

    @Override
    public Initiation initiate(UUID transferKey, long amountVnd) {
        return Initiation.pending(null);
    }
}
