// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexaticket.inventory.application.command.MaterializeSessionHandler;
import com.nexaticket.inventory.application.command.PlaceHoldHandler;
import com.nexaticket.inventory.application.command.SalesGateHandler;
import com.nexaticket.inventory.domain.port.SessionMaterializer;
import com.nexaticket.inventory.support.InventoryFixture;
import com.nexaticket.inventory.support.InventoryTestBase;
import com.nexaticket.platform.web.error.ApiException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Catalog rút/huỷ sự kiện thì cửa giữ chỗ của suất phải đóng — trên PostgreSQL thật.
 *
 * <p>Phần quyết định "đang dừng hay không" nằm trong chính câu SQL (so hai mốc, lấy mốc đóng sớm
 * hơn), nên mock không chứng minh được gì ở đây. Mọi mốc đều lùi về quá khứ so với đồng hồ thật:
 * cửa giữ chỗ so với {@code now}, và một mốc dừng ở tương lai là suất vẫn đang mở.
 */
class SalesHaltIT extends InventoryTestBase {

    @Autowired
    SalesGateHandler salesGate;

    @Autowired
    PlaceHoldHandler placeHold;

    @Autowired
    MaterializeSessionHandler materialize;

    @Autowired
    InventoryFixture fixture;

    @Autowired
    JdbcTemplate jdbc;

    private final Instant t1 = Instant.now().minus(30, ChronoUnit.SECONDS);
    private final Instant t2 = t1.plus(10, ChronoUnit.SECONDS);
    private final Instant t3 = t2.plus(10, ChronoUnit.SECONDS);

    @Test
    @DisplayName("Dừng bán: lượt giữ chỗ mới bị từ chối SALES_CLOSED, không ghế nào đổi trạng thái")
    void dung_ban_thi_khong_giu_cho_duoc() {
        var session = fixture.materialize(2, 0);

        salesGate.halt(session.id(), t1, "CANCELLED");

        assertThat(holdError(session.id(), session.seatIds())).isEqualTo("SALES_CLOSED");
        assertThat(fixture.countByStatus(session.id(), "AVAILABLE")).isEqualTo(2);
    }

    @Test
    @DisplayName("Dừng bán không đụng tới chỗ đang giữ: ghế đã HELD vẫn HELD, chỉ lượt mua mới bị chặn")
    void dung_ban_khong_dung_cho_dang_giu() {
        var session = fixture.materialize(2, 0);
        placeHold.handle(command(session.id(), session.seatIds().subList(0, 1)));

        salesGate.halt(session.id(), Instant.now().minusMillis(1), "UNPUBLISHED");

        assertThat(fixture.countByStatus(session.id(), "HELD")).isEqualTo(1);
        assertThat(fixture.countActiveHoldItems(session.id())).isEqualTo(1);
        assertThat(holdError(session.id(), session.seatIds().subList(1, 2))).isEqualTo("SALES_CLOSED");
    }

    @Test
    @DisplayName("Publish lại sau khi rút xuống: mốc publish mới hơn mốc dừng thì bán lại được")
    void publish_lai_thi_ban_lai() {
        var session = fixture.materialize(2, 0);
        salesGate.halt(session.id(), t1, "UNPUBLISHED");

        salesGate.resume(session.id(), t2);

        assertThat(holdError(session.id(), session.seatIds())).isNull();
    }

    @Test
    @DisplayName("Hai message tới ngược thứ tự (publish lại TRƯỚC, lệnh dừng cũ SAU): suất vẫn bán")
    void lenh_dung_cu_toi_sau_khong_dong_cua() {
        // Hai loại message đi hai queue khác nhau, không có gì bảo đảm thứ tự giữa chúng. Áp theo
        // thứ tự tới nơi thì suất vừa bán lại sẽ bị một lệnh dừng CŨ đóng cửa vĩnh viễn.
        var session = fixture.materialize(2, 0);

        salesGate.resume(session.id(), t2);
        salesGate.halt(session.id(), t1, "UNPUBLISHED");

        assertThat(holdError(session.id(), session.seatIds())).isNull();
    }

    @Test
    @DisplayName("Đồng bộ lại mang mốc publish CŨ không mở lại suất đã dừng sau đó")
    void moc_publish_cu_khong_mo_lai() {
        var session = fixture.materialize(2, 0);
        salesGate.resume(session.id(), t1);
        salesGate.halt(session.id(), t2, "CANCELLED");

        salesGate.resume(session.id(), t1);

        assertThat(holdError(session.id(), session.seatIds())).isEqualTo("SALES_CLOSED");
    }

    @Test
    @DisplayName("Lệnh dừng giao lại, kể cả bản cũ hơn: mốc dừng mới nhất được giữ")
    void lenh_dung_lap_lai_giu_moc_moi_nhat() {
        var session = fixture.materialize(2, 0);
        salesGate.halt(session.id(), t3, "CANCELLED");
        salesGate.halt(session.id(), t1, "UNPUBLISHED");

        // Nếu lệnh dừng cũ (t1) ghi đè lệnh mới (t3) thì mốc publish t2 sẽ mở lại một suất đã huỷ.
        salesGate.resume(session.id(), t2);

        assertThat(holdError(session.id(), session.seatIds())).isEqualTo("SALES_CLOSED");
        assertThat(jdbc.queryForObject(
                        "SELECT halt_reason FROM session_sales_gate WHERE event_session_id = ?",
                        String.class,
                        session.id()))
                .isEqualTo("CANCELLED");
    }

    @Test
    @DisplayName("Lệnh dừng tới TRƯỚC khi suất được dựng: dựng xong suất vẫn ở trạng thái dừng")
    void lenh_dung_toi_truoc_khi_dung_suat() {
        // Publish rồi rút xuống ngay: message publish mang hàng nghìn ghế, message dừng thì bé
        // xíu và đi queue khác — nó vượt lên trước là chuyện thường. Bỏ qua nó vì "chưa có suất"
        // là mất luôn lệnh dừng.
        var manifest = manifest(2);

        salesGate.halt(manifest.eventSessionId(), t2, "UNPUBLISHED");
        materialize.handle(manifest);
        salesGate.resume(manifest.eventSessionId(), t1);

        assertThat(holdError(manifest.eventSessionId(), seatIdsOf(manifest.eventSessionId())))
                .isEqualTo("SALES_CLOSED");
    }

    @Test
    @DisplayName("Dừng suất này không ảnh hưởng suất khác")
    void khong_anh_huong_suat_khac() {
        var halted = fixture.materialize(1, 0);
        var other = fixture.materialize(1, 0);

        salesGate.halt(halted.id(), t1, "CANCELLED");

        assertThat(holdError(other.id(), other.seatIds())).isNull();
    }

    // --- tiện ích ----------------------------------------------------------

    /** @return mã lỗi của lượt giữ chỗ, hoặc {@code null} nếu giữ được */
    private String holdError(UUID sessionId, List<UUID> seatIds) {
        try {
            placeHold.handle(command(sessionId, seatIds));
            return null;
        } catch (ApiException e) {
            return e.errorCode().code();
        }
    }

    private static PlaceHoldHandler.Command command(UUID sessionId, List<UUID> seatIds) {
        return new PlaceHoldHandler.Command(sessionId, UUID.randomUUID(), seatIds, List.of(), List.of());
    }

    private List<UUID> seatIdsOf(UUID eventSessionId) {
        return jdbc.query(
                "SELECT id FROM session_seats WHERE event_session_id = ? ORDER BY seat_code",
                (rs, i) -> rs.getObject("id", UUID.class),
                eventSessionId);
    }

    private static SessionMaterializer.SessionManifest manifest(int seatCount) {
        UUID type = UUID.randomUUID();
        List<SessionMaterializer.SeatLine> seats = java.util.stream.IntStream.rangeClosed(1, seatCount)
                .mapToObj(i -> new SessionMaterializer.SeatLine(
                        "A-1-" + i,
                        "A",
                        "Khan dai A",
                        "1",
                        String.valueOf(i),
                        null,
                        null,
                        type,
                        "Ve ngoi",
                        500_000L,
                        false))
                .toList();
        Instant now = Instant.now();
        return new SessionMaterializer.SessionManifest(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                now.minus(1, ChronoUnit.HOURS),
                now.plus(30, ChronoUnit.DAYS),
                8,
                10,
                10,
                10,
                seats,
                List.of());
    }
}
