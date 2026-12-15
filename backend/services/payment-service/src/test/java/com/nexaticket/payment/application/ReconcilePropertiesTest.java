// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Cấu hình đối soát: mặc định hợp lý, và giá trị vô lý nổ ngay lúc khởi động thay vì âm thầm hỏi sai. */
class ReconcilePropertiesTest {

    private static ReconcileProperties with(
            Duration pending, Duration recheck, Duration closed, Duration lookback, Duration lease, Integer batch) {
        return new ReconcileProperties(pending, recheck, closed, lookback, lease, batch);
    }

    @Test
    @DisplayName("Không cấu hình gì: mặc định 2 phút / 10 phút / 5 phút / 3 ngày / khoá 10 phút / batch 100")
    void mac_dinh() {
        ReconcileProperties props = new ReconcileProperties(null, null, null, null, null, null);

        assertThat(props.pendingGrace()).isEqualTo(Duration.ofMinutes(2));
        assertThat(props.recheckInterval()).isEqualTo(Duration.ofMinutes(10));
        assertThat(props.closedGrace()).isEqualTo(Duration.ofMinutes(5));
        assertThat(props.lookback()).isEqualTo(Duration.ofDays(3));
        assertThat(props.leaseTtl()).isEqualTo(Duration.ofMinutes(10));
        assertThat(props.batchSize()).isEqualTo(100);
    }

    @Test
    @DisplayName("recheck-interval bằng 0 hoặc âm: từ chối — nghĩa là hỏi lại mọi intent ở MỌI lần chạy")
    void recheck_khong_duong() {
        assertThatThrownBy(() -> with(null, Duration.ZERO, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("recheck-interval");
        assertThatThrownBy(() -> with(null, Duration.ofMinutes(-1), null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("pending-grace hoặc closed-grace âm: từ chối")
    void grace_am() {
        assertThatThrownBy(() -> with(Duration.ofSeconds(-1), null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> with(null, null, Duration.ofSeconds(-1), null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("lookback dưới 1 giờ: từ chối — ngắn hơn hạn thanh toán thì bỏ sót đúng những intent vừa hết hạn")
    void lookback_qua_ngan() {
        assertThatThrownBy(() -> with(null, null, null, Duration.ofMinutes(59), null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("lookback");
        assertThat(with(null, null, null, Duration.ofHours(1), null, null).lookback())
                .isEqualTo(Duration.ofHours(1));
    }

    @Test
    @DisplayName("lease-ttl dưới 30 giây: từ chối")
    void lease_qua_ngan() {
        assertThatThrownBy(() -> with(null, null, null, null, Duration.ofSeconds(29), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("lease-ttl");
        assertThat(with(null, null, null, null, Duration.ofSeconds(30), null).leaseTtl())
                .isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    @DisplayName("batch-size ngoài 1..1000: từ chối; biên 1 và 1000 hợp lệ")
    void batch_ngoai_khoang() {
        assertThatThrownBy(() -> with(null, null, null, null, null, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> with(null, null, null, null, null, 1_001))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(with(null, null, null, null, null, 1).batchSize()).isEqualTo(1);
        assertThat(with(null, null, null, null, null, 1_000).batchSize()).isEqualTo(1_000);
    }
}
