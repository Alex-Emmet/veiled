package net.methanium.veiled.game.participant.admin;

import net.methanium.veiled.game.session.state.*;

import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.resolution.ResolutionStatus;
import net.methanium.veiled.game.content.role.transition.RoleAcquisitionService;

public final class AdminRoleService {
    private final GameSession session;
    private final RoleAcquisitionService acquisitions;
    public AdminRoleService(GameSession session, RoleAcquisitionService acquisitions) {
        this.session = session;
        this.acquisitions = acquisitions;
    }
    public AdminResult set(UUID id, String roleId, TeamPolicy policy, AdminActor actor, String reason) {
        java.util.Objects.requireNonNull(policy, "policy");
        java.util.Objects.requireNonNull(actor, "actor");
        java.util.Objects.requireNonNull(reason, "reason");
        var player = session.findPlayer(id);
        if (player == null || player.role() == null) return AdminResult.rejected(AdminResult.Code.INVALID, "MATCH_PARTICIPANT_REQUIRED");
        var destination = session.content().roles().get(roleId);
        if (destination == null) return AdminResult.rejected(AdminResult.Code.INVALID, "UNKNOWN_ROLE");
        if (player.role().definition().id().equals(roleId)) return AdminResult.unchanged("ROLE_ALREADY_CURRENT");
        var boundary = AdminRoleBoundary.rejection(session);
        if (boundary.isPresent()) return boundary.get();
        if (!session.possibleRoleIds().contains(roleId)) return AdminResult.rejected(AdminResult.Code.INVALID, "ROLE_OUTSIDE_MATCH_POOL");
        final RoleAcquisitionService.Plan plan;
        try { plan = acquisitions.prepare(id, destination, policy); }
        catch (RoleAcquisitionService.AcquisitionRejected rejected) {
            return AdminResult.rejected(AdminResult.Code.UNAVAILABLE, rejected.reason());
        }
        if (!acquisitions.current(plan)) return AdminResult.rejected(AdminResult.Code.STALE, "ROLE_ACQUISITION_CHANGED");
        var previousRole = player.role().definition().id();
        var previousTeam = player.effectiveTeam();
        session.views().mutate(() -> {
            try {
                var committed = acquisitions.commit(plan);
                session.ledger().causalFact(session.factContext(), new AdminRoleChangeRecord(committed.roleChangeFactId(), actor,
                    id, previousRole, roleId, previousTeam, player.effectiveTeam(), policy, reason));
                acquisitions.deliverInformation(plan);
                session.resolveEvent(committed.event());
            } catch (RuntimeException failure) {
                session.resolution().failAdministrativeMutation(failure);
                throw failure;
            }
            session.views().refreshActionBindings(Set.of(id));
            session.views().publishAll();
        });
        return session.resolution().status() == ResolutionStatus.FAILED
            ? new AdminResult(AdminResult.Code.FAILED, true, "ROLE_CHANGED_RESOLUTION_FAILED") : AdminResult.applied("ROLE_CHANGED");
    }
}
