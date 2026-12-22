// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.aichatbox.infrastructure.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexaticket.aichatbox.domain.model.BookingDraft;
import com.nexaticket.aichatbox.domain.port.BookingDraftRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Bảng {@code chat_booking_drafts} (V0111). Chip lưu dạng JSONB — chúng chỉ được đọc lại nguyên khối. */
@Repository
public class JdbcBookingDraftRepository implements BookingDraftRepository {

    private static final TypeReference<List<BookingDraft.Choice>> CHOICES = new TypeReference<>() {};

    private final JdbcClient db;
    private final ObjectMapper json;

    public JdbcBookingDraftRepository(JdbcClient db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    @Override
    public Optional<BookingDraft> find(UUID chatSessionId, UUID userId) {
        return db.sql(
                        """
                        select chat_session_id, user_id, event_slug, event_session_id, zone_code, quantity,
                               prompt, choices::text as choices, awaiting, updated_at, prefs::text as prefs
                        from chat_booking_drafts
                        where chat_session_id = :sessionId and user_id = :userId
                        """)
                .param("sessionId", chatSessionId)
                .param("userId", userId)
                .query(this::map)
                .optional();
    }

    @Override
    public void save(BookingDraft d) {
        db.sql(
                        """
                        insert into chat_booking_drafts
                            (chat_session_id, user_id, event_slug, event_session_id, zone_code, quantity,
                             prompt, choices, awaiting, updated_at, prefs)
                        values (:sessionId, :userId, :slug, :eventSessionId, :zoneCode, :quantity,
                                :prompt, cast(:choices as jsonb), :awaiting, :updatedAt, cast(:prefs as jsonb))
                        on conflict (chat_session_id) do update set
                            event_slug = excluded.event_slug,
                            event_session_id = excluded.event_session_id,
                            zone_code = excluded.zone_code,
                            quantity = excluded.quantity,
                            prompt = excluded.prompt,
                            choices = excluded.choices,
                            awaiting = excluded.awaiting,
                            updated_at = excluded.updated_at,
                            prefs = excluded.prefs
                        where chat_booking_drafts.user_id = excluded.user_id
                        """)
                .param("sessionId", d.chatSessionId())
                .param("userId", d.userId())
                .param("slug", d.eventSlug())
                .param("eventSessionId", d.eventSessionId())
                .param("zoneCode", d.zoneCode())
                .param("quantity", d.quantity())
                .param("prompt", d.prompt())
                .param("choices", write(d.choices()))
                .param("awaiting", d.awaiting().name())
                .param("updatedAt", Timestamp.from(d.updatedAt()))
                .param("prefs", writePrefs(d.prefs()))
                .update();
    }

    @Override
    public void delete(UUID chatSessionId, UUID userId) {
        db.sql("delete from chat_booking_drafts where chat_session_id = :sessionId and user_id = :userId")
                .param("sessionId", chatSessionId)
                .param("userId", userId)
                .update();
    }

    private BookingDraft map(ResultSet rs, int row) throws SQLException {
        return new BookingDraft(
                rs.getObject("chat_session_id", UUID.class),
                rs.getObject("user_id", UUID.class),
                rs.getString("event_slug"),
                rs.getObject("event_session_id", UUID.class),
                rs.getString("zone_code"),
                rs.getObject("quantity", Integer.class),
                rs.getString("prompt"),
                read(rs.getString("choices")),
                BookingDraft.Step.valueOf(rs.getString("awaiting")),
                rs.getTimestamp("updated_at").toInstant(),
                readPrefs(rs.getString("prefs")));
    }

    /**
     * Sở thích dạng JSON phẳng {@code {tier, date, time, maxPriceVnd}} — viết tay thay vì để Jackson
     * tuần tự hoá record, để định dạng ngày/giờ không phụ thuộc cấu hình ObjectMapper của từng môi trường.
     */
    private String writePrefs(BookingDraft.Prefs prefs) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (prefs.tier() != null) {
            out.put("tier", prefs.tier());
        }
        if (prefs.date() != null) {
            out.put("date", prefs.date().toString());
        }
        if (prefs.time() != null) {
            out.put("time", prefs.time().toString());
        }
        if (prefs.maxPriceVnd() != null) {
            out.put("maxPriceVnd", prefs.maxPriceVnd());
        }
        if (prefs.order() != null) {
            out.put("order", prefs.order());
        }
        try {
            return json.writeValueAsString(out);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Không tuần tự hoá được sở thích của bản nháp", e);
        }
    }

    private BookingDraft.Prefs readPrefs(String text) {
        if (text == null || text.isBlank()) {
            return BookingDraft.Prefs.NONE;
        }
        try {
            JsonNode node = json.readTree(text);
            return new BookingDraft.Prefs(
                    node.hasNonNull("tier") ? node.get("tier").asText() : null,
                    node.hasNonNull("date") ? LocalDate.parse(node.get("date").asText()) : null,
                    node.hasNonNull("time") ? LocalTime.parse(node.get("time").asText()) : null,
                    node.hasNonNull("maxPriceVnd") ? node.get("maxPriceVnd").asLong() : null,
                    node.hasNonNull("order") ? node.get("order").asText() : null);
        } catch (JsonProcessingException | RuntimeException e) {
            // Hỏng thì coi như khách chưa nói: chỉ mất gợi ý lọc, không mất lựa chọn thật.
            return BookingDraft.Prefs.NONE;
        }
    }

    private String write(List<BookingDraft.Choice> choices) {
        try {
            return json.writeValueAsString(choices);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Không tuần tự hoá được chip của bản nháp", e);
        }
    }

    private List<BookingDraft.Choice> read(String text) {
        try {
            return text == null ? List.of() : json.readValue(text, CHOICES);
        } catch (JsonProcessingException e) {
            // Chip hỏng thì coi như không có chip: khách gõ lại là xong, không đáng một lỗi 500.
            return List.of();
        }
    }
}
