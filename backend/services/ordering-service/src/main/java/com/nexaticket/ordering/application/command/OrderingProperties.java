// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ordering.application.command;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Tham số vận hành của checkout.
 *
 * @param paymentWindow khách có bao lâu để chuyển khoản. Cũng là lưới an toàn cuối cùng của saga:
 *     hết hạn này thì ghế được nhả dù mọi cơ chế bù trừ khác đã hỏng.
 * @param remoteTimeout hạn cho mỗi lời gọi nội bộ. Ngắn là cố ý — khách đang chờ màn hình, và
 *     retry trong luồng đồng bộ sẽ vượt ngân sách thời gian của họ (sagas.md §2).
 * @param paymentTimeout hạn riêng cho lời gọi mở payment intent. Payment phải gọi ra payOS qua
 *     Internet (connect 3s + read 10s ở payment-service), nên dùng chung 2s của các lời gọi nội bộ
 *     khác thì Ordering bỏ cuộc trong khi link thanh toán vẫn đang được mở — khách thấy "Payment
 *     unavailable" dù payOS đã tạo link. Hạn này phải dài hơn tổng hạn payOS của payment-service.
 */
@ConfigurationProperties(prefix = "nexaticket.ordering")
public record OrderingProperties(Duration paymentWindow, Duration remoteTimeout, Duration paymentTimeout) {

    public OrderingProperties {
        paymentWindow = paymentWindow == null ? Duration.ofMinutes(15) : paymentWindow;
        remoteTimeout = remoteTimeout == null ? Duration.ofSeconds(2) : remoteTimeout;
        paymentTimeout = paymentTimeout == null ? Duration.ofSeconds(15) : paymentTimeout;
    }
}
