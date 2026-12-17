// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexaticket.catalog.application.CatalogErrorCode;
import com.nexaticket.catalog.application.query.PricingQuery;
import com.nexaticket.catalog.support.CatalogTestBase;
import com.nexaticket.platform.web.error.ApiException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Cả đường đi của ban tổ chức, qua HTTP thật: địa điểm → khu → sự kiện → suất → giá → publish →
 * khách nhìn thấy.
 *
 * <p>Test này tồn tại vì từng bước riêng lẻ đúng vẫn không bảo đảm cả chuỗi đúng. Ba thứ chỉ hỏng ở
 * mức chuỗi: thứ tự filter (mọi request đã đăng nhập trả 401), cách ly giữa các tổ chức (thấy được
 * dữ liệu của người khác), và ranh giới nháp/đã bán (khách thấy thứ chưa công bố).
 */
class CatalogFlowIT extends CatalogTestBase {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    PricingQuery pricing;

    @Test
    @DisplayName("dựng sự kiện, publish, khách thấy — và outbox có message cho Inventory")
    void ca_duong_di_cua_ban_to_chuc() throws Exception {
        UUID venueId = createVenue("Nhà hát Lớn", "Hà Nội");
        createZone(venueId, "A", "Khu A", 10, 20);

        UUID eventId = createEvent(venueId, "Đêm nhạc thử", "dem-nhac-thu");
        JsonNode withSession = createSession(eventId);
        UUID sessionId =
                UUID.fromString(withSession.path("sessions").get(0).path("id").asText());

        // Trước khi khai giá: đã có suất nhưng chưa bán được gì.
        assertThat(blockersOf(withSession)).containsExactly("SESSION_WITHOUT_TICKET_TYPE");

        UUID zoneId = UUID.fromString(
                withSession.path("venue").path("zones").get(0).path("id").asText());
        JsonNode priced = createTicketType(eventId, sessionId, zoneId, "Hạng A", 500_000);
        assertThat(blockersOf(priced)).isEmpty();

        // Chưa publish thì khách chưa thấy.
        mockMvc.perform(get("/v1/events/dem-nhac-thu"))
                .andExpect(res -> assertThat(res.getResponse().getStatus())
                        .as("sự kiện nháp phải là 404 với khách, không phải 200")
                        .isEqualTo(404));

        JsonNode published = publish(eventId);
        assertThat(published.path("status").asText()).isEqualTo("PUBLISHED");

        // Khách thấy, và thấy đủ giá.
        MvcResult detail = mockMvc.perform(get("/v1/events/dem-nhac-thu"))
                .andExpect(res -> assertThat(res.getResponse().getStatus()).isEqualTo(200))
                .andReturn();
        JsonNode body = json.readTree(detail.getResponse().getContentAsString());
        assertThat(body.path("title").asText()).isEqualTo("Đêm nhạc thử");
        assertThat(body.path("sessions")
                        .get(0)
                        .path("tiers")
                        .get(0)
                        .path("priceVnd")
                        .asLong())
                .isEqualTo(500_000);

        // Và Inventory đã có việc để làm: đúng một message, mang đúng số ghế của khu 10×20.
        List<String> payloads = jdbc.queryForList(
                "SELECT payload::text FROM outbox WHERE event_type = 'session.published'", String.class);
        assertThat(payloads).hasSize(1);
        JsonNode manifest = json.readTree(payloads.get(0));
        assertThat(manifest.path("eventSessionId").asText()).isEqualTo(sessionId.toString());
        assertThat(manifest.path("seats")).hasSize(200);
    }

    @Test
    @DisplayName("lịch diễn nội bộ: tổ chức, tên, mọi suất; sự kiện chưa có suất vẫn có mặt; id lạ bị bỏ")
    void lich_dien_noi_bo() throws Exception {
        UUID venueId = createVenue("Nhà hát Hoà Bình", "TP.HCM");
        createZone(venueId, "A", "Khu A", 2, 2);
        UUID withSessions = createEvent(venueId, "Đêm nhạc lịch", "dem-nhac-lich");
        createSession(withSessions);
        UUID withoutSessions = createEvent(venueId, "Đêm nhạc chưa có suất", "dem-nhac-chua-suat");

        MvcResult result = mockMvc.perform(get("/internal/events/schedules")
                        .param(
                                "eventIds",
                                withSessions.toString(),
                                withoutSessions.toString(),
                                UUID.randomUUID().toString()))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JsonNode body = json.readTree(result.getResponse().getContentAsString());
        assertThat(body).hasSize(2);
        for (JsonNode schedule : body) {
            assertThat(schedule.path("organizationId").asText()).isEqualTo(ORG.toString());
            assertThat(schedule.path("venueName").asText()).isEqualTo("Nhà hát Hoà Bình");
            if (schedule.path("eventId").asText().equals(withSessions.toString())) {
                assertThat(schedule.path("eventTitle").asText()).isEqualTo("Đêm nhạc lịch");
                assertThat(schedule.path("sessions")).hasSize(1);
                assertThat(schedule.path("sessions").get(0).path("startsAt").asText())
                        .isNotBlank();
            } else {
                assertThat(schedule.path("sessions")).isEmpty();
            }
        }
    }

    @Test
    @DisplayName("gửi lại hình học cho Inventory: thêm một message, sự kiện vẫn đang bán")
    void gui_lai_hinh_hoc() throws Exception {
        UUID venueId = createVenue("Nhà hát Tây Đô", "Cần Thơ");
        createZone(venueId, "A", "Khu A", 4, 5);
        UUID eventId = createEvent(venueId, "Đêm nhạc gửi lại", "dem-nhac-gui-lai");
        JsonNode withSession = createSession(eventId);
        UUID sessionId =
                UUID.fromString(withSession.path("sessions").get(0).path("id").asText());
        UUID zoneId = UUID.fromString(
                withSession.path("venue").path("zones").get(0).path("id").asText());
        createTicketType(eventId, sessionId, zoneId, "Hạng A", 300_000);
        publish(eventId);

        MvcResult result = mockMvc.perform(post("/v1/organizations/" + ORG + "/events/" + eventId + "/resync-inventory")
                        .header("Authorization", BEARER))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(json.readTree(result.getResponse().getContentAsString())
                        .path("sessions")
                        .asInt())
                .isEqualTo(1);

        // Hai message cho cùng một suất: một của lần publish, một của lần gửi lại. Inventory xử lý
        // được cả hai — cái sau chỉ đồng bộ toạ độ.
        assertThat(jdbc.queryForList(
                        "SELECT payload::text FROM outbox WHERE event_type = 'session.published'", String.class))
                .hasSize(2);

        // Và sự kiện KHÔNG bị rút xuống trong lúc đó — đó là cả lý do có đường này thay vì bảo ban
        // tổ chức unpublish rồi publish lại.
        mockMvc.perform(get("/v1/events/dem-nhac-gui-lai"))
                .andExpect(res -> assertThat(res.getResponse().getStatus()).isEqualTo(200));
    }

    @Test
    @DisplayName("gửi lại hình học cho sự kiện còn nháp: từ chối, vì nó sẽ dựng tồn kho lén")
    void gui_lai_hinh_hoc_cho_ban_nhap() throws Exception {
        UUID venueId = createVenue("Nhà hát Nháp", "Huế");
        createZone(venueId, "A", "Khu A", 2, 2);
        UUID eventId = createEvent(venueId, "Bản nháp", "ban-nhap-gui-lai");

        MvcResult result = mockMvc.perform(post("/v1/organizations/" + ORG + "/events/" + eventId + "/resync-inventory")
                        .header("Authorization", BEARER))
                .andReturn();

        // Sự kiện chưa bán thì chưa có tồn kho để đồng bộ, và gửi message cho nó sẽ DỰNG tồn kho —
        // tức publish qua một cửa không chạy preflight.
        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        assertThat(jdbc.queryForList(
                        "SELECT payload::text FROM outbox WHERE event_type = 'session.published'", String.class))
                .isEmpty();
    }

    @Test
    @DisplayName("không phải thành viên: 404 chứ không phải 403")
    void to_chuc_khac_thi_khong_thay() throws Exception {
        // 404 chứ không phải 403 là có chủ đích: 403 xác nhận rằng tài nguyên của tổ chức kia tồn
        // tại. Với một nền tảng nhiều ban tổ chức cạnh tranh nhau, đó đã là rò rỉ thông tin.
        mockMvc.perform(get("/v1/organizations/" + OTHER_ORG + "/events").header("Authorization", BEARER))
                .andExpect(res -> assertThat(res.getResponse().getStatus()).isEqualTo(404));
    }

    @Test
    @DisplayName("không có token: 401, và không lộ dữ liệu")
    void khong_co_token_thi_401() throws Exception {
        mockMvc.perform(get("/v1/organizations/" + ORG + "/events"))
                .andExpect(res -> assertThat(res.getResponse().getStatus()).isEqualTo(401));
    }

    @Test
    @DisplayName("danh sách công khai không cần đăng nhập")
    void danh_sach_cong_khai_mo() throws Exception {
        mockMvc.perform(get("/v1/events"))
                .andExpect(res -> assertThat(res.getResponse().getStatus()).isEqualTo(200));
    }

    @Test
    @DisplayName("thẻ công khai mang khung bán: đang bán, chưa mở bán, đang diễn (kể cả mốc đóng bán cũ sau giờ diễn)")
    void the_cong_khai_mang_khung_ban() throws Exception {
        UUID venueId = createVenue("Nhà hát Khung Bán", "Hà Nội");
        createZone(venueId, "A", "Khu A", 2, 5);
        UUID eventId = createEvent(venueId, "Đêm nhạc khung bán", "dem-nhac-khung-ban");
        JsonNode withSession = createSession(eventId);
        UUID sessionId =
                UUID.fromString(withSession.path("sessions").get(0).path("id").asText());
        UUID zoneId = UUID.fromString(
                withSession.path("venue").path("zones").get(0).path("id").asText());
        createTicketType(eventId, sessionId, zoneId, "Hạng A", 300_000);
        publish(eventId);

        // 1. Đang bán: đóng bán đúng giờ diễn (createSession) → salesOpenUntil = giờ diễn.
        JsonNode onSale = publicCard("dem-nhac-khung-ban");
        Instant startsAt = Instant.parse(onSale.path("nextSessionAt").asText());
        assertThat(Instant.parse(onSale.path("salesOpenUntil").asText())).isEqualTo(startsAt);
        assertThat(onSale.path("nextSalesOpenAt").isNull()).isTrue();
        assertThat(onSale.path("liveUntil").isNull()).isTrue();

        // 2. Chưa mở bán.
        jdbc.update(
                "UPDATE event_sessions SET sales_open_at = now() + interval '5 days',"
                        + " sales_close_at = starts_at - interval '1 hour' WHERE id = ?",
                sessionId);
        JsonNode notOpen = publicCard("dem-nhac-khung-ban");
        assertThat(notOpen.path("salesOpenUntil").isNull()).isTrue();
        assertThat(Instant.parse(notOpen.path("nextSalesOpenAt").asText()))
                .isAfter(Instant.now().plus(Duration.ofDays(4)));

        // 3. Đang diễn, với dữ liệu cũ khai mốc đóng bán SAU giờ diễn: không được tính là đang bán.
        jdbc.update(
                "UPDATE event_sessions SET starts_at = now() - interval '10 minutes', ends_at = now() + interval '2 hours',"
                        + " sales_open_at = now() - interval '2 days', sales_close_at = now() + interval '1 hour'"
                        + " WHERE id = ?",
                sessionId);
        JsonNode live = publicCard("dem-nhac-khung-ban");
        assertThat(live.path("salesOpenUntil").isNull()).isTrue();
        assertThat(live.path("nextSessionAt").isNull()).isTrue();
        assertThat(Instant.parse(live.path("liveUntil").asText())).isAfter(Instant.now());
    }

    private JsonNode publicCard(String slug) throws Exception {
        MvcResult result =
                mockMvc.perform(get("/v1/events").param("size", "60")).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        for (JsonNode item :
                json.readTree(result.getResponse().getContentAsString()).path("items")) {
            if (slug.equals(item.path("slug").asText())) {
                return item;
            }
        }
        throw new AssertionError("Không thấy thẻ " + slug);
    }

    @Test
    @DisplayName("nhân viên check-in thấy suất đã từng publish nhưng không thấy bản nháp")
    void staff_chon_suat_checkin() throws Exception {
        UUID venueId = createVenue("Nhà hát Staff", "Đà Nẵng");
        createZone(venueId, "A", "Khu A", 4, 5);
        UUID publishedEventId = createEvent(venueId, "Đêm nhạc đã bán", "dem-nhac-staff");
        JsonNode sessionResponse = createSession(publishedEventId);
        UUID sessionId = UUID.fromString(
                sessionResponse.path("sessions").get(0).path("id").asText());
        UUID zoneId = UUID.fromString(
                sessionResponse.path("venue").path("zones").get(0).path("id").asText());
        createTicketType(publishedEventId, sessionId, zoneId, "Hạng A", 400_000);
        publish(publishedEventId);
        mockMvc.perform(post("/v1/organizations/" + ORG + "/events/" + publishedEventId + "/unpublish")
                        .header("Authorization", BEARER))
                .andExpect(res -> assertThat(res.getResponse().getStatus()).isEqualTo(200));

        UUID draftEventId = createEvent(venueId, "Bản nháp", "ban-nhap-staff");
        createSession(draftEventId);
        actAsCheckinStaff();

        MvcResult result = mockMvc.perform(
                        get("/v1/organizations/" + ORG + "/checkin-sessions").header("Authorization", BEARER))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JsonNode sessions = json.readTree(result.getResponse().getContentAsString());
        assertThat(sessions).hasSize(1);
        assertThat(sessions.get(0).path("eventSessionId").asText()).isEqualTo(sessionId.toString());
        assertThat(sessions.get(0).path("eventTitle").asText()).isEqualTo("Đêm nhạc đã bán");
        assertThat(sessions.get(0).path("venueName").asText()).isEqualTo("Nhà hát Staff");

        mockMvc.perform(get("/v1/organizations/" + OTHER_ORG + "/checkin-sessions")
                        .header("Authorization", BEARER))
                .andExpect(res -> assertThat(res.getResponse().getStatus()).isEqualTo(404));
    }

    @Test
    @DisplayName("publish khi chưa đủ điều kiện: 409 kèm danh sách vướng mắc")
    void publish_som_thi_bao_ro_thieu_gi() throws Exception {
        UUID venueId = createVenue("Địa điểm chưa khai khu", "Hà Nội");
        UUID eventId = createEvent(venueId, "Sự kiện dở dang", "su-kien-do-dang");

        MvcResult result = mockMvc.perform(post("/v1/organizations/" + ORG + "/events/" + eventId + "/publish")
                        .header("Authorization", BEARER))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        JsonNode error = json.readTree(result.getResponse().getContentAsString());
        assertThat(error.path("code").asText()).isEqualTo("PUBLISH_BLOCKED");
        // Danh sách này là thứ màn hình quản trị vẽ thành checklist đỏ.
        assertThat(error.path("meta").path("blockers").toString())
                .contains("VENUE_WITHOUT_ZONE")
                .contains("NO_SESSION");
    }

    @Test
    @DisplayName("khai giá hai lần cho cùng một khu: 409, không phải 500")
    void khai_gia_trung_khu() throws Exception {
        UUID venueId = createVenue("Nhà hát", "Hà Nội");
        createZone(venueId, "A", "Khu A", 5, 5);
        UUID eventId = createEvent(venueId, "Sự kiện", "su-kien-trung-khu");
        JsonNode withSession = createSession(eventId);
        UUID sessionId =
                UUID.fromString(withSession.path("sessions").get(0).path("id").asText());
        UUID zoneId = UUID.fromString(
                withSession.path("venue").path("zones").get(0).path("id").asText());

        createTicketType(eventId, sessionId, zoneId, "Hạng A", 500_000);

        MvcResult second = mockMvc.perform(post("/v1/organizations/" + ORG + "/events/" + eventId + "/sessions/"
                                + sessionId + "/ticket-types")
                        .header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(java.util.Map.of(
                                "venueZoneId", zoneId, "name", "Hạng A lần hai", "priceVnd", 600_000))))
                .andReturn();

        assertThat(second.getResponse().getStatus()).isEqualTo(409);
        assertThat(json.readTree(second.getResponse().getContentAsString())
                        .path("code")
                        .asText())
                .isEqualTo("ZONE_ALREADY_PRICED");
    }

    @Test
    @DisplayName("rút xuống: khách không thấy nữa, nhưng dữ liệu còn nguyên")
    void rut_xuong_khong_xoa_gi() throws Exception {
        UUID venueId = createVenue("Nhà hát", "Hà Nội");
        createZone(venueId, "A", "Khu A", 5, 5);
        UUID eventId = createEvent(venueId, "Sự kiện rút", "su-kien-rut");
        JsonNode withSession = createSession(eventId);
        UUID sessionId =
                UUID.fromString(withSession.path("sessions").get(0).path("id").asText());
        UUID zoneId = UUID.fromString(
                withSession.path("venue").path("zones").get(0).path("id").asText());
        createTicketType(eventId, sessionId, zoneId, "Hạng A", 500_000);
        publish(eventId);

        mockMvc.perform(post("/v1/organizations/" + ORG + "/events/" + eventId + "/unpublish")
                        .header("Authorization", BEARER))
                .andExpect(res -> assertThat(res.getResponse().getStatus()).isEqualTo(200));

        mockMvc.perform(get("/v1/events/su-kien-rut"))
                .andExpect(res -> assertThat(res.getResponse().getStatus()).isEqualTo(404));

        // Suất diễn và hạng vé vẫn còn: khách đã mua vé phải vào được, nên rút xuống không được
        // xoá gì cả.
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM ticket_types WHERE event_session_id = ?", Integer.class, sessionId))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("rút xuống rồi bán lại: báo giá bị từ chối khi đang rút, outbox có message dừng bán cho suất")
    void rut_xuong_dung_ban_roi_ban_lai() throws Exception {
        UUID venueId = createVenue("Nhà hát", "Hà Nội");
        createZone(venueId, "A", "Khu A", 5, 5);
        UUID eventId = createEvent(venueId, "Sự kiện dừng bán", "su-kien-dung-ban");
        JsonNode withSession = createSession(eventId);
        UUID sessionId =
                UUID.fromString(withSession.path("sessions").get(0).path("id").asText());
        UUID zoneId = UUID.fromString(
                withSession.path("venue").path("zones").get(0).path("id").asText());
        createTicketType(eventId, sessionId, zoneId, "Hạng A", 500_000);
        publish(eventId);
        assertThat(pricing.resolve(sessionId, null, 500_000).discountVnd()).isZero();

        mockMvc.perform(post("/v1/organizations/" + ORG + "/events/" + eventId + "/unpublish")
                        .header("Authorization", BEARER))
                .andExpect(res -> assertThat(res.getResponse().getStatus()).isEqualTo(200));

        // Chốt đồng bộ: ordering hỏi giá trước khi ghi đơn, và câu trả lời bây giờ là "không bán".
        assertThatThrownBy(() -> pricing.resolve(sessionId, null, 500_000))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.errorCode())
                        .isEqualTo(CatalogErrorCode.EVENT_NOT_ON_SALE));

        // Chốt bất đồng bộ: Inventory được báo đóng cửa giữ chỗ của đúng suất này.
        List<String> halts = jdbc.queryForList(
                "SELECT payload::text FROM outbox WHERE event_type = 'session.sales_halted' AND aggregate_id = ?",
                String.class,
                sessionId);
        assertThat(halts).hasSize(1);
        JsonNode halt = json.readTree(halts.get(0));
        assertThat(halt.path("eventSessionId").asText()).isEqualTo(sessionId.toString());
        assertThat(halt.path("reason").asText()).isEqualTo("UNPUBLISHED");
        Instant haltedAt = Instant.parse(halt.path("haltedAt").asText());

        publish(eventId);

        // Bán lại: báo giá được, và message publish mới mang mốc MỚI HƠN mốc dừng — đó là thứ
        // Inventory dựa vào để mở cửa lại, bất kể hai message tới nơi theo thứ tự nào.
        assertThat(pricing.resolve(sessionId, null, 500_000).discountVnd()).isZero();
        List<String> published = jdbc.queryForList(
                """
                SELECT payload::text FROM outbox
                 WHERE event_type = 'session.published' AND aggregate_id = ?
                 ORDER BY seq
                """,
                String.class,
                sessionId);
        assertThat(published).hasSize(2);
        Instant republishedAt = Instant.parse(
                json.readTree(published.get(1)).path("publishedAt").asText());
        assertThat(republishedAt).isAfterOrEqualTo(haltedAt);
    }

    @Test
    @DisplayName("huỷ sự kiện đang bán: báo giá bị từ chối, outbox có message dừng bán lý do CANCELLED")
    void huy_dung_ban() throws Exception {
        UUID venueId = createVenue("Nhà hát", "Hà Nội");
        createZone(venueId, "A", "Khu A", 5, 5);
        UUID eventId = createEvent(venueId, "Sự kiện bị huỷ", "su-kien-bi-huy");
        JsonNode withSession = createSession(eventId);
        UUID sessionId =
                UUID.fromString(withSession.path("sessions").get(0).path("id").asText());
        UUID zoneId = UUID.fromString(
                withSession.path("venue").path("zones").get(0).path("id").asText());
        createTicketType(eventId, sessionId, zoneId, "Hạng A", 500_000);
        publish(eventId);

        mockMvc.perform(post("/v1/organizations/" + ORG + "/events/" + eventId + "/cancel")
                        .header("Authorization", BEARER))
                .andExpect(res -> assertThat(res.getResponse().getStatus()).isEqualTo(200));

        assertThatThrownBy(() -> pricing.resolve(sessionId, null, 500_000))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.errorCode())
                        .isEqualTo(CatalogErrorCode.EVENT_NOT_ON_SALE));
        assertThat(jdbc.queryForList(
                        """
                        SELECT payload->>'reason' FROM outbox
                         WHERE event_type = 'session.sales_halted' AND aggregate_id = ?
                        """,
                        String.class,
                        sessionId))
                .containsExactly("CANCELLED");
    }

    // --- gọi API -----------------------------------------------------------

    private UUID createVenue(String name, String city) throws Exception {
        MvcResult result = mockMvc.perform(post("/v1/organizations/" + ORG + "/venues")
                        .header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(java.util.Map.of("name", name, "city", city))))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        return UUID.fromString(json.readTree(result.getResponse().getContentAsString())
                .path("id")
                .asText());
    }

    private void createZone(UUID venueId, String code, String name, int rows, int seatsPerRow) throws Exception {
        MvcResult result = mockMvc.perform(post("/v1/organizations/" + ORG + "/venues/" + venueId + "/zones")
                        .header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(java.util.Map.of(
                                "zoneCode", code,
                                "name", name,
                                "kind", "SEATED",
                                "rowCount", rows,
                                "seatsPerRow", seatsPerRow))))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
    }

    private UUID createEvent(UUID venueId, String title, String slug) throws Exception {
        MvcResult result = mockMvc.perform(post("/v1/organizations/" + ORG + "/events")
                        .header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(java.util.Map.of(
                                "venueId", venueId, "title", title, "slug", slug, "category", "nhac-song"))))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        return UUID.fromString(json.readTree(result.getResponse().getContentAsString())
                .path("id")
                .asText());
    }

    private JsonNode createSession(UUID eventId) throws Exception {
        Instant startsAt = Instant.now().plus(Duration.ofDays(30));
        MvcResult result = mockMvc.perform(post("/v1/organizations/" + ORG + "/events/" + eventId + "/sessions")
                        .header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(java.util.Map.of(
                                "startsAt", startsAt.toString(),
                                "salesOpenAt", Instant.now().toString(),
                                "salesCloseAt", startsAt.toString()))))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        return json.readTree(result.getResponse().getContentAsString());
    }

    private JsonNode createTicketType(UUID eventId, UUID sessionId, UUID zoneId, String name, long priceVnd)
            throws Exception {
        MvcResult result = mockMvc.perform(post("/v1/organizations/" + ORG + "/events/" + eventId + "/sessions/"
                                + sessionId + "/ticket-types")
                        .header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(
                                java.util.Map.of("venueZoneId", zoneId, "name", name, "priceVnd", priceVnd))))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        return json.readTree(result.getResponse().getContentAsString());
    }

    private JsonNode publish(UUID eventId) throws Exception {
        MvcResult result = mockMvc.perform(post("/v1/organizations/" + ORG + "/events/" + eventId + "/publish")
                        .header("Authorization", BEARER))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        return json.readTree(result.getResponse().getContentAsString());
    }

    private static List<String> blockersOf(JsonNode detail) {
        List<String> names = new java.util.ArrayList<>();
        detail.path("blockers").forEach(node -> names.add(node.asText()));
        return names;
    }
}
