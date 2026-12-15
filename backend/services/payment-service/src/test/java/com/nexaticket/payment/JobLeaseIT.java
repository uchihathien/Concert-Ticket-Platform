// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexaticket.payment.domain.port.JobLease;
import com.nexaticket.payment.support.PaymentTestBase;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Khoá thuê của job nền trên PostgreSQL thật — chỗ "hai instance cùng chạy một job" được quyết định.
 *
 * <p>Tên khoá ngẫu nhiên cho từng ca: dòng {@code job_leases} tồn tại giữa các lần chạy (container dùng lại).
 */
class JobLeaseIT extends PaymentTestBase {

    private static final Duration TTL = Duration.ofMinutes(5);

    @Autowired
    JobLease lease;

    private static String name() {
        return "it-" + UUID.randomUUID();
    }

    private long contendFor(String name, int contenders) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(contenders);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        try {
            for (int i = 0; i < contenders; i++) {
                String owner = "worker-" + i;
                results.add(pool.submit(() -> {
                    start.await();
                    return lease.tryAcquire(name, owner, Instant.now(), TTL);
                }));
            }
            start.countDown();

            long winners = 0;
            for (Future<Boolean> result : results) {
                if (result.get()) {
                    winners++;
                }
            }
            return winners;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("Người đầu lấy được; người thứ hai bị từ chối khi khoá còn hạn")
    void mot_nguoi_thang() {
        String name = name();
        Instant now = Instant.now();

        assertThat(lease.tryAcquire(name, "a", now, TTL)).isTrue();
        assertThat(lease.tryAcquire(name, "b", now, TTL)).isFalse();
    }

    @Test
    @DisplayName("Chính chủ lấy lại khi khoá còn hạn cũng bị từ chối — một lần chạy không chồng lên chính nó")
    void khong_chong_len_chinh_no() {
        String name = name();
        Instant now = Instant.now();

        assertThat(lease.tryAcquire(name, "a", now, TTL)).isTrue();
        assertThat(lease.tryAcquire(name, "a", now, TTL)).isFalse();
    }

    @Test
    @DisplayName("Người không phải chủ nhả khoá: không có tác dụng, khoá vẫn thuộc chủ cũ")
    void nha_nham_khong_co_tac_dung() {
        String name = name();
        Instant now = Instant.now();
        lease.tryAcquire(name, "a", now, TTL);

        lease.release(name, "b", now);

        assertThat(lease.tryAcquire(name, "c", now, TTL)).isFalse();
    }

    @Test
    @DisplayName("Chủ nhả khoá: người khác lấy được ngay, không phải chờ hết hạn")
    void chu_nha_khoa() {
        String name = name();
        Instant now = Instant.now();
        lease.tryAcquire(name, "a", now, TTL);

        lease.release(name, "a", now);

        assertThat(lease.tryAcquire(name, "b", now, TTL)).isTrue();
    }

    @Test
    @DisplayName("Chủ chết giữa chừng (không nhả): hết hạn thì người khác lấy được — job không bị treo vĩnh viễn")
    void het_han_thi_lay_lai_duoc() {
        String name = name();
        Instant longAgo = Instant.now().minus(Duration.ofHours(1));
        assertThat(lease.tryAcquire(name, "dead", longAgo, Duration.ofSeconds(30)))
                .isTrue();

        assertThat(lease.tryAcquire(name, "alive", Instant.now(), TTL)).isTrue();
    }

    @Test
    @DisplayName("Hai tên khoá khác nhau độc lập — khoá của job này không chặn job kia")
    void ten_khac_nhau_doc_lap() {
        Instant now = Instant.now();

        assertThat(lease.tryAcquire(name(), "a", now, TTL)).isTrue();
        assertThat(lease.tryAcquire(name(), "a", now, TTL)).isTrue();
    }

    @Test
    @DisplayName("16 luồng cùng giành một khoá chưa tồn tại: ĐÚNG MỘT bên thắng")
    void tranh_chap_chi_mot_thang() throws Exception {
        assertThat(contendFor(name(), 16)).isEqualTo(1);
    }

    @Test
    @DisplayName("16 luồng cùng giành một khoá ĐÃ HẾT HẠN: vẫn đúng một bên thắng")
    void tranh_chap_khoa_het_han() throws Exception {
        String name = name();
        lease.tryAcquire(name, "dead", Instant.now().minus(Duration.ofHours(1)), Duration.ofSeconds(30));

        assertThat(contendFor(name, 16)).isEqualTo(1);
    }
}
