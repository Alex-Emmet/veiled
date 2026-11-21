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
        final net.methanium.veiled.game.mechanics.resolution.ExactWork<RoleAcquisitionService.Plan> preparation;
        try {
            preparation = acquisitions.beginPrepare(id, destination, new RoleAcquisitionService.AcquisitionRequest(
                net.methanium.veiled.game.content.role.transition.policy.AcquisitionDescriptor.Kind.ADMINISTRATIVE, policy, null));
        } catch (RoleAcquisitionService.AcquisitionRejected rejected) {
            return AdminResult.rejected(AdminResult.Code.UNAVAILABLE, rejected.reason());
        }
        var previousRole = player.role().definition().id();
        var previousTeam = player.effectiveTeam();
        var operation = UUID.randomUUID();
        var outcome = new AdminResult[1];
        boolean prepared;
        try {
            prepared = preparation.advance(session.resolution().workBudgetForTick(session.currentTick()));
        } catch (RoleAcquisitionService.AcquisitionRejected rejected) {
            preparation.cancel();
            return AdminResult.rejected(AdminResult.Code.UNAVAILABLE, rejected.reason());
        }
        if (prepared && !acquisitions.current(preparation.completedValue()))
            return AdminResult.rejected(AdminResult.Code.STALE, "ROLE_ACQUISITION_CHANGED");

        java.util.function.Consumer<RoleAcquisitionService.Plan> install = plan -> {
            try {
                var committed = acquisitions.commit(plan);
                session.ledger().causalFact(session.factContext(), new AdminRoleChangeRecord(committed.roleChangeFactId(), actor,
                    id, previousRole, roleId, previousTeam, player.effectiveTeam(), policy, reason));
                session.resolution().enqueueChoiceEvaluation(acquisitions.beginDeliverInformation(plan)
                    .map(ignored -> java.util.List.of()), () -> {
                        session.resolveEvent(committed.event());
                        session.views().refreshActionBindings(Set.of(id));
                        session.views().publishAll();
                        settle(operation, outcome, AdminResult.applied("ROLE_CHANGED"));
                    });
            } catch (RuntimeException failure) {
                session.resolution().failAdministrativeMutation(failure);
                throw failure;
            }
        };
        session.views().mutate(() -> {
            if (prepared) install.accept(preparation.completedValue());
            else session.resolution().enqueueChoiceEvaluation(remaining(preparation, operation, outcome), () -> {
                if (outcome[0] != null) return;
                var plan = preparation.completedValue();
                if (acquisitions.current(plan)) install.accept(plan);
                else settle(operation, outcome, AdminResult.rejected(AdminResult.Code.STALE, "ROLE_ACQUISITION_CHANGED"));
            });
            session.resolution().pump();
        });
        if (session.resolution().status() == ResolutionStatus.FAILED)
            return new AdminResult(AdminResult.Code.FAILED, !player.role().definition().id().equals(previousRole), "ROLE_CHANGED_RESOLUTION_FAILED");
        return outcome[0] != null ? outcome[0] : new AdminResult(AdminResult.Code.PENDING, false, "ROLE_CHANGE_PENDING:" + operation);
    }

    // Continues a preparation that yielded; a rejection becomes the operation's result, not a resolution failure.
    private net.methanium.veiled.game.mechanics.resolution.ExactWork<java.util.List<
            net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution>> remaining(
            net.methanium.veiled.game.mechanics.resolution.ExactWork<RoleAcquisitionService.Plan> preparation,
            UUID operation, AdminResult[] outcome) {
        return new net.methanium.veiled.game.mechanics.resolution.ExactWork<>() {
            @Override
            public boolean advance(net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget budget) {
                try {
                    return preparation.advance(budget);
                } catch (RoleAcquisitionService.AcquisitionRejected rejected) {
                    settle(operation, outcome, AdminResult.rejected(AdminResult.Code.UNAVAILABLE, rejected.reason()));
                    return true;
                }
            }

            @Override
            public java.util.List<net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution> completedValue() {
                return java.util.List.of();
            }

            @Override
            public void cancel() {
                preparation.cancel();
            }
        };
    }

    // The audit entry is the final result for an operation that returned PENDING.
    private void settle(UUID operation, AdminResult[] outcome, AdminResult result) {
        outcome[0] = result;
        session.audit("admin_role_change", operation + ":" + result.code() + ":" + result.detail());
    }
}
