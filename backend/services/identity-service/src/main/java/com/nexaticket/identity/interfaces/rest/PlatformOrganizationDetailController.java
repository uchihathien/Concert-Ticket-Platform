// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.identity.interfaces.rest;

import com.nexaticket.identity.application.command.ManageMembersHandler;
import com.nexaticket.identity.application.command.OrganizationLifecycleHandler;
import com.nexaticket.identity.application.command.RevokeInvitationHandler;
import com.nexaticket.identity.application.command.RevokeSessionsHandler;
import com.nexaticket.identity.application.command.SendPasswordResetHandler;
import com.nexaticket.identity.application.query.AuditQueries;
import com.nexaticket.identity.application.query.InvitationView;
import com.nexaticket.identity.application.query.MemberView;
import com.nexaticket.identity.application.query.OrganizationQueries;
import com.nexaticket.kernel.access.Permission;
import com.nexaticket.kernel.id.TenantId;
import com.nexaticket.kernel.id.UserId;
import com.nexaticket.platform.security.annotation.RequiresPermission;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Một tổ chức, nhìn và thao tác từ phía nền tảng.
 *
 * <p>Superadmin không phải thành viên nên {@code TenantFilter} trả 404 ở
 * {@code /v1/organizations/{id}/**} — cố ý. Đường đúng là {@code /v1/platform/**} (ADR-1010). Các
 * lệnh dùng lại nguyên handler của phía tổ chức, nên luật nghiệp vụ và vết kiểm toán không có bản
 * thứ hai. Không endpoint nào ở đây được thiếu {@link RequiresPermission}: filter không chặn hộ.
 */
@RestController
@Validated
@RequestMapping("/v1/platform/organizations/{organizationId}")
public class PlatformOrganizationDetailController {

    private final OrganizationQueries queries;
    private final AuditQueries auditQueries;
    private final OrganizationLifecycleHandler lifecycle;
    private final ManageMembersHandler manageMembers;
    private final RevokeInvitationHandler revokeInvitation;
    private final RevokeSessionsHandler revokeSessions;
    private final SendPasswordResetHandler sendPasswordReset;

    public PlatformOrganizationDetailController(
            OrganizationQueries queries,
            AuditQueries auditQueries,
            OrganizationLifecycleHandler lifecycle,
            ManageMembersHandler manageMembers,
            RevokeInvitationHandler revokeInvitation,
            RevokeSessionsHandler revokeSessions,
            SendPasswordResetHandler sendPasswordReset) {
        this.queries = queries;
        this.auditQueries = auditQueries;
        this.lifecycle = lifecycle;
        this.manageMembers = manageMembers;
        this.revokeInvitation = revokeInvitation;
        this.revokeSessions = revokeSessions;
        this.sendPasswordReset = sendPasswordReset;
    }

    @GetMapping
    @RequiresPermission(Permission.PLATFORM_ORG_MANAGE)
    public OrganizationSummary get(@PathVariable UUID organizationId) {
        return OrganizationSummary.from(queries.byId(TenantId.of(organizationId)));
    }

    @PatchMapping
    @RequiresPermission(Permission.PLATFORM_ORG_MANAGE)
    public OrganizationSummary rename(
            @PathVariable UUID organizationId, @Valid @RequestBody OrganizationController.RenameRequest request) {
        lifecycle.rename(TenantId.of(organizationId), request.name());
        return OrganizationSummary.from(queries.byId(TenantId.of(organizationId)));
    }

    @GetMapping("/members")
    @RequiresPermission(Permission.PLATFORM_ORG_MANAGE)
    public List<MemberView> members(@PathVariable UUID organizationId) {
        return queries.members(TenantId.of(organizationId));
    }

    @PatchMapping("/members/{userId}")
    @RequiresPermission(Permission.PLATFORM_ORG_MANAGE)
    public List<MemberView> changeRole(
            @PathVariable UUID organizationId,
            @PathVariable UUID userId,
            @Valid @RequestBody OrganizationController.RoleRequest request) {
        manageMembers.changeRole(TenantId.of(organizationId), UserId.of(userId), request.role());
        return queries.members(TenantId.of(organizationId));
    }

    @DeleteMapping("/members/{userId}")
    @RequiresPermission(Permission.PLATFORM_ORG_MANAGE)
    public List<MemberView> removeMember(@PathVariable UUID organizationId, @PathVariable UUID userId) {
        manageMembers.remove(TenantId.of(organizationId), UserId.of(userId));
        return queries.members(TenantId.of(organizationId));
    }

    @DeleteMapping("/members/{userId}/sessions")
    @RequiresPermission(Permission.PLATFORM_USER_MANAGE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeMemberSessions(
            @PathVariable UUID organizationId,
            @PathVariable UUID userId,
            @RequestParam(required = false) @Size(max = 500) String reason) {
        revokeSessions.revokeAll(UserId.of(userId), TenantId.of(organizationId), reason);
    }

    @PostMapping("/members/{userId}/password-reset")
    @RequiresPermission(Permission.PLATFORM_USER_MANAGE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void sendMemberPasswordReset(@PathVariable UUID organizationId, @PathVariable UUID userId) {
        sendPasswordReset.handle(UserId.of(userId), TenantId.of(organizationId));
    }

    @GetMapping("/invitations")
    @RequiresPermission(Permission.PLATFORM_ORG_MANAGE)
    public List<InvitationView> pendingInvitations(@PathVariable UUID organizationId) {
        return queries.pendingInvitations(TenantId.of(organizationId));
    }

    @DeleteMapping("/invitations/{invitationId}")
    @RequiresPermission(Permission.PLATFORM_ORG_MANAGE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeInvitation(@PathVariable UUID organizationId, @PathVariable UUID invitationId) {
        revokeInvitation.handle(TenantId.of(organizationId), invitationId);
    }

    @GetMapping("/audit-logs")
    @RequiresPermission(Permission.PLATFORM_AUDIT_READ)
    public List<AuditQueries.AuditEntry> auditLogs(
            @PathVariable UUID organizationId,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        return auditQueries.forOrganization(TenantId.of(organizationId), action, from, to, limit, offset);
    }
}
