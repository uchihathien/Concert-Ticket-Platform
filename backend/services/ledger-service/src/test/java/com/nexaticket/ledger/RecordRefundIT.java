// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexaticket.kernel.money.Money;
import com.nexaticket.ledger.application.command.RecordPaymentHandler;
import com.nexaticket.ledger.application.command.RecordRefundHandler;
import com.nexaticket.ledger.domain.model.AccountCode;
import com.nexaticket.ledger.domain.port.LedgerRepository;
import com.nexaticket.ledger.support.LedgerTestBase;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Hoàn tiền trên PostgreSQL thật: bút toán đảo N1, giải toả tiền treo, và chuyển khoản hoàn — số dư đúng, sổ cái
 * luôn cân, và gọi lặp không ghi kép.
 *
 * <p>Số dư của các tài khoản nền tảng (1010, 2020, 2030, 4010) được so theo <b>chênh lệch</b> chứ không theo giá
 * trị tuyệt đối: container PostgreSQL được dùng lại giữa các lần chạy nên chúng đã có số dư từ test khác.
 */
class RecordRefundIT extends LedgerTestBase {

    private static final Instant NOW = Instant.parse("2026-09-10T03:00:00Z");

    @Autowired
    RecordPaymentHandler recordPayment;

    @Autowired
    RecordRefundHandler recordRefund;

    @Autowired
    LedgerRepository ledger;

    private UUID platform(AccountCode code) {
        return ledger.platformAccountId(code);
    }

    @Test
    @DisplayName("Seed 2020 có sẵn: không có nó thì mọi bút toán hoàn đều ném lỗi")
    void tai_khoan_2020_duoc_seed() {
        assertThat(platform(AccountCode.REFUND_PAYABLE)).isNotNull();
    }

    @Test
    @DisplayName("Bán 3.000.000 rồi hoàn: 2011 của tổ chức về 0, 4010 về như cũ, 2020 giữ 3.000.000 chờ chuyển khoản")
    void ban_roi_hoan() {
        UUID org = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        UUID payable2020 = platform(AccountCode.REFUND_PAYABLE);
        UUID revenue = platform(AccountCode.COMMISSION_REVENUE);
        Money payableBefore = ledger.balanceOf(payable2020);
        Money revenueBefore = ledger.balanceOf(revenue);

        recordPayment.handle(RecordPaymentHandler.Command.ofOrder(
                orderId, org, Money.ofVnd(3_000_000), Money.ofVnd(150_000), 500, NOW));
        UUID n1 = ledger.findByIdempotencyKey("order:" + orderId).orElseThrow().id();

        UUID refundEntry = recordRefund.reverseOrderPayment(new RecordRefundHandler.OrderRefund(
                requestId, orderId, org, Money.ofVnd(3_000_000), Money.ofVnd(150_000), NOW, "khách đổi ý"));

        UUID held = ledger.organizationAccountId(AccountCode.ORGANIZER_PAYABLE_HELD, org);
        assertThat(ledger.balanceOf(held)).isEqualTo(Money.ZERO);
        assertThat(ledger.balanceOf(revenue)).isEqualTo(revenueBefore);
        assertThat(ledger.balanceOf(payable2020)).isEqualTo(payableBefore.plus(Money.ofVnd(3_000_000)));
        assertThat(ledger.findByIdempotencyKey("refund:" + requestId)
                        .orElseThrow()
                        .reversesEntryId())
                .isEqualTo(n1);
        assertThat(refundEntry).isNotNull();
        assertThat(ledger.trialBalance().isBalanced()).isTrue();
    }

    @Test
    @DisplayName("Cùng yêu cầu hoàn ghi hai lần: số dư chỉ đổi một lần, trả về cùng bút toán")
    void hoan_hai_lan_khong_ghi_kep() {
        UUID org = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        UUID payable2020 = platform(AccountCode.REFUND_PAYABLE);
        recordPayment.handle(RecordPaymentHandler.Command.ofOrder(
                orderId, org, Money.ofVnd(1_000_000), Money.ofVnd(50_000), 500, NOW));
        var command = new RecordRefundHandler.OrderRefund(
                requestId, orderId, org, Money.ofVnd(1_000_000), Money.ofVnd(50_000), NOW, "hoàn");

        UUID first = recordRefund.reverseOrderPayment(command);
        Money afterFirst = ledger.balanceOf(payable2020);
        UUID second = recordRefund.reverseOrderPayment(command);

        assertThat(second).isEqualTo(first);
        assertThat(ledger.balanceOf(payable2020)).isEqualTo(afterFirst);
        assertThat(ledger.trialBalance().isBalanced()).isTrue();
    }

    @Test
    @DisplayName("Tiền treo được quyết định hoàn: 2030 giảm, 2020 tăng đúng số tiền (gọi lặp không ghi kép)")
    void tien_treo_sang_2020() {
        UUID suspense = platform(AccountCode.SUSPENSE);
        UUID payable2020 = platform(AccountCode.REFUND_PAYABLE);
        Money suspenseBefore = ledger.balanceOf(suspense);
        Money payableBefore = ledger.balanceOf(payable2020);
        UUID unmatched = UUID.randomUUID();

        recordRefund.reclassifySuspenseToRefund(
                new RecordRefundHandler.SuspenseRefund(unmatched, Money.ofVnd(400_000), NOW, "hoàn"));
        recordRefund.reclassifySuspenseToRefund(
                new RecordRefundHandler.SuspenseRefund(unmatched, Money.ofVnd(400_000), NOW, "hoàn"));

        assertThat(ledger.balanceOf(suspense)).isEqualTo(suspenseBefore.minus(Money.ofVnd(400_000)));
        assertThat(ledger.balanceOf(payable2020)).isEqualTo(payableBefore.plus(Money.ofVnd(400_000)));
        assertThat(ledger.trialBalance().isBalanced()).isTrue();
    }

    @Test
    @DisplayName("Chuyển khoản hoàn xong: 2020 và 1010 cùng giảm đúng số tiền; gọi lặp không ghi kép")
    void chuyen_khoan_hoan() {
        UUID payable2020 = platform(AccountCode.REFUND_PAYABLE);
        UUID cash = platform(AccountCode.CASH_ESCROW);
        Money payableBefore = ledger.balanceOf(payable2020);
        Money cashBefore = ledger.balanceOf(cash);
        var command = new RecordRefundHandler.RefundTransfer(UUID.randomUUID(), Money.ofVnd(250_000), NOW, "đã chuyển");

        recordRefund.recordRefundTransfer(command);
        recordRefund.recordRefundTransfer(command);

        assertThat(ledger.balanceOf(payable2020)).isEqualTo(payableBefore.minus(Money.ofVnd(250_000)));
        assertThat(ledger.balanceOf(cash)).isEqualTo(cashBefore.minus(Money.ofVnd(250_000)));
        assertThat(ledger.trialBalance().isBalanced()).isTrue();
    }

    @Test
    @DisplayName("CONFIRM_PAID từ tiền treo: N1 ghi Nợ 2030 chứ không Nợ 1010 lần hai")
    void xac_nhan_tu_tien_treo_ghi_no_2030() {
        UUID org = UUID.randomUUID();
        UUID suspense = platform(AccountCode.SUSPENSE);
        UUID cash = platform(AccountCode.CASH_ESCROW);
        Money suspenseBefore = ledger.balanceOf(suspense);
        Money cashBefore = ledger.balanceOf(cash);

        recordPayment.handleFromSuspense(RecordPaymentHandler.Command.ofOrder(
                UUID.randomUUID(), org, Money.ofVnd(600_000), Money.ofVnd(30_000), 500, NOW));

        assertThat(ledger.balanceOf(cash)).isEqualTo(cashBefore);
        assertThat(ledger.balanceOf(suspense)).isEqualTo(suspenseBefore.minus(Money.ofVnd(600_000)));
        UUID held = ledger.organizationAccountId(AccountCode.ORGANIZER_PAYABLE_HELD, org);
        assertThat(ledger.balanceOf(held)).isEqualTo(Money.ofVnd(570_000));
        assertThat(ledger.trialBalance().isBalanced()).isTrue();
    }
}
