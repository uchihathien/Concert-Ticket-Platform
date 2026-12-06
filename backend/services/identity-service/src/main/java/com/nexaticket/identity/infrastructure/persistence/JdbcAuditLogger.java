// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.identity.infrastructure.persistence;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexaticket.identity.application.command.AuditLogger;
import com.nexaticket.identity.application.command.ExternalAuditWriter;
import com.nexaticket.kernel.id.CorrelationContext;
import com.nexaticket.kernel.id.TenantId;
import com.nexaticket.platform.security.tenant.TenantContext;
import com.nexaticket.platform.security.tenant.TenantPath;
import com.nexaticket.platform.security.tenant.TenantScope;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Ghi audit trong cùng transaction với thay đổi, để không bao giờ có thay đổi thiếu vết. */
@Component
public class JdbcAuditLogger implements AuditLogger, ExternalAuditWriter {

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public JdbcAuditLogger(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Override
    public void record(
            String action, String entityType, UUID entityId, Map<String, Object> before, Map<String, Object> after) {
        TenantScope scope = TenantContext.current();
        UUID organizationId = organizationOf(scope);
        jdbc.update(
                """
                INSERT INTO audit_logs (id, actor_user_id, organization_id, action, entity_type,
                                        entity_id, before_state, after_state, correlation_id)
                VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?)
                """,
                UUID.randomUUID(),
                scope.userId() == null ? null : scope.userId().value(),
                organizationId,
                action,
                entityType,
                entityId,
                toJson(before),
                toJson(after),
                CorrelationContext.current());
    }

    /**
     * Tổ chức bị tác động. Ở {@code /v1/platform/organizations/{id}/**} superadmin không có tổ chức
     * đang chọn, nên đọc từ đường dẫn — thiếu nó thì thao tác của nền tảng lên một tổ chức không hiện
     * trong nhật ký của chính tổ chức đó (ADR-1010). Chỉ dùng để GHI VẾT, không cấp quyền gì.
     */
    private static UUID organizationOf(TenantScope scope) {
        if (scope.activeTenant() != null) {
            return scope.activeTenant().value();
        }
        if (!scope.superAdmin()
                || !(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) {
            return null;
        }
        TenantId tenant = TenantPath.organizationOf(attributes.getRequest().getRequestURI())
                .tenant();
        return tenant == null ? null : tenant.value();
    }

    @Override
    public void recordFor(
            UUID actorUserId,
            UUID organizationId,
            String action,
            String entityType,
            UUID entityId,
            Map<String, Object> details) {
        jdbc.update(
                """
                INSERT INTO audit_logs (id, actor_user_id, organization_id, action, entity_type,
                                        entity_id, after_state, correlation_id)
                VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?)
                """,
                UUID.randomUUID(),
                actorUserId,
                organizationId,
                action,
                entityType,
                entityId,
                toJson(details),
                CorrelationContext.current());
    }

    private String toJson(Map<String, Object> value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalArgumentException("Không serialize được audit payload", e);
        }
    }
}
