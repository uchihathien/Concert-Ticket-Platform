// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.aichatbox.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexaticket.aichatbox.application.booking.BookingProposalUseCase;
import com.nexaticket.aichatbox.application.booking.ChatBookingFlow;
import com.nexaticket.aichatbox.application.booking.TicketBookingUseCase;
import com.nexaticket.aichatbox.domain.model.ActionCard;
import com.nexaticket.aichatbox.domain.model.CityNames;
import com.nexaticket.aichatbox.domain.model.EventBrief;
import com.nexaticket.aichatbox.domain.model.EventDetail;
import com.nexaticket.aichatbox.domain.model.ZoneAdmission;
import com.nexaticket.aichatbox.support.FakeCommerce;
import com.nexaticket.aichatbox.support.InMemoryBookingDraftRepository;
import com.nexaticket.aichatbox.support.InMemoryBookingProposalRepository;
import com.nexaticket.aichatbox.support.InMemoryChatHistory;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Đo số lượt khách phải nhắn để tới thẻ đề xuất, trên cùng một bộ kịch bản — chạy được trên cả bản trước và
 * sau khi tối ưu (chỉ dùng API công khai của {@link ChatBookingFlow}). Khách "ngoan": gặp chip thì bấm chip đầu
 * tiên, trừ khi kịch bản cho sẵn câu kế tiếp.
 *
 * <p>Chạy với {@code -Dbaseline=true} để chỉ in bảng (bản cũ không đạt các ngưỡng bên dưới); mặc định các ngưỡng
 * là chốt chặn: tối ưu mà để tụt lại thì test đỏ.
 */
class BookingFlowEfficiencyTest {

    private static final Instant NOW = Instant.parse("2026-10-23T10:00:00Z");
    private static final int MAX_TURNS = 6;

    private record Scenario(String name, String first, List<String> then, int maxTurns, int vipLeft) {
        Scenario(String name, String first, List<String> then, int maxTurns) {
            this(name, first, then, maxTurns, 10);
        }
    }

    private record Result(Scenario scenario, int userTurns, boolean completed, int questions) {}

    private final UUID userId = UUID.randomUUID();
    private final UUID banTamSession = UUID.randomUUID();
    private final UUID workshopSession = UUID.randomUUID();
    private final UUID matinee = UUID.randomUUID();
    private final UUID evening = UUID.randomUUID();
    private final Map<UUID, Map<String, Integer>> seatsLeft = new HashMap<>();

    @Test
    void so_luot_de_toi_the_de_xuat() {
        List<Scenario> scenarios = List.of(
                new Scenario(
                        "Một câu đủ ý: 2 vé VIP Bản Tâm ngày 9/1",
                        "Tôi muốn mua 2 vé VIP Bản Tâm ngày 9/1",
                        List.of(),
                        1),
                new Scenario(
                        "Nhờ bạn đi cùng: và một người bạn, VIP",
                        "cho mình và một người bạn đặt vé VIP Bản Tâm",
                        List.of(),
                        1),
                new Scenario("Có trần giá: dưới 1 triệu", "mua 2 vé Bản Tâm dưới 1 triệu", List.of(), 1),
                new Scenario("Hạng rẻ nhất ngay trong câu", "mua 2 vé Bản Tâm hạng rẻ nhất", List.of(), 1),
                new Scenario("Hai suất, khách nói giờ: 20h", "mua 2 vé VIP đêm nhạc Trịnh lúc 20h", List.of(), 1),
                new Scenario("Một suất một hạng, thiếu số vé", "đặt vé Workshop Gốm", List.of("3"), 2),
                new Scenario(
                        "Hạng khách chọn không đủ chỗ (cần 4, còn 2)", "mua 4 vé VIP Bản Tâm", List.of("2 vé"), 2, 2),
                new Scenario("Nói hạng trước, sự kiện sau", "mua 2 vé VIP", List.of("Bản Tâm"), 2),
                new Scenario("Đặt xong rồi đổi số vé", "mua 2 vé VIP Bản Tâm", List.of("đổi thành 3 vé"), 2),
                new Scenario(
                        "Đặt xong rồi đổi sang loại rẻ hơn",
                        "mua 2 vé VIP Bản Tâm",
                        List.of("cho mình loại rẻ hơn"),
                        2));

        List<Result> results = new ArrayList<>();
        for (Scenario scenario : scenarios) {
            results.add(run(scenario));
        }

        StringBuilder table = new StringBuilder(
                "\n| Kịch bản | Lượt khách | Câu hỏi của trợ lý | Tới được đề xuất |\n|---|---|---|---|\n");
        int turns = 0;
        int questions = 0;
        int done = 0;
        for (Result r : results) {
            table.append("| %s | %s | %d | %s |\n"
                    .formatted(
                            r.scenario().name(),
                            r.completed() ? String.valueOf(r.userTurns()) : "—",
                            r.questions(),
                            r.completed() ? "có" : "không"));
            if (r.completed()) {
                turns += r.userTurns();
                questions += r.questions();
                done++;
            }
        }
        table.append("| **Tổng (kịch bản hoàn thành)** | **%d** | **%d** | **%d/%d** |\n"
                .formatted(turns, questions, done, results.size()));
        System.out.println("[booking-flow-efficiency]" + table);

        if (!Boolean.getBoolean("baseline")) {
            for (Result r : results) {
                assertThat(r.completed()).as(r.scenario().name()).isTrue();
                assertThat(r.userTurns())
                        .as(r.scenario().name())
                        .isLessThanOrEqualTo(r.scenario().maxTurns());
            }
        }
    }

    // --- Người chơi ------------------------------------------------------------------------------

    private Result run(Scenario scenario) {
        Harness h = new Harness(scenario.vipLeft());
        Deque<String> scripted = new ArrayDeque<>(scenario.then());
        String message = scenario.first();
        int turns = 0;
        int questions = 0;
        while (turns < MAX_TURNS && message != null) {
            turns++;
            Optional<ChatBookingFlow.Turn> turn = h.flow.handle(h.sessionId, userId, message);
            if (turn.isEmpty()) {
                // Luồng không nhận: câu này sẽ rơi sang mô hình, không phải một bước đặt vé nữa.
                return new Result(scenario, turns, false, questions);
            }
            ActionCard card = turn.get().card();
            if (card instanceof ActionCard.BookingProposal) {
                // Kịch bản "đặt xong rồi đổi": còn câu kế tiếp thì đi tiếp từ thẻ đề xuất.
                if (scripted.isEmpty()) {
                    return new Result(scenario, turns, true, questions);
                }
                message = scripted.poll();
                continue;
            }
            if (card instanceof ActionCard.Choices choices) {
                questions++;
                message = scripted.isEmpty() ? choices.options().get(0).value() : scripted.poll();
                continue;
            }
            // Chỉ có chữ (vd. "bạn muốn đặt vé sự kiện nào?"): trả lời bằng câu kịch bản, hết thì bỏ cuộc.
            questions++;
            message = scripted.poll();
        }
        return new Result(scenario, turns, false, questions);
    }

    private final class Harness {
        final UUID sessionId = UUID.randomUUID();
        final ChatBookingFlow flow;

        Harness(int vipLeft) {
            Catalog catalog = new Catalog();
            catalog.put(banTam(), ZoneAdmission.SEATED);
            catalog.put(workshop(), ZoneAdmission.STANDING);
            catalog.put(trinh(), ZoneAdmission.SEATED);
            seatsLeft.clear();
            seatsLeft.put(banTamSession, Map.of("A", vipLeft, "B", 50, "C", 100));
            seatsLeft.put(workshopSession, Map.of("GA", 40));
            seatsLeft.put(matinee, Map.of("A", 12, "GA", 30));
            seatsLeft.put(evening, Map.of("A", 12, "GA", 30));
            Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
            InMemoryBookingProposalRepository proposals = new InMemoryBookingProposalRepository();
            InMemoryBookingDraftRepository drafts = new InMemoryBookingDraftRepository();
            FakeCommerce.Ordering ordering = new FakeCommerce.Ordering();
            BookingProposalUseCase proposalUseCase = new BookingProposalUseCase(
                    catalog,
                    proposals,
                    clock,
                    new TicketBookingUseCase(
                            catalog,
                            new FakeCommerce.Inventory(),
                            ordering,
                            new FakeCommerce.Credentials(),
                            Duration.ZERO),
                    new InMemoryChatHistory(),
                    drafts,
                    id -> seatsLeft.getOrDefault(id, Map.of()));
            flow = new ChatBookingFlow(
                    catalog,
                    id -> seatsLeft.getOrDefault(id, Map.of()),
                    proposalUseCase,
                    proposals,
                    drafts,
                    ordering,
                    new FakeCommerce.Credentials(),
                    clock);
        }
    }

    private static final class Catalog extends FakeCommerce.Catalog {
        @Override
        public List<EventBrief> searchEvents(String query, String city, String category, int limit) {
            List<String> words = query == null || query.isBlank()
                    ? List.of()
                    : List.of(CityNames.fold(query).split(" "));
            return events.values().stream()
                    .filter(e -> words.stream()
                            .allMatch(w -> CityNames.fold(e.title()).contains(w)))
                    .filter(e -> city == null || city.isBlank() || CityNames.same(city, e.city()))
                    .map(e -> new EventBrief(
                            e.slug(),
                            e.title(),
                            e.category(),
                            e.city(),
                            e.venueName(),
                            e.sessions().stream()
                                    .map(EventDetail.Session::startsAt)
                                    .min(Comparator.naturalOrder())
                                    .orElse(null),
                            null,
                            e.sessions().size()))
                    .limit(limit)
                    .toList();
        }
    }

    private EventDetail banTam() {
        return new EventDetail(
                "ban-tam",
                "BẢN TÂM - QUANG HÙNG MASTERD THE INITIAL FANCON",
                null,
                null,
                "nhac-song",
                "TP. Hồ Chí Minh",
                "SECC",
                "Tân Mỹ",
                List.of(new EventDetail.Session(
                        banTamSession,
                        Instant.parse("2027-01-09T12:30:00Z"),
                        Instant.parse("2027-01-09T15:00:00Z"),
                        Instant.parse("2027-01-09T10:00:00Z"),
                        List.of(
                                new EventDetail.Tier("VIP", 3_000_000L, "A", "Khán đài VIP"),
                                new EventDetail.Tier("Hợp Tâm", 1_997_997L, "B", "Khu Hợp Tâm"),
                                new EventDetail.Tier("Bản Thể", 497_997L, "C", "Khu Bản Thể")))));
    }

    private EventDetail workshop() {
        return new EventDetail(
                "workshop-gom",
                "Workshop Gốm",
                null,
                null,
                "hoi-thao",
                "Hà Nội",
                "Xưởng Gốm",
                "1 Hàng Bài",
                List.of(new EventDetail.Session(
                        workshopSession,
                        Instant.parse("2026-11-05T11:00:00Z"),
                        Instant.parse("2026-11-05T13:00:00Z"),
                        Instant.parse("2026-11-05T09:00:00Z"),
                        List.of(new EventDetail.Tier("Vé đứng", 250_000L, "GA", "Khu đứng")))));
    }

    private EventDetail trinh() {
        List<EventDetail.Tier> tiers = List.of(
                new EventDetail.Tier("VIP", 1_800_000L, "A", "Khán đài A"),
                new EventDetail.Tier("Phổ thông", 450_000L, "GA", "Khu đứng"));
        return new EventDetail(
                "dem-nhac-trinh",
                "Đêm nhạc Trịnh",
                null,
                null,
                "nhac-song",
                "Hà Nội",
                "Nhà hát Lớn",
                "1 Tràng Tiền",
                List.of(
                        new EventDetail.Session(
                                matinee,
                                Instant.parse("2026-11-20T08:00:00Z"),
                                Instant.parse("2026-11-20T10:00:00Z"),
                                Instant.parse("2026-11-20T07:00:00Z"),
                                tiers),
                        new EventDetail.Session(
                                evening,
                                Instant.parse("2026-11-20T13:00:00Z"),
                                Instant.parse("2026-11-20T15:00:00Z"),
                                Instant.parse("2026-11-20T12:00:00Z"),
                                tiers)));
    }
}
