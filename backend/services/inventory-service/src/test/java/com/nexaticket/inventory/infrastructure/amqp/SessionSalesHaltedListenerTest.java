// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.inventory.infrastructure.amqp;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexaticket.inventory.application.command.SalesGateHandler;
import com.nexaticket.inventory.support.AmqpMessages;
import com.nexaticket.platform.idempotency.ProcessedEvents;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Consumer {@code session.sales_halted}: Catalog rút/huỷ sự kiện, Inventory đóng cửa giữ chỗ.
 *
 * <p>Tên field ở đây chép từ {@code SessionSalesHaltedPayload} của catalog-service — đổi tên ở một
 * bên mà quên bên kia là mọi lệnh dừng bán bị bỏ qua lặng lẽ, và vé của sự kiện đã huỷ lại bán được.
 */
class SessionSalesHaltedListenerTest {

    private static final String QUEUE = "inventory.catalog.session-sales-halted";
    private static final UUID SESSION = UUID.fromString("00000000-0000-4000-a000-0000000000a1");
    private static final UUID EVENT = UUID.fromString("00000000-0000-4000-a000-0000000000e1");
    private static final UUID ORG = UUID.fromString("00000000-0000-4000-a000-0000000000f1");
    private static final String HALTED_AT = "2026-10-05T08:30:00Z";

    private static final String VALID_PAYLOAD =
            """
            {"eventSessionId": "%s", "eventId": "%s", "organizationId": "%s",
             "reason": "CANCELLED", "haltedAt": "%s"}
            """
                    .formatted(SESSION, EVENT, ORG, HALTED_AT);

    private final SalesGateHandler salesGate = mock(SalesGateHandler.class);
    private final ProcessedEvents processed = mock(ProcessedEvents.class);

    private final SessionSalesHaltedListener listener =
            new SessionSalesHaltedListener(salesGate, processed, new ObjectMapper());

    @BeforeEach
    void setUp() {
        when(processed.markIfNew(anyString(), anyString())).thenReturn(true);
    }

    @Test
    @DisplayName("Message hợp lệ: dừng bán đúng suất, đúng mốc và lý do; đánh dấu theo messageId trên đúng queue")
    void dung_ban_dung_suat() {
        UUID messageId = UUID.randomUUID();

        listener.onSalesHalted(AmqpMessages.event(messageId, "session.sales_halted", VALID_PAYLOAD));

        verify(processed).markIfNew(QUEUE, messageId.toString());
        verify(salesGate).halt(SESSION, Instant.parse(HALTED_AT), "CANCELLED");
    }

    @Test
    @DisplayName("Message trùng (đã xử lý): không ghi lần hai")
    void message_trung() {
        UUID messageId = UUID.randomUUID();
        when(processed.markIfNew(QUEUE, messageId.toString())).thenReturn(false);

        listener.onSalesHalted(AmqpMessages.event(messageId, "session.sales_halted", VALID_PAYLOAD));

        verifyNoInteractions(salesGate);
    }

    @Test
    @DisplayName("Thân không phải JSON: ack và bỏ, không đánh dấu")
    void than_khong_phai_json() {
        assertThatCode(() ->
                        listener.onSalesHalted(AmqpMessages.event(UUID.randomUUID(), "session.sales_halted", "<xml/>")))
                .doesNotThrowAnyException();

        verifyNoInteractions(salesGate, processed);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
            strings = {
                "{\"haltedAt\": \"2026-10-05T08:30:00Z\", \"reason\": \"CANCELLED\"}",
                "{\"eventSessionId\": \"khong-phai-uuid\", \"haltedAt\": \"2026-10-05T08:30:00Z\"}",
                "{\"eventSessionId\": \"00000000-0000-4000-a000-0000000000a1\"}",
                "{\"eventSessionId\": \"00000000-0000-4000-a000-0000000000a1\", \"haltedAt\": \"hôm qua\"}"
            })
    @DisplayName("Thiếu hoặc sai khuôn suất/mốc dừng: message rác vĩnh viễn — ack và bỏ, không ném để chặn queue")
    void payload_sai_khuon(String payload) {
        assertThatCode(() ->
                        listener.onSalesHalted(AmqpMessages.event(UUID.randomUUID(), "session.sales_halted", payload)))
                .doesNotThrowAnyException();

        verifyNoInteractions(salesGate);
    }

    @Test
    @DisplayName("Thiếu lý do: vẫn dừng bán — lý do chỉ để người vận hành đọc, không được làm mất lệnh dừng")
    void thieu_ly_do_van_dung() {
        String payload = "{\"eventSessionId\": \"%s\", \"haltedAt\": \"%s\"}".formatted(SESSION, HALTED_AT);

        listener.onSalesHalted(AmqpMessages.event(UUID.randomUUID(), "session.sales_halted", payload));

        verify(salesGate).halt(SESSION, Instant.parse(HALTED_AT), "UNKNOWN");
    }

    @Test
    @DisplayName("Ghi hỏng: ném lại để rollback cả dấu đã xử lý — message được giao lại")
    void ghi_hong_thi_nem_lai() {
        doThrow(new IllegalStateException("db down")).when(salesGate).halt(any(), any(), anyString());

        assertThatThrownBy(() -> listener.onSalesHalted(
                        AmqpMessages.event(UUID.randomUUID(), "session.sales_halted", VALID_PAYLOAD)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("db down");
    }
}
