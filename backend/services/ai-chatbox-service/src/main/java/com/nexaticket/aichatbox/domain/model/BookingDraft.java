// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.aichatbox.domain.model;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Lựa chọn đặt vé đang dở trong một phiên chat — khách đã chọn tới đâu, và chip nào đang hiện.
 *
 * <p>Không phải đề xuất: chưa đủ dữ liệu để tính tiền, chưa có hạn giữ chỗ. Đủ sự kiện, suất, khu
 * và số vé thì bản nháp được thay bằng một {@link BookingProposal} và bị xoá.
 *
 * @param choices chip của bước {@code awaiting} — mỗi chip mang sẵn giá trị có cấu trúc mà nó đặt
 *     vào bản nháp, nên khách bấm thì không phải đoán ngược từ chữ
 * @param prefs điều khách đã nói nhưng chưa quy được về một lựa chọn cụ thể (hạng "VIP", ngày 9/1, trần
 *     giá) — giữ lại để bước sau không hỏi lại
 */
public record BookingDraft(
        UUID chatSessionId,
        UUID userId,
        String eventSlug,
        UUID eventSessionId,
        String zoneCode,
        Integer quantity,
        String prompt,
        List<Choice> choices,
        Step awaiting,
        Instant updatedAt,
        Prefs prefs) {

    /**
     * Gợi ý để lọc, không phải lựa chọn: giá trị thật (slug, suất, khu) vẫn ở các trường chính và luôn được
     * kiểm với catalog. Mỗi trường {@code null} = khách chưa nói.
     *
     * @param tier chữ khách dùng cho hạng vé ("VIP", "đứng", "hạng rẻ nhất" không tính — đó là {@code order})
     * @param date ngày diễn khách muốn (giờ Việt Nam)
     * @param time giờ diễn khách muốn
     * @param maxPriceVnd trần giá MỘT vé
     * @param order {@code "CHEAPEST"} hoặc {@code "PRICIEST"} — khách nói "hạng rẻ nhất/đắt nhất" khi chưa
     *     biết sự kiện nào; chọn được hạng ở bước có sự kiện
     */
    public record Prefs(String tier, LocalDate date, LocalTime time, Long maxPriceVnd, String order) {

        public static final Prefs NONE = new Prefs(null, null, null, null, null);

        public boolean isEmpty() {
            return tier == null && date == null && time == null && maxPriceVnd == null && order == null;
        }

        public Prefs withTier(String value) {
            return new Prefs(value, date, time, maxPriceVnd, order);
        }

        public Prefs withDate(LocalDate value) {
            return new Prefs(tier, value, time, maxPriceVnd, order);
        }

        public Prefs withTime(LocalTime value) {
            return new Prefs(tier, date, value, maxPriceVnd, order);
        }

        public Prefs withMaxPrice(Long value) {
            return new Prefs(tier, date, time, value, order);
        }

        public Prefs withOrder(String value) {
            return new Prefs(tier, date, time, maxPriceVnd, value);
        }

        /** Bỏ phần đã được trả lời khi chọn xong suất: ngày và giờ không còn nghĩa. */
        public Prefs withoutWhen() {
            return new Prefs(tier, null, null, maxPriceVnd, order);
        }

        /** Bỏ phần đã được trả lời khi chọn xong hạng vé. */
        public Prefs withoutTier() {
            return new Prefs(null, date, time, null, null);
        }

        /** Điền chỗ trống bằng {@code other}; chỗ đã có giá trị thì giữ — cái khách vừa nói thắng cái cũ. */
        public Prefs mergedOver(Prefs other) {
            if (other == null) {
                return this;
            }
            return new Prefs(
                    tier != null ? tier : other.tier,
                    date != null ? date : other.date,
                    time != null ? time : other.time,
                    maxPriceVnd != null ? maxPriceVnd : other.maxPriceVnd,
                    order != null ? order : other.order);
        }
    }

    /** Bản nháp không ai chạm tới quá lâu thì bỏ: khách đã sang chuyện khác. */
    public static final Duration TTL = Duration.ofMinutes(30);

    /** Bước đang chờ khách — khớp CHECK {@code ck_draft_awaiting} của V0111. */
    public enum Step {
        EVENT,
        SESSION,
        ZONE,
        QUANTITY
    }

    /**
     * Một chip. {@code value} là câu gửi lại khi bấm; {@code hint} là dòng phụ ("còn 12 chỗ"); các
     * trường còn lại là thứ chip đặt vào bản nháp ({@code null} = không đổi).
     */
    public record Choice(
            String label,
            String value,
            String hint,
            String eventSlug,
            UUID eventSessionId,
            String zoneCode,
            Integer quantity) {

        public Choice {
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(value, "value");
        }
    }

    public BookingDraft {
        Objects.requireNonNull(chatSessionId, "chatSessionId");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(awaiting, "awaiting");
        Objects.requireNonNull(updatedAt, "updatedAt");
        choices = choices == null ? List.of() : List.copyOf(choices);
        prefs = prefs == null ? Prefs.NONE : prefs;
    }

    /** Bản nháp không kèm sở thích — dạng cũ trước V0112, và nhiều test. */
    public BookingDraft(
            UUID chatSessionId,
            UUID userId,
            String eventSlug,
            UUID eventSessionId,
            String zoneCode,
            Integer quantity,
            String prompt,
            List<Choice> choices,
            Step awaiting,
            Instant updatedAt) {
        this(
                chatSessionId,
                userId,
                eventSlug,
                eventSessionId,
                zoneCode,
                quantity,
                prompt,
                choices,
                awaiting,
                updatedAt,
                Prefs.NONE);
    }

    public boolean isFresh(Instant now) {
        return updatedAt.plus(TTL).isAfter(now);
    }

    /**
     * Chip khớp với câu khách vừa gửi — so theo nhãn hoặc câu gửi lại, không phân biệt hoa thường và
     * khoảng trắng thừa. Khớp chính xác, không khớp mờ: "khu VIP 2" không được rơi vào chip "Khu VIP".
     */
    public Optional<Choice> match(String message) {
        String said = normalize(message);
        return choices.stream()
                .filter(c -> normalize(c.value()).equals(said)
                        || normalize(c.label()).equals(said))
                .findFirst();
    }

    /**
     * Bản nháp sau khi khách chọn {@code choice}: điền các trường chip mang theo, giữ phần còn lại.
     *
     * <p>Đổi sự kiện thì suất và khu đã chọn không còn nghĩa; đổi suất thì khu đã chọn cũng vậy —
     * mỗi suất có bộ hạng vé riêng. Số vé thì giữ: "2 vé" vẫn là 2 vé ở suất khác.
     */
    public BookingDraft apply(Choice choice, Instant now) {
        String slug = eventSlug;
        UUID session = eventSessionId;
        String zone = zoneCode;
        Integer qty = quantity;
        if (choice.eventSlug() != null && !choice.eventSlug().equals(slug)) {
            slug = choice.eventSlug();
            session = null;
            zone = null;
        }
        if (choice.eventSessionId() != null && !choice.eventSessionId().equals(session)) {
            session = choice.eventSessionId();
            zone = null;
        }
        if (choice.zoneCode() != null) {
            zone = choice.zoneCode();
        }
        if (choice.quantity() != null) {
            qty = choice.quantity();
        }
        // Gợi ý đã được chip này trả lời thì bỏ: ngày/giờ khi đã có suất, hạng/trần giá khi đã có khu.
        Prefs kept = prefs;
        if (choice.eventSessionId() != null) {
            kept = kept.withoutWhen();
        }
        if (choice.zoneCode() != null) {
            kept = kept.withoutTier();
        }
        return new BookingDraft(chatSessionId, userId, slug, session, zone, qty, prompt, choices, awaiting, now, kept);
    }

    /** Bản nháp với bước kế tiếp và chip mới. */
    public BookingDraft asking(Step step, String newPrompt, List<Choice> newChoices, Instant now) {
        return new BookingDraft(
                chatSessionId,
                userId,
                eventSlug,
                eventSessionId,
                zoneCode,
                quantity,
                newPrompt,
                newChoices,
                step,
                now,
                prefs);
    }

    /** Bản nháp với sở thích mới (đã gộp), các trường khác giữ nguyên. */
    public BookingDraft withPrefs(Prefs newPrefs, Instant now) {
        return new BookingDraft(
                chatSessionId,
                userId,
                eventSlug,
                eventSessionId,
                zoneCode,
                quantity,
                prompt,
                choices,
                awaiting,
                now,
                newPrefs);
    }

    /** Bản nháp với các lựa chọn chính đặt thẳng (không qua chip) — dùng khi khách sửa bằng lời. */
    public BookingDraft with(String slug, UUID session, String zone, Integer qty, Instant now) {
        return new BookingDraft(chatSessionId, userId, slug, session, zone, qty, prompt, choices, awaiting, now, prefs);
    }

    private static String normalize(String text) {
        return text == null ? "" : text.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }
}
