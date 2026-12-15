// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment.application;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Cấu hình job đối soát định kỳ với payOS.
 *
 * <p>Mọi giá trị có mặc định hợp lý và được kiểm ở constructor: một cấu hình sai ở đây không làm
 * service hỏng, nó làm job <b>âm thầm hỏi quá nhiều</b> (gọi thừa payOS, có thể bị giới hạn lượt) hoặc
 * <b>âm thầm không hỏi đủ</b> (khoản tiền bị bỏ sót lâu hơn) — đều là kiểu lỗi chỉ lộ ra khi có tiền
 * thật nằm sai chỗ, nên cho nổ sớm.
 *
 * @param pendingGrace intent PENDING chỉ bị hỏi sau khi mở được chừng này — webhook thường tới trong
 *     vài giây, hỏi sớm hơn là gọi thừa
 * @param recheckInterval không hỏi lại một intent trong khoảng này
 * @param closedGrace intent đã đóng được coi là "xong" khi đã hỏi lại sau {@code expiresAt} cộng
 *     chừng này
 * @param lookback không xét intent đóng cũ hơn mức này
 * @param leaseTtl hạn của khoá thuê. Một lần chạy dài hơn hạn này có thể bị instance khác chạy chồng —
 *     vô hại về đúng đắn (mọi việc đều idempotent theo từng dòng), chỉ tốn lời gọi
 * @param batchSize số intent tối đa mỗi lần chạy; phần còn lại để lần sau, nên một đống tồn đọng
 *     không biến thành một cơn bão lời gọi ra payOS
 */
@ConfigurationProperties(prefix = "nexaticket.payment.reconcile")
public record ReconcileProperties(
        Duration pendingGrace,
        Duration recheckInterval,
        Duration closedGrace,
        Duration lookback,
        Duration leaseTtl,
        Integer batchSize) {

    public ReconcileProperties {
        pendingGrace = pendingGrace == null ? Duration.ofMinutes(2) : pendingGrace;
        recheckInterval = recheckInterval == null ? Duration.ofMinutes(10) : recheckInterval;
        closedGrace = closedGrace == null ? Duration.ofMinutes(5) : closedGrace;
        lookback = lookback == null ? Duration.ofDays(3) : lookback;
        leaseTtl = leaseTtl == null ? Duration.ofMinutes(10) : leaseTtl;
        batchSize = batchSize == null ? Integer.valueOf(100) : batchSize;

        if (pendingGrace.isNegative() || closedGrace.isNegative()) {
            throw new IllegalArgumentException("pending-grace và closed-grace không được âm");
        }
        if (recheckInterval.isZero() || recheckInterval.isNegative()) {
            // Bằng 0 nghĩa là hỏi lại MỖI lần chạy, mãi mãi, mọi intent trong cửa sổ.
            throw new IllegalArgumentException("recheck-interval phải dương");
        }
        if (lookback.compareTo(Duration.ofHours(1)) < 0) {
            // Ngắn hơn hạn thanh toán của đơn thì job sẽ bỏ sót chính những intent vừa hết hạn.
            throw new IllegalArgumentException("lookback phải ít nhất 1 giờ, nhận " + lookback);
        }
        if (leaseTtl.compareTo(Duration.ofSeconds(30)) < 0) {
            throw new IllegalArgumentException("lease-ttl phải ít nhất 30 giây, nhận " + leaseTtl);
        }
        if (batchSize < 1 || batchSize > 1_000) {
            throw new IllegalArgumentException("batch-size phải trong 1..1000, nhận " + batchSize);
        }
    }
}
