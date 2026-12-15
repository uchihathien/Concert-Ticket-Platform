// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment.application.command;

import static com.nexaticket.payment.support.IntentFixtures.CLOCK;
import static com.nexaticket.payment.support.IntentFixtures.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.nexaticket.payment.application.PaymentErrorCode;
import com.nexaticket.payment.application.ReconcileProperties;
import com.nexaticket.payment.domain.model.PaymentIntent;
import com.nexaticket.payment.domain.port.JobLease;
import com.nexaticket.payment.domain.port.OrderingPort;
import com.nexaticket.payment.domain.port.PaymentIntentRepository;
import com.nexaticket.payment.domain.port.UnmatchedPayments;
import com.nexaticket.payment.support.IntentFixtures;
import com.nexaticket.platform.web.error.ApiException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Job đối soát định kỳ: khoá chống chạy chồng, dừng khi payOS hỏng, thử lại việc đánh dấu đơn.
 *
 * <p>Mọi cổng là mock — test này canh <b>điều phối</b> (ai được chạy, dừng khi nào, đánh dấu mốc ra sao).
 * Tính idempotent của từng khoản tiền do {@code ConfirmTransferHandlerTest} và {@code UnmatchedPaymentsIT}
 * canh; câu SQL chọn ứng viên do {@code ReconcileCandidatesIT} canh.
 */
@ExtendWith(MockitoExtension.class)
class ReconcilePaymentsJobTest {

    @Mock
    PaymentIntentRepository intents;

    @Mock
    ReconcileIntentHandler reconcile;

    @Mock
    UnmatchedPayments unmatched;

    @Mock
    OrderingPort ordering;

    @Mock
    JobLease lease;

    ReconcileProperties props;
    ReconcilePaymentsJob job;

    @BeforeEach
    void setUp() {
        props = new ReconcileProperties(null, null, null, null, null, null);
        job = new ReconcilePaymentsJob(intents, reconcile, unmatched, ordering, lease, CLOCK, props);
    }

    private PaymentIntent intent() {
        return IntentFixtures.pending(UUID.randomUUID(), 1_000_000L + (long) (Math.random() * 1_000_000));
    }

    private void leaseFree() {
        when(lease.tryAcquire(eq("payment-reconcile"), anyString(), any(), any()))
                .thenReturn(true);
    }

    private static ConfirmTransferHandler.Result outcome(String outcome) {
        return new ConfirmTransferHandler.Result(outcome, true, null);
    }

    @Nested
    @DisplayName("Khoá chống chạy chồng")
    class Khoa {

        @Test
        @DisplayName(
                "Có lần chạy khác đang giữ khoá: bỏ qua hoàn toàn, không đọc intent, không gọi payOS, KHÔNG nhả khoá của người khác")
        void khoa_dang_bi_giu() {
            when(lease.tryAcquire(eq("payment-reconcile"), anyString(), any(), any()))
                    .thenReturn(false);

            ReconcilePaymentsJob.Summary summary = job.runOnce();

            assertThat(summary.ran()).isFalse();
            verifyNoInteractions(intents, reconcile, unmatched, ordering);
            verify(lease, never()).release(anyString(), anyString(), any());
        }

        @Test
        @DisplayName("Lấy và nhả khoá bằng CÙNG một owner, với hạn khoá từ cấu hình")
        void lay_va_nha_cung_owner() {
            leaseFree();

            job.runOnce();

            ArgumentCaptor<String> acquired = ArgumentCaptor.forClass(String.class);
            ArgumentCaptor<String> released = ArgumentCaptor.forClass(String.class);
            verify(lease).tryAcquire(eq("payment-reconcile"), acquired.capture(), eq(NOW), eq(props.leaseTtl()));
            verify(lease).release(eq("payment-reconcile"), released.capture(), any());
            assertThat(released.getValue()).isEqualTo(acquired.getValue());
        }

        @Test
        @DisplayName("Lỗi bất ngờ giữa chừng: khoá VẪN được nhả (finally) — không treo job tới hết hạn khoá")
        void loi_bat_ngo_van_nha_khoa() {
            leaseFree();
            when(intents.findReconcileCandidates(any(), anyInt())).thenThrow(new IllegalStateException("db down"));

            assertThatThrownBy(() -> job.runOnce()).isInstanceOf(IllegalStateException.class);

            verify(lease).release(eq("payment-reconcile"), anyString(), any());
        }

        @Test
        @DisplayName("Hai tên owner của hai lần chạy liên tiếp là khác nhau — một lần không nhả nhầm khoá của lần kia")
        void owner_moi_moi_lan() {
            leaseFree();

            job.runOnce();
            job.runOnce();

            ArgumentCaptor<String> owners = ArgumentCaptor.forClass(String.class);
            verify(lease, times(2)).tryAcquire(anyString(), owners.capture(), any(), any());
            assertThat(owners.getAllValues().get(0))
                    .isNotEqualTo(owners.getAllValues().get(1));
        }
    }

    @Nested
    @DisplayName("Chọn ứng viên")
    class UngVien {

        @Test
        @DisplayName("Cửa sổ truyền cho repository lấy từ cấu hình và đồng hồ; batch lấy từ cấu hình")
        void cua_so_tu_cau_hinh() {
            leaseFree();

            job.runOnce();

            ArgumentCaptor<PaymentIntentRepository.ReconcileWindow> window =
                    ArgumentCaptor.forClass(PaymentIntentRepository.ReconcileWindow.class);
            verify(intents).findReconcileCandidates(window.capture(), eq(100));
            assertThat(window.getValue().now()).isEqualTo(NOW);
            assertThat(window.getValue().pendingGrace()).isEqualTo(Duration.ofMinutes(2));
            assertThat(window.getValue().recheckInterval()).isEqualTo(Duration.ofMinutes(10));
            assertThat(window.getValue().closedGrace()).isEqualTo(Duration.ofMinutes(5));
            assertThat(window.getValue().lookback()).isEqualTo(Duration.ofDays(3));
        }
    }

    @Nested
    @DisplayName("Đối soát từng intent")
    class TungIntent {

        @Test
        @DisplayName(
                "CONFIRMED → recovered; NOT_PENDING/AMOUNT_MISMATCH → quarantined; NOT_PAID → chỉ đếm đã hỏi. Mọi intent đã hỏi đều được đánh mốc")
        void phan_loai_ket_qua() {
            leaseFree();
            PaymentIntent a = intent();
            PaymentIntent b = intent();
            PaymentIntent c = intent();
            PaymentIntent d = intent();
            when(intents.findReconcileCandidates(any(), anyInt())).thenReturn(List.of(a, b, c, d));
            when(reconcile.handle(a.orderId())).thenReturn(outcome("CONFIRMED"));
            when(reconcile.handle(b.orderId())).thenReturn(outcome("NOT_PENDING"));
            when(reconcile.handle(c.orderId())).thenReturn(outcome("AMOUNT_MISMATCH"));
            when(reconcile.handle(d.orderId())).thenReturn(outcome("NOT_PAID"));

            ReconcilePaymentsJob.Summary summary = job.runOnce();

            assertThat(summary.ran()).isTrue();
            assertThat(summary.checked()).isEqualTo(4);
            assertThat(summary.recovered()).isEqualTo(1);
            assertThat(summary.quarantined()).isEqualTo(2);
            assertThat(summary.failed()).isZero();
            assertThat(summary.providerDown()).isFalse();
            for (PaymentIntent each : List.of(a, b, c, d)) {
                verify(intents).markReconciled(eq(each.orderId()), any());
            }
        }

        @Test
        @DisplayName(
                "payOS không phản hồi: DỪNG CẢ LƯỢT, intent đang hỏi KHÔNG được đánh mốc, các intent sau không bị hỏi")
        void payos_hong_thi_dung_ca_luot() {
            leaseFree();
            PaymentIntent a = intent();
            PaymentIntent b = intent();
            PaymentIntent c = intent();
            when(intents.findReconcileCandidates(any(), anyInt())).thenReturn(List.of(a, b, c));
            when(reconcile.handle(a.orderId())).thenReturn(outcome("NOT_PAID"));
            when(reconcile.handle(b.orderId()))
                    .thenThrow(new ApiException(PaymentErrorCode.PAYOS_UNAVAILABLE, "payOS unavailable"));

            ReconcilePaymentsJob.Summary summary = job.runOnce();

            assertThat(summary.providerDown()).isTrue();
            assertThat(summary.checked()).isEqualTo(1);
            verify(intents).markReconciled(eq(a.orderId()), any());
            // b chưa được hỏi xong nên lượt sau phải hỏi lại: không mốc.
            verify(intents, never()).markReconciled(eq(b.orderId()), any());
            verify(reconcile, never()).handle(c.orderId());
        }

        @Test
        @DisplayName("Lỗi tạm thời của MỘT intent (Ordering sập): đếm failed, KHÔNG đánh mốc, vẫn xử lý intent kế tiếp")
        void loi_mot_intent_khong_chan_ca_luot() {
            leaseFree();
            PaymentIntent a = intent();
            PaymentIntent b = intent();
            when(intents.findReconcileCandidates(any(), anyInt())).thenReturn(List.of(a, b));
            when(reconcile.handle(a.orderId()))
                    .thenThrow(new ApiException(PaymentErrorCode.ORDERING_UNAVAILABLE, "Ordering unavailable"));
            when(reconcile.handle(b.orderId())).thenReturn(outcome("CONFIRMED"));

            ReconcilePaymentsJob.Summary summary = job.runOnce();

            assertThat(summary.failed()).isEqualTo(1);
            assertThat(summary.recovered()).isEqualTo(1);
            assertThat(summary.providerDown()).isFalse();
            // Không mốc ⇒ lượt sau thử lại đúng intent này — khoản tiền không bị "đã hỏi" che mất.
            verify(intents, never()).markReconciled(eq(a.orderId()), any());
            verify(intents).markReconciled(eq(b.orderId()), any());
        }

        @Test
        @DisplayName("RuntimeException bất kỳ của một intent: cũng chỉ là failed, không làm sập job")
        void runtime_exception() {
            leaseFree();
            PaymentIntent a = intent();
            when(intents.findReconcileCandidates(any(), anyInt())).thenReturn(List.of(a));
            when(reconcile.handle(a.orderId())).thenThrow(new IllegalStateException("boom"));

            ReconcilePaymentsJob.Summary summary = job.runOnce();

            assertThat(summary.failed()).isEqualTo(1);
            verify(intents, never()).markReconciled(any(), any());
        }

        @Test
        @DisplayName("Hết NỬA hạn khoá giữa chừng: dừng, phần còn lại để lượt sau (tránh chạy chồng instance khác)")
        void het_nua_han_khoa() {
            leaseFree();
            // Mỗi lần đọc đồng hồ tiến thêm 4 phút; hạn khoá mặc định 10 phút ⇒ mốc dừng là +5 phút.
            // Lần đọc: #1 started, #2 (+4') kiểm hạn → còn, #3 (+8') đánh mốc, #4 (+12') kiểm hạn → quá.
            Clock advancing = new Clock() {
                private Instant now = NOW.minus(Duration.ofMinutes(4));

                @Override
                public ZoneId getZone() {
                    return ZoneOffset.UTC;
                }

                @Override
                public Clock withZone(ZoneId zone) {
                    return this;
                }

                @Override
                public Instant instant() {
                    now = now.plus(Duration.ofMinutes(4));
                    return now;
                }
            };
            ReconcilePaymentsJob slow =
                    new ReconcilePaymentsJob(intents, reconcile, unmatched, ordering, lease, advancing, props);
            PaymentIntent a = intent();
            PaymentIntent b = intent();
            PaymentIntent c = intent();
            when(intents.findReconcileCandidates(any(), anyInt())).thenReturn(List.of(a, b, c));
            when(reconcile.handle(a.orderId())).thenReturn(outcome("NOT_PAID"));

            ReconcilePaymentsJob.Summary summary = slow.runOnce();

            assertThat(summary.checked()).isEqualTo(1);
            verify(reconcile, never()).handle(b.orderId());
            verify(reconcile, never()).handle(c.orderId());
        }
    }

    @Nested
    @DisplayName("Thử lại việc đưa đơn vào MANUAL_REVIEW")
    class ThuLaiDanhDau {

        private UnmatchedPayments.Unmatched row() {
            return new UnmatchedPayments.Unmatched(
                    UUID.randomUUID(),
                    "PAYOS",
                    "TF-" + UUID.randomUUID(),
                    1_000_001L,
                    UUID.randomUUID(),
                    "NT1000001",
                    2_999_999L,
                    3_000_000L,
                    UnmatchedPayments.Reason.AMOUNT_MISMATCH,
                    false,
                    null,
                    "Chuyển thiếu",
                    NOW);
        }

        @Test
        @DisplayName("Khoản treo chưa đánh dấu đơn: gọi lại Ordering rồi markOrderFlagged, tính vào ordersFlagged")
        void danh_dau_lai() {
            leaseFree();
            UnmatchedPayments.Unmatched a = row();
            UnmatchedPayments.Unmatched b = row();
            when(unmatched.findAwaitingOrderFlag(100)).thenReturn(List.of(a, b));
            when(ordering.flagForReview(any(), any())).thenReturn(OrderingPort.ReviewFlag.FLAGGED);

            ReconcilePaymentsJob.Summary summary = job.runOnce();

            assertThat(summary.ordersFlagged()).isEqualTo(2);
            verify(ordering).flagForReview(a.orderId(), "Chuyển thiếu");
            verify(ordering).flagForReview(b.orderId(), "Chuyển thiếu");
            verify(unmatched).markOrderFlagged(a.id());
            verify(unmatched).markOrderFlagged(b.id());
        }

        @Test
        @DisplayName("Ordering vẫn sập: dừng ở khoản ĐẦU TIÊN (không chờ timeout nhiều lần), không đánh dấu khoản nào")
        void ordering_sap_thi_dung() {
            leaseFree();
            UnmatchedPayments.Unmatched a = row();
            UnmatchedPayments.Unmatched b = row();
            when(unmatched.findAwaitingOrderFlag(100)).thenReturn(List.of(a, b));
            when(ordering.flagForReview(a.orderId(), "Chuyển thiếu"))
                    .thenThrow(new OrderingPort.OrderingUnavailableException("timeout", null));

            ReconcilePaymentsJob.Summary summary = job.runOnce();

            assertThat(summary.ordersFlagged()).isZero();
            verify(ordering, never()).flagForReview(eq(b.orderId()), any());
            verify(unmatched, never()).markOrderFlagged(any());
        }

        @Test
        @DisplayName("payOS hỏng giữa lượt: việc thử lại đánh dấu đơn VẪN chạy (hai việc không phụ thuộc nhau)")
        void payos_hong_van_thu_lai_danh_dau() {
            leaseFree();
            PaymentIntent a = intent();
            when(intents.findReconcileCandidates(any(), anyInt())).thenReturn(List.of(a));
            when(reconcile.handle(a.orderId()))
                    .thenThrow(new ApiException(PaymentErrorCode.PAYOS_UNAVAILABLE, "payOS unavailable"));
            UnmatchedPayments.Unmatched pending = row();
            when(unmatched.findAwaitingOrderFlag(100)).thenReturn(List.of(pending));
            when(ordering.flagForReview(any(), any())).thenReturn(OrderingPort.ReviewFlag.ALREADY_FLAGGED);

            ReconcilePaymentsJob.Summary summary = job.runOnce();

            assertThat(summary.providerDown()).isTrue();
            assertThat(summary.ordersFlagged()).isEqualTo(1);
            verify(unmatched).markOrderFlagged(pending.id());
        }
    }
}
