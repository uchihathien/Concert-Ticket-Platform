// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexaticket.inventory.application.command.MaterializeSessionHandler;
import com.nexaticket.inventory.application.command.PlaceHoldHandler;
import com.nexaticket.inventory.application.command.ReleaseHoldHandler;
import com.nexaticket.inventory.application.query.SeatMapChangesView;
import com.nexaticket.inventory.application.query.SeatMapView;
import com.nexaticket.inventory.application.query.SeatQueries;
import com.nexaticket.inventory.domain.port.SeatRepository;
import com.nexaticket.inventory.domain.port.SessionMaterializer;
import com.nexaticket.inventory.support.Concurrently;
import com.nexaticket.inventory.support.InventoryFixture;
import com.nexaticket.inventory.support.InventoryTestBase;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Đồng bộ sơ đồ chỗ theo phần thay đổi ({@code GET /v1/sessions/{id}/seats/changes?since=V}).
 *
 * <p>Bất biến quan trọng nhất: client tải bản đầy đủ MỘT lần rồi chỉ gộp phần thay đổi thì luôn khớp với bản đầy đủ
 * đọc lại từ đầu — kể cả khi nhiều người giữ/nhả ghế đồng thời trong lúc nó đang hỏi.
 */
class SeatMapChangesIT extends InventoryTestBase {

    @Autowired
    SeatQueries queries;

    @Autowired
    PlaceHoldHandler placeHold;

    @Autowired
    ReleaseHoldHandler releaseHold;

    @Autowired
    MaterializeSessionHandler materialize;

    @Autowired
    SeatRepository seats;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    InventoryFixture fixture;

    @Test
    @DisplayName("Không có gì đổi: không trả chỗ nào, version giữ nguyên")
    void khong_doi_gi() {
        var session = fixture.materialize(50, 0);
        long version = queries.seatMap(session.id(), null).availabilityVersion();

        var changes = queries.seatMapChanges(session.id(), version, null);

        assertThat(changes.resync()).isFalse();
        assertThat(changes.availabilityVersion()).isEqualTo(version);
        assertThat(changes.seats()).isEmpty();
        assertThat(changes.standingZones())
                .as("vé đứng không đổi thì giữ nguyên bản client đang có")
                .isNull();
    }

    @Test
    @DisplayName("Giữ 2 ghế: phần thay đổi có đúng 2 ghế đó, trạng thái HELD, version = version của lần giữ")
    void giu_ghe_chi_tra_ghe_da_doi() {
        var session = fixture.materialize(200, 0);
        long v0 = queries.seatMap(session.id(), null).availabilityVersion();
        var picked = session.seatIds().subList(10, 12);

        var hold = hold(session.id(), UUID.randomUUID(), picked);
        var changes = queries.seatMapChanges(session.id(), v0, null);

        assertThat(changes.availabilityVersion()).isEqualTo(hold.availabilityVersion());
        assertThat(changes.seats()).extracting(SeatMapView.Seat::id).containsExactlyInAnyOrderElementsOf(picked);
        assertThat(changes.seats()).allSatisfy(s -> assertThat(s.status()).isEqualTo("HELD"));
        assertThat(queries.seatMapChanges(session.id(), hold.availabilityVersion(), null)
                        .seats())
                .as("hỏi từ version mới thì không còn gì")
                .isEmpty();
    }

    @Test
    @DisplayName("Nhả ghế: ghế quay về AVAILABLE trong phần thay đổi")
    void nha_ghe() {
        var session = fixture.materialize(20, 0);
        UUID user = UUID.randomUUID();
        var hold = hold(session.id(), user, session.seatIds().subList(0, 3));

        releaseHold.handle(hold.holdId(), user);
        var changes = queries.seatMapChanges(session.id(), hold.availabilityVersion(), null);

        assertThat(changes.seats()).hasSize(3).allSatisfy(s -> assertThat(s.status())
                .isEqualTo("AVAILABLE"));
        assertThat(changes.availabilityVersion()).isGreaterThan(hold.availabilityVersion());
    }

    @Test
    @DisplayName("Reserve không tăng version nhưng phần thay đổi vẫn thấy ghế đổi trạng thái (status_version IS NULL)")
    void reserve_khong_bump_van_thay() {
        var session = fixture.materialize(10, 0);
        var hold = hold(session.id(), UUID.randomUUID(), session.seatIds().subList(0, 2));

        tx.executeWithoutResult(s -> seats.reserve(hold.seatIds()));
        var changes = queries.seatMapChanges(session.id(), hold.availabilityVersion(), null);

        assertThat(changes.availabilityVersion()).isEqualTo(hold.availabilityVersion());
        assertThat(changes.seats()).hasSize(2).allSatisfy(s -> assertThat(s.status())
                .isEqualTo("RESERVED"));
    }

    @Test
    @DisplayName("Publish lại với giá mới: ghế chưa bán đổi giá xuất hiện trong phần thay đổi, version tăng")
    void doi_gia_xuat_hien_trong_phan_thay_doi() {
        var first = manifest(5);
        materialize.handle(first);
        long v0 = queries.seatMap(first.eventSessionId(), null).availabilityVersion();

        materialize.handle(withSeatPrice(first, 25_000L));
        var changes = queries.seatMapChanges(first.eventSessionId(), v0, null);

        assertThat(changes.availabilityVersion())
                .as("không tăng version thì client giữ ETag cũ nhận 304 và thấy giá cũ")
                .isGreaterThan(v0);
        assertThat(changes.seats()).hasSize(5).allSatisfy(s -> assertThat(s.priceVnd())
                .isEqualTo(25_000L));
        assertThat(queries.seatMapChanges(first.eventSessionId(), changes.availabilityVersion(), null)
                        .seats())
                .isEmpty();
    }

    @Test
    @DisplayName("Publish lại y nguyên: không ghế nào đổi, version không tăng")
    void publish_lai_y_nguyen_khong_bump() {
        var first = manifest(5);
        materialize.handle(first);
        long v0 = queries.seatMap(first.eventSessionId(), null).availabilityVersion();

        materialize.handle(first);

        var changes = queries.seatMapChanges(first.eventSessionId(), v0, null);
        assertThat(changes.availabilityVersion()).isEqualTo(v0);
        assertThat(changes.seats()).isEmpty();
    }

    @Test
    @DisplayName("since lớn hơn version hiện tại: yêu cầu tải lại bản đầy đủ")
    void since_tu_tuong_lai_thi_resync() {
        var session = fixture.materialize(5, 0);
        long version = queries.seatMap(session.id(), null).availabilityVersion();

        SeatMapChangesView changes = queries.seatMapChanges(session.id(), version + 1_000, null);

        assertThat(changes.resync()).isTrue();
        assertThat(changes.seats()).isEmpty();
    }

    @Test
    @DisplayName("Vé đứng đổi: trả lại tóm tắt vé đứng; chỉ ghế ngồi đổi: không trả")
    void ve_dung_chi_tra_khi_doi() {
        var session = fixture.materialize(5, 100);
        long v0 = queries.seatMap(session.id(), null).availabilityVersion();

        var seated = hold(session.id(), UUID.randomUUID(), session.seatIds().subList(0, 1));
        assertThat(queries.seatMapChanges(session.id(), v0, null).standingZones())
                .isNull();

        placeHold.handle(new PlaceHoldHandler.Command(
                session.id(),
                UUID.randomUUID(),
                List.of(),
                List.of(),
                List.of(new PlaceHoldHandler.Command.StandingLine("GA", 4))));
        var changes = queries.seatMapChanges(session.id(), seated.availabilityVersion(), null);

        assertThat(changes.standingZones()).hasSize(1);
        assertThat(changes.standingZones().get(0).available()).isEqualTo(96);
        assertThat(changes.seats())
                .as("đơn vị ảo của vé đứng không bao giờ trả từng cái")
                .isEmpty();
    }

    @Test
    @DisplayName("Người đã đăng nhập nhận hạn mức mua cập nhật kèm phần thay đổi")
    void han_muc_kem_phan_thay_doi() {
        var session = fixture.materialize(10, 0);
        UUID user = UUID.randomUUID();
        long v0 = queries.seatMap(session.id(), user).availabilityVersion();

        hold(session.id(), user, session.seatIds().subList(0, 2));

        assertThat(queries.seatMapChanges(session.id(), v0, user)
                        .purchaseAllowance()
                        .used())
                .isEqualTo(2);
        assertThat(queries.seatMapChanges(session.id(), v0, null).purchaseAllowance())
                .isNull();
    }

    @Test
    @DisplayName("Nhiều người giữ/nhả đồng thời: bản gộp từ phần thay đổi luôn khớp bản đầy đủ đọc lại")
    void dong_thoi_ban_gop_khop_ban_day_du() throws Exception {
        var session = fixture.materialize(300, 0);
        SeatMapView initial = queries.seatMap(session.id(), null);
        Map<UUID, String> replica = new HashMap<>(statuses(initial.seats()));
        long[] since = {initial.availabilityVersion()};

        AtomicBoolean writersDone = new AtomicBoolean(false);
        List<Callable<Integer>> jobs = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            jobs.add(() -> {
                UUID user = UUID.randomUUID();
                List<UUID> pool = new ArrayList<>(session.seatIds());
                Collections.shuffle(pool);
                var picked = pool.subList(0, 1 + ThreadLocalRandom.current().nextInt(3));
                var held = placeHold.handle(
                        new PlaceHoldHandler.Command(session.id(), user, List.copyOf(picked), List.of(), List.of()));
                if (ThreadLocalRandom.current().nextBoolean()) {
                    releaseHold.handle(held.holdId(), user);
                }
                return held.seatIds().size();
            });
        }

        // Client hỏi phần thay đổi liên tục trong lúc 60 người khác đang giữ/nhả.
        Thread poller = new Thread(() -> {
            while (!writersDone.get()) {
                applyChanges(replica, since, queries.seatMapChanges(session.id(), since[0], null));
            }
        });
        poller.start();
        var outcomes = Concurrently.run(jobs);
        writersDone.set(true);
        poller.join();
        applyChanges(replica, since, queries.seatMapChanges(session.id(), since[0], null));

        assertThat(Concurrently.successes(outcomes)).as("có lần giữ thành công").isPositive();
        assertThat(replica)
                .as("bản gộp từ phần thay đổi = bản đầy đủ đọc lại từ đầu")
                .isEqualTo(statuses(queries.seatMap(session.id(), null).seats()));
    }

    private static void applyChanges(Map<UUID, String> replica, long[] since, SeatMapChangesView changes) {
        assertThat(changes.resync()).isFalse();
        changes.seats().forEach(s -> replica.put(s.id(), s.status()));
        since[0] = changes.availabilityVersion();
    }

    private static Map<UUID, String> statuses(List<SeatMapView.Seat> seats) {
        return seats.stream().collect(Collectors.toMap(SeatMapView.Seat::id, SeatMapView.Seat::status));
    }

    private PlaceHoldHandler.Result hold(UUID sessionId, UUID user, List<UUID> seatIds) {
        return placeHold.handle(
                new PlaceHoldHandler.Command(sessionId, user, List.copyOf(seatIds), List.of(), List.of()));
    }

    private static SessionMaterializer.SessionManifest manifest(int seatedCount) {
        List<SessionMaterializer.SeatLine> lines = new ArrayList<>();
        for (int i = 1; i <= seatedCount; i++) {
            lines.add(new SessionMaterializer.SeatLine(
                    "A-" + i,
                    "A",
                    "Khan dai A",
                    "1",
                    String.valueOf(i),
                    BigDecimal.valueOf(i),
                    BigDecimal.ONE,
                    UUID.randomUUID(),
                    "Ve ngoi",
                    1_500_000L,
                    false));
        }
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
                lines,
                List.of());
    }

    private static SessionMaterializer.SessionManifest withSeatPrice(
            SessionMaterializer.SessionManifest m, long price) {
        Function<SessionMaterializer.SeatLine, SessionMaterializer.SeatLine> reprice =
                s -> new SessionMaterializer.SeatLine(
                        s.seatCode(),
                        s.zoneCode(),
                        s.sectionLabel(),
                        s.rowLabel(),
                        s.seatLabel(),
                        s.posX(),
                        s.posY(),
                        s.ticketTypeId(),
                        s.ticketTypeName(),
                        price,
                        s.blocked());
        return new SessionMaterializer.SessionManifest(
                m.eventSessionId(),
                m.eventId(),
                m.organizationId(),
                m.salesOpenAt(),
                m.salesCloseAt(),
                m.maxSeatedPerHold(),
                m.maxStandingPerHold(),
                m.maxUnitsPerHold(),
                m.maxTicketsPerCustomer(),
                m.seats().stream().map(reprice).toList(),
                m.standingBlocks());
    }
}
