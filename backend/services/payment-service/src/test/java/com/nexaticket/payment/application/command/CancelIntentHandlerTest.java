// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.payment.application.command;

import static com.nexaticket.payment.support.IntentFixtures.AMOUNT;
import static com.nexaticket.payment.support.IntentFixtures.CLOCK;
import static com.nexaticket.payment.support.IntentFixtures.NOW;
import static com.nexaticket.payment.support.IntentFixtures.ORDER_CODE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.nexaticket.payment.application.PaymentErrorCode;
import com.nexaticket.payment.domain.model.PaymentIntent;
import com.nexaticket.payment.domain.model.PaymentStatus;
import com.nexaticket.payment.domain.port.PaymentIntentRepository;
import com.nexaticket.payment.domain.port.PayosGateway;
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
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Bù trừ của saga và huỷ đơn: <b>hỏi payOS trước, huỷ sau</b>.
 *
 * <p>Bản trước ghi {@code CANCELLED} rồi mới đụng payOS, nên một khoản tiền vừa vào bị xoá mất trạng thái
 * PENDING bằng một câu trả lời chưa nghe. Các ca ở đây canh đúng thứ tự mới và ba kết cục của câu hỏi:
 * đã thu tiền (không huỷ, đẩy sang đối soát), đang xử lý (không huỷ), không trả lời được (không huỷ mù).
 */
@ExtendWith(MockitoExtension.class)
class CancelIntentHandlerTest {

    private static final String TXN = "TF-PAYOS-1";

    @Mock
    PaymentIntentRepository intents;

    @Mock
    PayosGateway payos;

    @Mock
    ConfirmTransferHandler confirmTransfer;

    CancelIntentHandler handler;

    UUID orderId;

    @BeforeEach
    void setUp() {
        handler = new CancelIntentHandler(intents, payos, confirmTransfer, CLOCK);
        orderId = UUID.randomUUID();
    }

    private PaymentIntent givenPending() {
        PaymentIntent intent = IntentFixtures.pending(orderId, ORDER_CODE);
        when(intents.findByOrder(orderId)).thenReturn(Optional.of(intent));
        return intent;
    }

    private void payosSays(String status, long paid, String txn) {
        when(payos.fetchSettlement(ORDER_CODE)).thenReturn(Optional.of(new PayosGateway.Settlement(status, paid, txn)));
    }

    @Nested
    @DisplayName("Đường thường")
    class DuongThuong {

        @Test
        @DisplayName("Link chưa thu gì: HỎI payOS → ĐÓNG link → mới GHI CANCELLED, đúng thứ tự")
        void hoi_roi_dong_roi_ghi() {
            PaymentIntent intent = givenPending();
            payosSays("PENDING", 0, null);
            when(intents.updateStatusIfPending(intent)).thenReturn(true);

            assertThat(handler.handle(orderId)).isTrue();

            assertThat(intent.status()).isEqualTo(PaymentStatus.CANCELLED);
            assertThat(intent.cancelledAt()).isEqualTo(NOW);
            InOrder order = inOrder(payos, intents);
            order.verify(payos).fetchSettlement(ORDER_CODE);
            order.verify(payos).cancelPaymentLink(ORDER_CODE, "Đơn hàng đã đóng trước khi thanh toán");
            order.verify(intents).updateStatusIfPending(intent);
            verifyNoInteractions(confirmTransfer);
        }

        @Test
        @DisplayName("payOS không biết link này (không có bản ghi thu tiền): vẫn đóng link rồi huỷ")
        void payos_khong_biet_link() {
            PaymentIntent intent = givenPending();
            when(intents.updateStatusIfPending(intent)).thenReturn(true);

            assertThat(handler.handle(orderId)).isTrue();

            verify(payos).cancelPaymentLink(ORDER_CODE, "Đơn hàng đã đóng trước khi thanh toán");
            assertThat(intent.status()).isEqualTo(PaymentStatus.CANCELLED);
        }
    }

    @Nested
    @DisplayName("Tiền đã/đang vào: KHÔNG huỷ")
    class TienDangVao {

        @Test
        @DisplayName("payOS báo PAID: không huỷ, không đóng link, intent vẫn PENDING, khoản tiền đi vào đường đối soát")
        void paid_thi_khong_huy_va_chuyen_doi_soat() {
            PaymentIntent intent = givenPending();
            payosSays("PAID", AMOUNT, TXN);

            assertThat(handler.handle(orderId)).isFalse();

            assertThat(intent.status()).isEqualTo(PaymentStatus.PENDING);
            verify(payos, never()).cancelPaymentLink(anyLong(), anyString());
            verify(intents, never()).updateStatusIfPending(any());

            ArgumentCaptor<ConfirmTransferHandler.Command> captor =
                    ArgumentCaptor.forClass(ConfirmTransferHandler.Command.class);
            verify(confirmTransfer).handle(captor.capture());
            ConfirmTransferHandler.Command command = captor.getValue();
            assertThat(command.provider()).isEqualTo("PAYOS");
            assertThat(command.providerTxnId()).isEqualTo(TXN);
            assertThat(command.payosOrderCode()).isEqualTo(ORDER_CODE);
            assertThat(command.amountVnd()).isEqualTo(AMOUNT);
            assertThat(command.rawJson()).contains("cancel-check");
        }

        @Test
        @DisplayName("PAID nhưng thiếu mã giao dịch: không bịa mã, không huỷ, không đối soát — giữ PENDING")
        void paid_khong_co_ma_giao_dich() {
            PaymentIntent intent = givenPending();
            payosSays("PAID", AMOUNT, null);

            assertThat(handler.handle(orderId)).isFalse();

            assertThat(intent.status()).isEqualTo(PaymentStatus.PENDING);
            verifyNoInteractions(confirmTransfer);
            verify(payos, never()).cancelPaymentLink(anyLong(), anyString());
            verify(intents, never()).updateStatusIfPending(any());
        }

        @Test
        @DisplayName("payOS báo PROCESSING: kết cục chưa biết nên không huỷ, không đóng link")
        void processing_thi_khong_huy() {
            PaymentIntent intent = givenPending();
            payosSays("PROCESSING", 0, null);

            assertThat(handler.handle(orderId)).isFalse();

            assertThat(intent.status()).isEqualTo(PaymentStatus.PENDING);
            verify(payos, never()).cancelPaymentLink(anyLong(), anyString());
            verify(intents, never()).updateStatusIfPending(any());
            verifyNoInteractions(confirmTransfer);
        }

        @Test
        @DisplayName("Đường đối soát lỗi (Ordering sập): ném tiếp để người gọi thử lại, và KHÔNG ghi CANCELLED")
        void doi_soat_loi_thi_nem_tiep() {
            givenPending();
            payosSays("PAID", AMOUNT, TXN);
            when(confirmTransfer.handle(any()))
                    .thenThrow(new ApiException(PaymentErrorCode.ORDERING_UNAVAILABLE, "Ordering unavailable"));

            assertThatThrownBy(() -> handler.handle(orderId)).isInstanceOf(ApiException.class);

            verify(intents, never()).updateStatusIfPending(any());
        }

        @Test
        @DisplayName("Đóng link bị từ chối vì tiền vào GIỮA LÚC hỏi và lúc đóng: hỏi lại, thấy PAID, không huỷ")
        void tien_vao_giua_luc_hoi_va_luc_dong() {
            PaymentIntent intent = givenPending();
            when(payos.fetchSettlement(ORDER_CODE))
                    .thenReturn(Optional.empty(), Optional.of(new PayosGateway.Settlement("PAID", AMOUNT, TXN)));
            doThrow(new PayosGateway.Rejected("101", "Link đã thanh toán"))
                    .when(payos)
                    .cancelPaymentLink(anyLong(), anyString());

            assertThat(handler.handle(orderId)).isFalse();

            assertThat(intent.status()).isEqualTo(PaymentStatus.PENDING);
            verify(confirmTransfer).handle(any());
            verify(intents, never()).updateStatusIfPending(any());
        }

        @Test
        @DisplayName("Đóng link bị từ chối vì link đã huỷ/hết hạn (không có tiền): vẫn huỷ intent")
        void dong_link_bi_tu_choi_vi_da_huy() {
            PaymentIntent intent = givenPending();
            when(payos.fetchSettlement(ORDER_CODE))
                    .thenReturn(Optional.empty(), Optional.of(new PayosGateway.Settlement("CANCELLED", 0, null)));
            doThrow(new PayosGateway.Rejected("101", "Link đã huỷ"))
                    .when(payos)
                    .cancelPaymentLink(anyLong(), anyString());
            when(intents.updateStatusIfPending(intent)).thenReturn(true);

            assertThat(handler.handle(orderId)).isTrue();

            assertThat(intent.status()).isEqualTo(PaymentStatus.CANCELLED);
            verifyNoInteractions(confirmTransfer);
        }
    }

    @Nested
    @DisplayName("Không có gì để làm")
    class KhongCoGiDeLam {

        @Test
        @DisplayName("Không có intent: false, không ném — saga có thể bù trừ việc chưa xảy ra")
        void khong_co_intent() {
            when(intents.findByOrder(orderId)).thenReturn(Optional.empty());

            assertThat(handler.handle(orderId)).isFalse();
            verifyNoInteractions(payos, confirmTransfer);
        }

        @Test
        @DisplayName("Đã nhận tiền: false, không ghi gì, không hỏi payOS, không đóng link")
        void da_nhan_tien() {
            when(intents.findByOrder(orderId))
                    .thenReturn(Optional.of(IntentFixtures.confirmed(orderId, ORDER_CODE, "TF1")));

            assertThat(handler.handle(orderId)).isFalse();
            verify(intents, never()).updateStatusIfPending(any());
            verifyNoInteractions(payos, confirmTransfer);
        }

        @Test
        @DisplayName("Đã huỷ từ trước: false, không gọi payOS lần hai")
        void da_huy_tu_truoc() {
            when(intents.findByOrder(orderId))
                    .thenReturn(Optional.of(IntentFixtures.closed(orderId, ORDER_CODE, PaymentStatus.CANCELLED)));

            assertThat(handler.handle(orderId)).isFalse();
            verify(intents, never()).updateStatusIfPending(any());
            verifyNoInteractions(payos, confirmTransfer);
        }

        @Test
        @DisplayName("Thua cuộc đua ghi (webhook vừa xác nhận): false, link đã đóng nhưng không ghi đè")
        void thua_cuoc_dua_ghi() {
            PaymentIntent intent = givenPending();
            when(intents.updateStatusIfPending(intent)).thenReturn(false);

            assertThat(handler.handle(orderId)).isFalse();
            verify(intents).updateStatusIfPending(intent);
        }

        @Test
        @DisplayName("Intent thời SePay (không có link payOS): vẫn huỷ, KHÔNG hỏi và KHÔNG gọi payOS với mã 0")
        void intent_cu_khong_co_link() {
            PaymentIntent intent = IntentFixtures.legacy(orderId);
            when(intents.findByOrder(orderId)).thenReturn(Optional.of(intent));
            when(intents.updateStatusIfPending(intent)).thenReturn(true);

            assertThat(handler.handle(orderId)).isTrue();
            verifyNoInteractions(payos, confirmTransfer);
        }
    }

    @Nested
    @DisplayName("payOS lỗi")
    class PayosLoi {

        @Test
        @DisplayName("Không hỏi được payOS: ném PAYOS_UNAVAILABLE, KHÔNG đóng link, KHÔNG ghi CANCELLED (không huỷ mù)")
        void khong_hoi_duoc_thi_khong_huy() {
            PaymentIntent intent = givenPending();
            when(payos.fetchSettlement(ORDER_CODE)).thenThrow(new PayosGateway.Unavailable("timeout", null));

            assertThatThrownBy(() -> handler.handle(orderId)).isInstanceOfSatisfying(ApiException.class, e -> {
                assertThat(e.errorCode()).isEqualTo(PaymentErrorCode.PAYOS_UNAVAILABLE);
            });

            assertThat(intent.status()).isEqualTo(PaymentStatus.PENDING);
            verify(payos, never()).cancelPaymentLink(anyLong(), anyString());
            verify(intents, never()).updateStatusIfPending(any());
        }

        @Test
        @DisplayName("Hỏi được nhưng payOS không phản hồi lúc ĐÓNG link: vẫn huỷ nội bộ, không ném")
        void khong_dong_duoc_link_van_huy() {
            PaymentIntent intent = givenPending();
            when(intents.updateStatusIfPending(intent)).thenReturn(true);
            doThrow(new PayosGateway.Unavailable("timeout", null))
                    .when(payos)
                    .cancelPaymentLink(anyLong(), anyString());

            assertThat(handler.handle(orderId)).isTrue();

            // Đánh đổi có chủ ý: chặn việc huỷ đơn vì payOS chậm là đổi lỗi nhỏ lấy lỗi to. Tiền vào
            // muộn qua link còn sống sẽ rơi vào nhánh "intent đã đóng" và được treo.
            assertThat(intent.status()).isEqualTo(PaymentStatus.CANCELLED);
        }

        @Test
        @DisplayName("Hỏi lại sau khi đóng link bị từ chối mà payOS không phản hồi: ném PAYOS_UNAVAILABLE, không huỷ")
        void hoi_lai_khong_duoc() {
            PaymentIntent intent = givenPending();
            when(payos.fetchSettlement(ORDER_CODE))
                    .thenReturn(Optional.empty())
                    .thenThrow(new PayosGateway.Unavailable("timeout", null));
            doThrow(new PayosGateway.Rejected("101", "Link đã thanh toán"))
                    .when(payos)
                    .cancelPaymentLink(anyLong(), anyString());

            assertThatThrownBy(() -> handler.handle(orderId)).isInstanceOfSatisfying(ApiException.class, e -> {
                assertThat(e.errorCode()).isEqualTo(PaymentErrorCode.PAYOS_UNAVAILABLE);
            });

            assertThat(intent.status()).isEqualTo(PaymentStatus.PENDING);
            verify(intents, never()).updateStatusIfPending(any());
        }
    }
}
