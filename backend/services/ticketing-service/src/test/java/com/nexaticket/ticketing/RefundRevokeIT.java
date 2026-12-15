// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.ticketing;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexaticket.ticketing.application.command.IssueTicketsHandler;
import com.nexaticket.ticketing.domain.model.TicketStatus;
import com.nexaticket.ticketing.domain.port.TicketRepository;
import com.nexaticket.ticketing.infrastructure.amqp.OrderRefundedListener;
import com.nexaticket.ticketing.infrastructure.crypto.SigningKeyStore;
import com.nexaticket.ticketing.support.TicketingTestBase;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Thu hồi vé khi nhận {@code order.refunded}, và bộ đếm vé theo đơn mà Ordering dùng để chặn hoàn tự động,
 * với PostgreSQL thật.
 *
 * <p>Bất biến cần giữ: vé đã soát ({@code CHECKED_IN}) không bao giờ bị đổi trạng thái — đó là bằng chứng người
 * đã vào cửa; thu hồi lặp không đổi thêm gì; và bộ đếm phân biệt đúng ba loại vé, vì "đã soát bao nhiêu" chính là
 * điều kiện chặn hoàn tiền.
 */
class RefundRevokeIT extends TicketingTestBase {

    @Autowired
    IssueTicketsHandler issueTickets;

    @Autowired
    TicketRepository tickets;

    @Autowired
    OrderRefundedListener listener;

    @Autowired
    SigningKeyStore keys;

    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        if (!keys.hasActiveKey()) {
            keys.rotate();
        }
    }

    private UUID issue(int seats) {
        List<IssueTicketsHandler.Command.SeatLine> lines = new ArrayList<>();
        for (int i = 1; i <= seats; i++) {
            lines.add(new IssueTicketsHandler.Command.SeatLine(
                    UUID.randomUUID(), UUID.randomUUID(), "A-" + i, "A", "SEATED", String.valueOf(i), "Ve ngoi"));
        }
        UUID orderId = UUID.randomUUID();
        issueTickets.handle(new IssueTicketsHandler.Command(
                orderId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "Nguyễn Văn A", lines));
        return orderId;
    }

    /** Giả lập người đã qua cổng: ghi thẳng đúng những cột mà ràng buộc ck_checked_in_pair/ck_entry_count đòi. */
    private void checkIn(UUID ticketId) {
        jdbc.update(
                "UPDATE tickets SET status = 'CHECKED_IN', checked_in_at = now(), entry_count = 1, inside = true"
                        + " WHERE id = ?",
                ticketId);
    }

    private static Message refunded(UUID eventId, UUID orderId) {
        MessageProperties props = new MessageProperties();
        props.setMessageId(eventId.toString());
        props.setHeader("eventType", "order.refunded");
        return new Message(("{\"orderId\":\"" + orderId + "\"}").getBytes(StandardCharsets.UTF_8), props);
    }

    private Instant revokedAt(String aggregate, UUID orderId) {
        return jdbc.queryForObject(
                        "SELECT " + aggregate + "(revoked_at) FROM tickets WHERE order_id = ?",
                        Timestamp.class,
                        orderId)
                .toInstant();
    }

    @Test
    @DisplayName("Bộ đếm theo đơn: tách đúng vé còn hiệu lực / đã soát / đã thu hồi")
    void bo_dem_theo_don() {
        UUID orderId = issue(3);
        var all = tickets.findByOrder(orderId);
        checkIn(all.get(0).id());
        jdbc.update(
                "UPDATE tickets SET status = 'REVOKED', revoked_at = now() WHERE id = ?",
                all.get(1).id());

        var counts = tickets.countByOrder(orderId);

        assertThat(counts.valid()).isEqualTo(1);
        assertThat(counts.checkedIn()).isEqualTo(1);
        assertThat(counts.revoked()).isEqualTo(1);
    }

    @Test
    @DisplayName("Đơn không có vé nào: bộ đếm toàn 0, không nổ")
    void bo_dem_don_rong() {
        var counts = tickets.countByOrder(UUID.randomUUID());

        assertThat(counts.valid()).isZero();
        assertThat(counts.checkedIn()).isZero();
        assertThat(counts.revoked()).isZero();
    }

    @Test
    @DisplayName("order.refunded: mọi vé VALID của đơn thành REVOKED, lý do REFUNDED")
    void thu_hoi_khi_hoan_tien() {
        UUID orderId = issue(2);

        listener.onOrderRefunded(refunded(UUID.randomUUID(), orderId));

        var after = tickets.findByOrder(orderId);
        assertThat(after).hasSize(2).allSatisfy(t -> assertThat(t.status()).isEqualTo(TicketStatus.REVOKED));
        assertThat(jdbc.queryForList(
                        "SELECT DISTINCT revoke_reason FROM tickets WHERE order_id = ?", String.class, orderId))
                .containsExactly("REFUNDED");
        assertThat(tickets.countByOrder(orderId).valid()).isZero();
    }

    @Test
    @DisplayName("Giao lại cùng message, và message khác cho cùng đơn: không đổi thêm gì, revoked_at giữ nguyên")
    void thu_hoi_idempotent() {
        UUID orderId = issue(2);
        UUID eventId = UUID.randomUUID();
        listener.onOrderRefunded(refunded(eventId, orderId));
        Instant first = revokedAt("min", orderId);

        listener.onOrderRefunded(refunded(eventId, orderId));
        listener.onOrderRefunded(refunded(UUID.randomUUID(), orderId));

        assertThat(tickets.countByOrder(orderId).revoked()).isEqualTo(2);
        assertThat(revokedAt("max", orderId)).isEqualTo(first);
    }

    @Test
    @DisplayName("Vé đã soát KHÔNG bị thu hồi (đua check-in đúng lúc hoàn): giữ làm bằng chứng, chỉ vé còn lại bị thu")
    void ve_da_soat_khong_bi_dung_toi() {
        UUID orderId = issue(2);
        var all = tickets.findByOrder(orderId);
        checkIn(all.get(0).id());

        listener.onOrderRefunded(refunded(UUID.randomUUID(), orderId));

        var counts = tickets.countByOrder(orderId);
        assertThat(counts.checkedIn()).isEqualTo(1);
        assertThat(counts.revoked()).isEqualTo(1);
        assertThat(counts.valid()).isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT status FROM tickets WHERE id = ?",
                        String.class,
                        all.get(0).id()))
                .isEqualTo("CHECKED_IN");
    }

    @Test
    @DisplayName("Thu hồi đơn này không đụng vé của đơn khác")
    void khong_lan_sang_don_khac() {
        UUID refundedOrder = issue(1);
        UUID otherOrder = issue(1);

        listener.onOrderRefunded(refunded(UUID.randomUUID(), refundedOrder));

        assertThat(tickets.countByOrder(otherOrder).valid()).isEqualTo(1);
    }

    @Test
    @DisplayName("Message hỏng (thiếu orderId / không phải JSON): bỏ qua, không ném — không chặn đầu hàng đợi")
    void message_hong() {
        MessageProperties props = new MessageProperties();
        props.setMessageId(UUID.randomUUID().toString());
        listener.onOrderRefunded(new Message("{\"amount\":1}".getBytes(StandardCharsets.UTF_8), props));

        MessageProperties props2 = new MessageProperties();
        props2.setMessageId(UUID.randomUUID().toString());
        listener.onOrderRefunded(new Message("khong-phai-json{".getBytes(StandardCharsets.UTF_8), props2));
    }
}
