// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexaticket.kernel.money.Money;
import com.nexaticket.ledger.application.command.RecordPaymentHandler;
import com.nexaticket.ledger.application.query.LedgerQueries;
import com.nexaticket.ledger.support.LedgerTestBase;
import java.time.Clock;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Đọc số dư chạy trong giao dịch chỉ đọc trên PostgreSQL thật. */
class OrganizationBalanceIT extends LedgerTestBase {

    @Autowired
    LedgerQueries queries;

    @Autowired
    RecordPaymentHandler recordPayment;

    @Autowired
    Clock clock;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    @DisplayName("Tổ chức chưa có tài khoản sổ cái: số dư 0, và việc đọc không tạo tài khoản nào")
    void chua_co_tai_khoan() {
        UUID org = UUID.randomUUID();

        assertThat(queries.organizationBalance(org))
                .isEqualTo(new LedgerQueries.OrganizationBalanceView(org.toString(), 0, 0, 0, 0));
        assertThat(accountsOf(org)).isZero();
    }

    @Test
    @DisplayName("Mới có một tài khoản: đọc đúng số dư của nó, các số còn lại bằng 0")
    void moi_co_mot_tai_khoan() {
        UUID org = UUID.randomUUID();
        recordPayment.handle(
                RecordPaymentHandler.Command.of(UUID.randomUUID(), org, Money.ofVnd(1_000_000), 500, clock));

        assertThat(queries.organizationBalance(org))
                .isEqualTo(new LedgerQueries.OrganizationBalanceView(org.toString(), 950_000, 0, 0, 0));
        assertThat(accountsOf(org)).isEqualTo(1);
    }

    private int accountsOf(UUID org) {
        return jdbc.queryForObject("SELECT count(*) FROM ledger_accounts WHERE owner_id = ?", Integer.class, org);
    }
}
