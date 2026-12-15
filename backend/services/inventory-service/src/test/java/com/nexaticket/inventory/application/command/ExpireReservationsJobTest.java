// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.inventory.application.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nexaticket.inventory.domain.port.SeatHoldRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Lưới cuối của G2: dọn các đặt chỗ quá hạn mà vẫn RESERVED. */
class ExpireReservationsJobTest {

    private static final Instant NOW = Instant.parse("2026-10-22T10:00:00Z");

    private final SeatHoldRepository holds = mock(SeatHoldRepository.class);
    private final SettleReservationHandler settle = mock(SettleReservationHandler.class);
    private final ExpireReservationsJob job =
            new ExpireReservationsJob(holds, settle, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    @DisplayName("Không có gì quá hạn: không gọi nhả, trả 0")
    void khong_co_gi() {
        when(holds.findExpiredReservations(NOW, 100)).thenReturn(List.of());

        assertThat(job.runOnce()).isZero();

        verify(settle, never()).expire(any());
    }

    @Test
    @DisplayName("Mốc quét là đồng hồ hiện tại, lô tối đa 100; nhả từng đặt chỗ quá hạn")
    void nha_tung_dat_cho() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        when(holds.findExpiredReservations(NOW, 100)).thenReturn(List.of(a, b));
        when(settle.expire(a)).thenReturn(true);
        when(settle.expire(b)).thenReturn(true);

        assertThat(job.runOnce()).isEqualTo(2);

        verify(settle).expire(a);
        verify(settle).expire(b);
    }

    @Test
    @DisplayName("Bên khác đã chốt/huỷ trước (expire trả false): không đếm là đã nhả")
    void bi_ben_khac_thang() {
        UUID raced = UUID.randomUUID();
        when(holds.findExpiredReservations(NOW, 100)).thenReturn(List.of(raced));
        when(settle.expire(raced)).thenReturn(false);

        assertThat(job.runOnce()).isZero();
    }

    @Test
    @DisplayName("Một đặt chỗ hỏng không chặn các đặt chỗ sau trong cùng lô")
    void mot_dong_hong_khong_chan_lo() {
        UUID broken = UUID.randomUUID();
        UUID healthy = UUID.randomUUID();
        when(holds.findExpiredReservations(NOW, 100)).thenReturn(List.of(broken, healthy));
        when(settle.expire(broken)).thenThrow(new IllegalStateException("db chet"));
        when(settle.expire(healthy)).thenReturn(true);

        assertThat(job.runOnce()).isEqualTo(1);

        verify(settle).expire(healthy);
    }
}
