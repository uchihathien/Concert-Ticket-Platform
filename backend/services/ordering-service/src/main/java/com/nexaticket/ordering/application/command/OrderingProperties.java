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
 * @param sagaStartedTimeout saga nằm yên ở {@code STARTED} lâu hơn mức này thì coi là tiến trình đã
 *     chết giữa chừng (G2) và job quét bù trừ nó. Phải dài hơn thời gian tối đa một saga còn sống có
 *     thể mất giữa hai lần ghi — ba lời gọi nội bộ cộng một lời gọi payment — nếu không job sẽ nhả
 *     ghế của một saga đang chạy bình thường; hàm khởi tạo từ chối cấu hình như vậy.
 */
@ConfigurationProperties(prefix = "nexaticket.ordering")
public record OrderingProperties(
        Duration paymentWindow, Duration remoteTimeout, Duration paymentTimeout, Duration sagaStartedTimeout) {

    /** Dư thêm để pause GC, hàng đợi kết nối và lệch đồng hồ không biến saga khoẻ thành "đã chết". */
    private static final Duration SAGA_SLACK = Duration.ofSeconds(30);

    public OrderingProperties {
        paymentWindow = paymentWindow == null ? Duration.ofMinutes(15) : paymentWindow;
        remoteTimeout = remoteTimeout == null ? Duration.ofSeconds(2) : remoteTimeout;
        paymentTimeout = paymentTimeout == null ? Duration.ofSeconds(15) : paymentTimeout;
        sagaStartedTimeout = sagaStartedTimeout == null ? Duration.ofMinutes(2) : sagaStartedTimeout;

        Duration longestStep =
                remoteTimeout.multipliedBy(2).plus(paymentTimeout).plus(SAGA_SLACK);
        if (sagaStartedTimeout.compareTo(longestStep) <= 0) {
            throw new IllegalArgumentException("nexaticket.ordering.saga-started-timeout ("
                    + sagaStartedTimeout
                    + ") phải dài hơn "
                    + longestStep
                    + " (2 × remote-timeout + payment-timeout + 30s), nếu không job quét sẽ nhả ghế của saga"
                    + " còn đang chạy");
        }
    }
}
