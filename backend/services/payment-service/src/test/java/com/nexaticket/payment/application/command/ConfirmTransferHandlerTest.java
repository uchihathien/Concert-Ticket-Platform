// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment.application.command;

import static com.nexaticket.payment.support.IntentFixtures.AMOUNT;
import static com.nexaticket.payment.support.IntentFixtures.CLOCK;
import static com.nexaticket.payment.support.IntentFixtures.NOW;
import static com.nexaticket.payment.support.IntentFixtures.ORDER_CODE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.nexaticket.payment.application.PaymentErrorCode;
import com.nexaticket.payment.domain.model.PaymentIntent;
import com.nexaticket.payment.domain.model.PaymentStatus;
import com.nexaticket.payment.domain.port.OrderingPort;
import com.nexaticket.payment.domain.port.PaymentIntentRepository;
import com.nexaticket.payment.domain.port.UnmatchedPayments;
import com.nexaticket.payment.domain.port.WebhookLog;
import com.nexaticket.payment.support.IntentFixtures;
import com.nexaticket.platform.web.error.ApiException;
import java.util.Optional;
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
 * Đối chiếu một lần báo có — chỗ tiền thật gặp phần mềm.
 *
 * <p>Mọi cổng ra đều là mock: test này canh <b>quyết định</b> của handler (có báo Ordering không, ghi
 * nhật ký gì, có treo tiền không, trả "thôi giao lại" hay ném), còn việc câu SQL có đúng không thì
 * {@code PayosPaymentFlowIT} và {@code UnmatchedPaymentsIT} canh trên PostgreSQL thật.
 */
@ExtendWith(MockitoExtension.class)
class ConfirmTransferHandlerTest {

    private static final String PROVIDER = "PAYOS";
    private static final String TXN = "TF230204212323";
    private static final String RAW = "{\"raw\":true}";

    @Mock
    PaymentIntentRepository intents;

    @Mock
    OrderingPort ordering;

    @Mock
    WebhookLog webhookLog;

    @Mock
    UnmatchedPayments unmatched;

    ConfirmTransferHandler handler;

    UUID orderId;

    @BeforeEach
    void setUp() {
        handler = new ConfirmTransferHandler(intents, ordering, webhookLog, unmatched, CLOCK);
        orderId = UUID.randomUUID();
        // Mặc định khoản tiền là MỚI: một mock trả false sẽ âm thầm biến mọi ca thành "đã treo từ trước".
        lenient().when(unmatched.recordIfAbsent(any())).thenReturn(true);
        lenient().when(ordering.flagForReview(any(), any())).thenReturn(OrderingPort.ReviewFlag.FLAGGED);
    }

    private ConfirmTransferHandler.Command command(long amountVnd) {
        return new ConfirmTransferHandler.Command(PROVIDER, TXN, ORDER_CODE, amountVnd, RAW);
    }

    private PaymentIntent givenIntent(PaymentIntent intent) {
        when(intents.findByPayosOrderCode(ORDER_CODE)).thenReturn(Optional.of(intent));
        when(intents.orderOfTransaction(PROVIDER, TXN)).thenReturn(Optional.empty());
        return intent;
    }

    private WebhookLog.Entry loggedEntry() {
        ArgumentCaptor<WebhookLog.Entry> captor = ArgumentCaptor.forClass(WebhookLog.Entry.class);
        verify(webhookLog).record(captor.capture());
        return captor.getValue();
    }

    private UnmatchedPayments.Unmatched quarantined() {
        ArgumentCaptor<UnmatchedPayments.Unmatched> captor = ArgumentCaptor.forClass(UnmatchedPayments.Unmatched.class);
        verify(unmatched).recordIfAbsent(captor.capture());
        return captor.getValue();
    }

    @Nested
    @DisplayName("Đường thường")
    class DuongThuong {

        @Test
        @DisplayName("Trả đủ: ghi CONFIRMED, báo Ordering đúng đơn, nhật ký mang đủ dữ kiện, KHÔNG treo tiền")
        void tra_du_thi_xac_nhan_va_bao_ordering() {
            PaymentIntent intent = givenIntent(IntentFixtures.pending(orderId, ORDER_CODE));
            when(intents.updateStatusIfPending(intent)).thenReturn(true);
            when(ordering.confirmPayment(orderId)).thenReturn(OrderingPort.Confirmation.PAID);

            ConfirmTransferHandler.Result result = handler.handle(command(AMOUNT));

            assertThat(result.outcome()).isEqualTo("CONFIRMED");
            assertThat(result.accepted()).isTrue();
            assertThat(result.note()).isNull();
            assertThat(intent.status()).isEqualTo(PaymentStatus.CONFIRMED);
            // Thời điểm xác nhận lấy từ Clock được tiêm, không từ đồng hồ hệ thống.
            assertThat(intent.confirmedAt()).isEqualTo(NOW);
            verify(ordering).confirmPayment(orderId);
            verify(ordering, never()).flagForReview(any(), any());
            verifyNoInteractions(unmatched);

            WebhookLog.Entry entry = loggedEntry();
            assertThat(entry.outcome()).isEqualTo("CONFIRMED");
            assertThat(entry.provider()).isEqualTo(PROVIDER);
            assertThat(entry.providerTxnId()).isEqualTo(TXN);
            assertThat(entry.payosOrderCode()).isEqualTo(ORDER_CODE);
            assertThat(entry.reference()).isEqualTo("NT1000001");
            assertThat(entry.amountVnd()).isEqualTo(AMOUNT);
            assertThat(entry.rawJson()).isEqualTo(RAW);
        }

        @Test
        @DisplayName("Trả THỪA: vẫn xác nhận và ghi đúng số đã trả, không phải số của đơn")
        void tra_thua_van_xac_nhan() {
            PaymentIntent intent = givenIntent(IntentFixtures.pending(orderId, ORDER_CODE));
            when(intents.updateStatusIfPending(intent)).thenReturn(true);
            when(ordering.confirmPayment(orderId)).thenReturn(OrderingPort.Confirmation.PAID);

            ConfirmTransferHandler.Result result = handler.handle(command(AMOUNT + 1));

            assertThat(result.outcome()).isEqualTo("CONFIRMED");
            assertThat(intent.paidAmountVnd()).isEqualTo(AMOUNT + 1);
            assertThat(loggedEntry().amountVnd()).isEqualTo(AMOUNT + 1);
        }

        @Test
        @DisplayName("Ordering báo ALREADY_PAID: vẫn là CONFIRMED, không có ghi chú đối soát, không treo")
        void ordering_da_paid_tu_truoc() {
            PaymentIntent intent = givenIntent(IntentFixtures.pending(orderId, ORDER_CODE));
            when(intents.updateStatusIfPending(intent)).thenReturn(true);
            when(ordering.confirmPayment(orderId)).thenReturn(OrderingPort.Confirmation.ALREADY_PAID);

            ConfirmTransferHandler.Result result = handler.handle(command(AMOUNT));

            assertThat(result.outcome()).isEqualTo("CONFIRMED");
            assertThat(result.note()).isNull();
            assertThat(loggedEntry().note()).isNull();
            verifyNoInteractions(unmatched);
        }
    }

    @Nested
    @DisplayName("Tiền vào muộn: phải vào tài khoản treo, đơn sang MANUAL_REVIEW")
    class TienVaoMuon {

        @Test
        @DisplayName("Ordering chuyển MANUAL_REVIEW: nhật ký CONFIRMED + treo ORDER_CLOSED (đơn đã được đánh dấu rồi)")
        void ordering_manual_review_thi_ghi_chu_va_treo() {
            PaymentIntent intent = givenIntent(IntentFixtures.pending(orderId, ORDER_CODE));
            when(intents.updateStatusIfPending(intent)).thenReturn(true);
            when(ordering.confirmPayment(orderId)).thenReturn(OrderingPort.Confirmation.MANUAL_REVIEW);

            ConfirmTransferHandler.Result result = handler.handle(command(AMOUNT));

            assertThat(result.outcome()).isEqualTo("CONFIRMED");
            assertThat(result.accepted()).isTrue();
            assertThat(result.note()).contains("MANUAL_REVIEW");
            WebhookLog.Entry entry = loggedEntry();
            assertThat(entry.outcome()).isEqualTo("CONFIRMED");
            assertThat(entry.note()).contains("MANUAL_REVIEW");

            // order.paid KHÔNG bắn cho đơn này, nên nếu không treo ở đây thì sổ cái không bao giờ biết.
            UnmatchedPayments.Unmatched row = quarantined();
            assertThat(row.reason()).isEqualTo(UnmatchedPayments.Reason.ORDER_CLOSED);
            assertThat(row.orderId()).isEqualTo(orderId);
            assertThat(row.amountVnd()).isEqualTo(AMOUNT);
            assertThat(row.orderAlreadyFlagged()).isTrue();
            // Ordering đã tự chuyển đơn; gọi flag-review nữa là thừa.
            verify(ordering, never()).flagForReview(any(), any());
            verify(unmatched, never()).markOrderFlagged(any());
        }

        @Test
        @DisplayName("Intent đã HẾT HẠN: NOT_PENDING, không xác nhận, TREO tiền và đưa đơn sang MANUAL_REVIEW")
        void intent_het_han_thi_treo_tien() {
            PaymentIntent intent = givenIntent(IntentFixtures.closed(orderId, ORDER_CODE, PaymentStatus.EXPIRED));

            ConfirmTransferHandler.Result result = handler.handle(command(AMOUNT));

            assertThat(result.outcome()).isEqualTo("NOT_PENDING");
            assertThat(result.accepted()).isTrue();
            assertThat(result.note()).contains("EXPIRED");
            assertThat(intent.status()).isEqualTo(PaymentStatus.EXPIRED);
            verify(intents, never()).updateStatusIfPending(any());
            verify(ordering, never()).confirmPayment(any());
            assertThat(loggedEntry().outcome()).isEqualTo("NOT_PENDING");

            UnmatchedPayments.Unmatched row = quarantined();
            assertThat(row.reason()).isEqualTo(UnmatchedPayments.Reason.LATE_PAYMENT);
            assertThat(row.orderId()).isEqualTo(orderId);
            assertThat(row.providerTxnId()).isEqualTo(TXN);
            assertThat(row.amountVnd()).isEqualTo(AMOUNT);
            assertThat(row.expectedAmountVnd()).isEqualTo(AMOUNT);
            assertThat(row.detectedAt()).isEqualTo(NOW);
            assertThat(row.orderAlreadyFlagged()).isFalse();
            verify(ordering).flagForReview(orderId, row.note());
            verify(unmatched).markOrderFlagged(row.id());
        }

        @Test
        @DisplayName("Intent đã HUỶ: NOT_PENDING, treo LATE_PAYMENT, không báo xác nhận")
        void intent_da_huy_thi_treo_tien() {
            givenIntent(IntentFixtures.closed(orderId, ORDER_CODE, PaymentStatus.CANCELLED));

            ConfirmTransferHandler.Result result = handler.handle(command(AMOUNT));

            assertThat(result.outcome()).isEqualTo("NOT_PENDING");
            assertThat(result.note()).contains("CANCELLED");
            verify(ordering, never()).confirmPayment(any());
            assertThat(quarantined().reason()).isEqualTo(UnmatchedPayments.Reason.LATE_PAYMENT);
            verify(ordering).flagForReview(eq(orderId), any());
        }

        @Test
        @DisplayName("Thua cuộc đua với job hết hạn: NOT_PENDING, KHÔNG xác nhận, nhưng tiền vẫn được treo")
        void thua_cuoc_dua_voi_job_het_han() {
            // Đọc thấy PENDING, nhưng câu UPDATE có điều kiện không ghi được: job quét hết hạn đã đóng
            // intent giữa lúc đọc và lúc ghi. Báo Ordering "đã trả" ở đây là phát vé cho một đơn đã đóng.
            PaymentIntent intent = givenIntent(IntentFixtures.pending(orderId, ORDER_CODE));
            when(intents.updateStatusIfPending(intent)).thenReturn(false);

            ConfirmTransferHandler.Result result = handler.handle(command(AMOUNT));

            assertThat(result.outcome()).isEqualTo("NOT_PENDING");
            assertThat(result.accepted()).isTrue();
            verify(ordering, never()).confirmPayment(any());
            assertThat(loggedEntry().outcome()).isEqualTo("NOT_PENDING");
            assertThat(quarantined().reason()).isEqualTo(UnmatchedPayments.Reason.LATE_PAYMENT);
            verify(ordering).flagForReview(eq(orderId), any());
        }
    }

    @Nested
    @DisplayName("Từ chối có lý do")
    class TuChoi {

        @Test
        @DisplayName(
                "orderCode trong dải ta cấp nhưng không có intent: UNKNOWN_REFERENCE, TREO tiền, không đơn để đánh dấu")
        void order_code_la() {
            when(intents.findByPayosOrderCode(ORDER_CODE)).thenReturn(Optional.empty());

            ConfirmTransferHandler.Result result = handler.handle(command(AMOUNT));

            assertThat(result.outcome()).isEqualTo("UNKNOWN_REFERENCE");
            assertThat(result.accepted()).isTrue();
            WebhookLog.Entry entry = loggedEntry();
            assertThat(entry.reference()).isNull();
            // Mã link vẫn phải có trong nhật ký — đúng những lần không khớp mới là lúc cần nó nhất.
            assertThat(entry.payosOrderCode()).isEqualTo(ORDER_CODE);
            verify(ordering, never()).confirmPayment(any());

            UnmatchedPayments.Unmatched row = quarantined();
            assertThat(row.reason()).isEqualTo(UnmatchedPayments.Reason.UNKNOWN_ORDER_CODE);
            assertThat(row.orderId()).isNull();
            assertThat(row.expectedAmountVnd()).isNull();
            assertThat(row.orderAlreadyFlagged()).isTrue();
            verify(ordering, never()).flagForReview(any(), any());
        }

        @Test
        @DisplayName(
                "Trả thiếu MỘT đồng: AMOUNT_MISMATCH, intent vẫn PENDING, TREO phần đã nhận, đơn sang MANUAL_REVIEW")
        void tra_thieu_mot_dong() {
            PaymentIntent intent = givenIntent(IntentFixtures.pending(orderId, ORDER_CODE));

            ConfirmTransferHandler.Result result = handler.handle(command(AMOUNT - 1));

            assertThat(result.outcome()).isEqualTo("AMOUNT_MISMATCH");
            assertThat(result.accepted()).isTrue();
            assertThat(result.note()).contains(String.valueOf(AMOUNT - 1)).contains(String.valueOf(AMOUNT));
            assertThat(intent.status()).isEqualTo(PaymentStatus.PENDING);
            verify(intents, never()).updateStatusIfPending(any());
            verify(ordering, never()).confirmPayment(any());

            UnmatchedPayments.Unmatched row = quarantined();
            assertThat(row.reason()).isEqualTo(UnmatchedPayments.Reason.AMOUNT_MISMATCH);
            // Số treo là số THỰC NHẬN, không phải số đơn cần: bút toán sổ cái phải khớp tiền trong ngân hàng.
            assertThat(row.amountVnd()).isEqualTo(AMOUNT - 1);
            assertThat(row.expectedAmountVnd()).isEqualTo(AMOUNT);
            verify(ordering).flagForReview(orderId, row.note());
            verify(unmatched).markOrderFlagged(row.id());
        }

        @Test
        @DisplayName(
                "Mã giao dịch đã ghi nhận cho ĐƠN KHÁC: DUPLICATE, không chạm intent, KHÔNG treo (đã tính cho đơn kia)")
        void ma_giao_dich_cua_don_khac() {
            UUID otherOrder = UUID.randomUUID();
            PaymentIntent intent = IntentFixtures.pending(orderId, ORDER_CODE);
            when(intents.findByPayosOrderCode(ORDER_CODE)).thenReturn(Optional.of(intent));
            when(intents.orderOfTransaction(PROVIDER, TXN)).thenReturn(Optional.of(otherOrder));

            ConfirmTransferHandler.Result result = handler.handle(command(AMOUNT));

            assertThat(result.outcome()).isEqualTo("DUPLICATE");
            assertThat(result.note()).contains(otherOrder.toString());
            assertThat(intent.status()).isEqualTo(PaymentStatus.PENDING);
            verify(intents, never()).updateStatusIfPending(any());
            verifyNoInteractions(ordering, unmatched);
        }

        @Test
        @DisplayName("Mã giao dịch đã ghi nhận cho CHÍNH đơn này: DUPLICATE, không treo")
        void ma_giao_dich_cua_chinh_don_nay() {
            when(intents.findByPayosOrderCode(ORDER_CODE))
                    .thenReturn(Optional.of(IntentFixtures.confirmed(orderId, ORDER_CODE, TXN)));
            when(intents.orderOfTransaction(PROVIDER, TXN)).thenReturn(Optional.of(orderId));

            ConfirmTransferHandler.Result result = handler.handle(command(AMOUNT));

            assertThat(result.outcome()).isEqualTo("DUPLICATE");
            assertThat(result.accepted()).isTrue();
            assertThat(loggedEntry().outcome()).isEqualTo("DUPLICATE");
            verifyNoInteractions(ordering, unmatched);
        }

        @Test
        @DisplayName("Webhook giao lại lần hai: DUPLICATE, KHÔNG báo Ordering lần nữa, KHÔNG treo lần hai")
        void webhook_giao_lai_khong_xac_nhan_hai_lan() {
            givenIntent(IntentFixtures.confirmed(orderId, ORDER_CODE, TXN));

            ConfirmTransferHandler.Result result = handler.handle(command(AMOUNT));

            assertThat(result.outcome()).isEqualTo("DUPLICATE");
            verify(intents, never()).updateStatusIfPending(any());
            verifyNoInteractions(ordering, unmatched);
        }

        @Test
        @DisplayName("Giao dịch KHÁC trên đơn đã nhận tiền: DUPLICATE_PAYMENT vào tài khoản treo, đơn PAID giữ nguyên")
        void giao_dich_thu_hai_tren_don_da_tra() {
            givenIntent(IntentFixtures.confirmed(orderId, ORDER_CODE, "TF-CU"));

            ConfirmTransferHandler.Result result = handler.handle(command(AMOUNT));

            assertThat(result.outcome()).isEqualTo("DUPLICATE");
            assertThat(result.note()).contains("TF-CU").contains("đối soát tay");

            UnmatchedPayments.Unmatched row = quarantined();
            assertThat(row.reason()).isEqualTo(UnmatchedPayments.Reason.DUPLICATE_PAYMENT);
            assertThat(row.amountVnd()).isEqualTo(AMOUNT);
            // Khoản dư của một đơn ĐÃ PAID không làm đơn đó có vấn đề — không được đẩy nó sang MANUAL_REVIEW.
            assertThat(row.orderAlreadyFlagged()).isTrue();
            verifyNoInteractions(ordering);
        }
    }

    @Nested
    @DisplayName("Treo tiền: những chỗ KHÔNG được treo, và khi Ordering hỏng")
    class TreoTien {

        @Test
        @DisplayName(
                "Ordering không phản hồi lúc đánh dấu đơn: KHÔNG ném (không mất khoản tiền), chưa markOrderFlagged")
        void ordering_hong_khi_danh_dau_thi_khong_rollback() {
            givenIntent(IntentFixtures.closed(orderId, ORDER_CODE, PaymentStatus.EXPIRED));
            when(ordering.flagForReview(any(), any()))
                    .thenThrow(new OrderingPort.OrderingUnavailableException("timeout", null));

            ConfirmTransferHandler.Result[] holder = new ConfirmTransferHandler.Result[1];
            assertThatCode(() -> holder[0] = handler.handle(command(AMOUNT))).doesNotThrowAnyException();

            // Ném ở đây sẽ rollback chính dòng unmatched_payments — tức làm mất khoản tiền ta đang bảo vệ.
            assertThat(holder[0].outcome()).isEqualTo("NOT_PENDING");
            UnmatchedPayments.Unmatched row = quarantined();
            assertThat(row.orderAlreadyFlagged()).isFalse();
            verify(unmatched, never()).markOrderFlagged(any());
        }

        @Test
        @DisplayName(
                "Giao dịch đã nằm trong tài khoản treo từ trước (recordIfAbsent=false): không đánh dấu đơn lần hai")
        void da_treo_tu_truoc() {
            givenIntent(IntentFixtures.closed(orderId, ORDER_CODE, PaymentStatus.EXPIRED));
            when(unmatched.recordIfAbsent(any())).thenReturn(false);

            handler.handle(command(AMOUNT));

            verify(unmatched).recordIfAbsent(any());
            verify(ordering, never()).flagForReview(any(), any());
            verify(unmatched, never()).markOrderFlagged(any());
        }

        @Test
        @DisplayName("Nhà cung cấp SANDBOX là tiền giả: không bao giờ vào tài khoản treo")
        void sandbox_khong_treo() {
            PaymentIntent intent = IntentFixtures.closed(orderId, ORDER_CODE, PaymentStatus.EXPIRED);
            when(intents.findByPayosOrderCode(ORDER_CODE)).thenReturn(Optional.of(intent));
            when(intents.orderOfTransaction("SANDBOX", TXN)).thenReturn(Optional.empty());

            ConfirmTransferHandler.Result result =
                    handler.handle(new ConfirmTransferHandler.Command("SANDBOX", TXN, ORDER_CODE, AMOUNT, RAW));

            assertThat(result.outcome()).isEqualTo("NOT_PENDING");
            verifyNoInteractions(unmatched);
            verify(ordering, never()).flagForReview(any(), any());
        }

        @Test
        @DisplayName("Webhook THỬ của payOS (orderCode 123, ngoài dải ta cấp): trả 2xx nhưng không treo tiền")
        void webhook_thu_khong_treo() {
            when(intents.findByPayosOrderCode(123L)).thenReturn(Optional.empty());

            ConfirmTransferHandler.Result result =
                    handler.handle(new ConfirmTransferHandler.Command(PROVIDER, TXN, 123L, 3_000L, RAW));

            assertThat(result.outcome()).isEqualTo("UNKNOWN_REFERENCE");
            assertThat(result.accepted()).isTrue();
            verifyNoInteractions(unmatched);
        }

        @Test
        @DisplayName("Không có mã giao dịch: không tự treo (không có khoá chống trùng), vẫn từ chối bình thường")
        void khong_co_ma_giao_dich_thi_khong_treo() {
            PaymentIntent intent = IntentFixtures.closed(orderId, ORDER_CODE, PaymentStatus.EXPIRED);
            when(intents.findByPayosOrderCode(ORDER_CODE)).thenReturn(Optional.of(intent));
            when(intents.orderOfTransaction(PROVIDER, "")).thenReturn(Optional.empty());

            ConfirmTransferHandler.Result result =
                    handler.handle(new ConfirmTransferHandler.Command(PROVIDER, "", ORDER_CODE, AMOUNT, RAW));

            assertThat(result.outcome()).isEqualTo("NOT_PENDING");
            verifyNoInteractions(unmatched);
        }

        @Test
        @DisplayName("Mã đơn đúng ngưỡng 1.000.000 (mã đầu tiên ta cấp) mà không có intent: VẪN treo")
        void ma_dau_tien_ta_cap_van_treo() {
            when(intents.findByPayosOrderCode(1_000_000L)).thenReturn(Optional.empty());

            handler.handle(new ConfirmTransferHandler.Command(PROVIDER, TXN, 1_000_000L, AMOUNT, RAW));

            assertThat(quarantined().reason()).isEqualTo(UnmatchedPayments.Reason.UNKNOWN_ORDER_CODE);
        }
    }

    @Nested
    @DisplayName("Phục hồi khi lỗi")
    class PhucHoi {

        @Test
        @DisplayName("Ordering không phản hồi: ném ORDERING_UNAVAILABLE (503) để rollback và để payOS giao lại")
        void ordering_khong_phan_hoi_thi_nem_503() {
            PaymentIntent intent = givenIntent(IntentFixtures.pending(orderId, ORDER_CODE));
            when(intents.updateStatusIfPending(intent)).thenReturn(true);
            when(ordering.confirmPayment(orderId))
                    .thenThrow(new OrderingPort.OrderingUnavailableException("timeout", null));

            assertThatThrownBy(() -> handler.handle(command(AMOUNT))).isInstanceOfSatisfying(ApiException.class, e -> {
                assertThat(e.errorCode()).isEqualTo(PaymentErrorCode.ORDERING_UNAVAILABLE);
                assertThat(e.errorCode().httpStatus()).isEqualTo(503);
            });
            // Không ghi CONFIRMED trước khi Ordering đã biết — dòng đó sẽ nói dối nếu transaction không
            // rollback kịp (ví dụ handler bị gọi ngoài proxy). Và không treo gì: chưa biết tiền thuộc về đâu.
            verify(webhookLog, never()).record(any());
            verifyNoInteractions(unmatched);
        }
    }
}
