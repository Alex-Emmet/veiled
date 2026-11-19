package net.methanium.veiled.server.admin;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.*;

import net.methanium.veiled.server.setup.*;

import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.content.role.roster.search.RosterPlanner;
import net.minecraft.server.MinecraftServer;

public final class NextMatchRoleAdministration {
    private final MinecraftServer server;
    private final WaitingRoster waitingRoster;
    private final ContentCatalog content;
    private final RosterPlanner rosterPlanner;
    private final WaitingConfigurationCoordinator configuration;
    private final PlayerConnectionCoordinator connections;
    private final BooleanSupplier locked;
    private final Supplier<GameSession> session;
    private final net.methanium.veiled.server.admin.NextMatchRoleAssignments nextMatchRoles =
        new net.methanium.veiled.server.admin.NextMatchRoleAssignments();
    private record PinValidationInputs(net.methanium.veiled.game.content.role.roster.model.RosterConfiguration configuration,
            List<UUID> participants, long pinsRevision) {}
    private PinValidationInputs pinValidationInputs;
    private List<net.methanium.veiled.map.validation.ValidationIssue> pinValidationIssues = List.of();

    public NextMatchRoleAdministration(MinecraftServer server, WaitingRoster waitingRoster, ContentCatalog content,
            RosterPlanner rosterPlanner, WaitingConfigurationCoordinator configuration,
            PlayerConnectionCoordinator connections, BooleanSupplier locked, Supplier<GameSession> session) {
        this.server = server;
        this.waitingRoster = waitingRoster;
        this.content = content;
        this.rosterPlanner = rosterPlanner;
        this.configuration = configuration;
        this.connections = connections;
        this.locked = locked;
        this.session = session;
    }

    public long revision() { return nextMatchRoles.revision(); }
    public void consume(net.methanium.veiled.server.admin.NextMatchRoleAssignments.Snapshot snapshot) { nextMatchRoles.consume(snapshot); }
    public boolean nextRoleAssignmentsLocked() { return locked.getAsBoolean(); }

    public net.methanium.veiled.server.admin.NextMatchRoleAssignments.Snapshot nextRoleAssignmentsSnapshot() {
        return nextMatchRoles.snapshot();
    }

    public net.methanium.veiled.game.participant.admin.AdminResult setNextRoleAssignment(UUID player, String roleId) {
        usingServerThread();
        var code = net.methanium.veiled.game.participant.admin.AdminResult.Code.INVALID;
        if (nextRoleAssignmentsLocked()) return net.methanium.veiled.game.participant.admin.AdminResult.rejected(
            net.methanium.veiled.game.participant.admin.AdminResult.Code.LOCKED, "ALLOCATION_LOCKED");
        if (waitingRoster.find(player).isEmpty() && server.getPlayerList().getPlayer(player) == null
                && (session.get() == null || session.get().findPlayer(player) == null))
            return net.methanium.veiled.game.participant.admin.AdminResult.rejected(code, "UNKNOWN_PLAYER");
        if (!content.roles().containsKey(roleId)) return net.methanium.veiled.game.participant.admin.AdminResult.rejected(code, "UNKNOWN_ROLE");
        if (!configuration.waitingConfig().roster().configuration().possibleRoleIds().contains(roleId))
            return net.methanium.veiled.game.participant.admin.AdminResult.rejected(code, "RESERVED_ROLE_DISABLED");
        var identity = net.methanium.veiled.game.content.role.definition.RoleSamplingIdentity.of(roleId);
        if (nextMatchRoles.snapshot().entries().entrySet().stream().anyMatch(entry -> !entry.getKey().equals(player)
                && net.methanium.veiled.game.content.role.definition.RoleSamplingIdentity.of(entry.getValue().roleId()).equals(identity)))
            return net.methanium.veiled.game.participant.admin.AdminResult.rejected(code, "DUPLICATE_ROLE_IDENTITY");
        if (!nextMatchRoles.set(player, roleId)) return net.methanium.veiled.game.participant.admin.AdminResult.unchanged("RESERVATION_UNCHANGED");
        configuration.invalidateSetupProjection();
        return net.methanium.veiled.game.participant.admin.AdminResult.applied("RESERVATION_SET");
    }

    public net.methanium.veiled.game.participant.admin.AdminResult clearNextRoleAssignment(UUID player) {
        usingServerThread();
        if (nextRoleAssignmentsLocked()) return net.methanium.veiled.game.participant.admin.AdminResult.rejected(
            net.methanium.veiled.game.participant.admin.AdminResult.Code.LOCKED, "ALLOCATION_LOCKED");
        if (!nextMatchRoles.clear(player)) return net.methanium.veiled.game.participant.admin.AdminResult.unchanged("RESERVATION_ABSENT");
        configuration.invalidateSetupProjection();
        return net.methanium.veiled.game.participant.admin.AdminResult.applied("RESERVATION_CLEARED");
    }

    public List<net.methanium.veiled.map.validation.ValidationIssue> validateNextRoleAssignments() {
        var pins = nextMatchRoles.snapshot();
        var participants = List.copyOf(connections.waitingRosterSnapshot().participants());
        var roster = configuration.waitingConfig().roster().configuration();
        var inputs = new PinValidationInputs(roster, participants, pins.revision());
        if (inputs.equals(pinValidationInputs)) return pinValidationIssues;
        var issues = new java.util.ArrayList<net.methanium.veiled.map.validation.ValidationIssue>();
        var identities = new java.util.HashSet<String>();
        pins.roleIds().forEach((player, role) -> {
            String reason = !participants.contains(player) ? "excluded" : !content.roles().containsKey(role)
                ? "unknown_role" : !roster.possibleRoleIds().contains(role) ? "disabled_role"
                : !identities.add(net.methanium.veiled.game.content.role.definition.RoleSamplingIdentity.of(role)) ? "duplicate" : null;
            if (reason != null) issues.add(new net.methanium.veiled.map.validation.ValidationIssue(
                net.methanium.veiled.map.validation.IssueSeverity.ERROR, "game.admin_role_assignments." + reason,
                "adminRoleAssignments", List.of(connections.knownPlayerName(player), role)));
        });
        if (issues.isEmpty() && !pins.entries().isEmpty()) {
            try {
                var definitions = pins.roleIds().values().stream().sorted().map(content::role).toList();
                if (rosterPlanner.findWithForcedRoles(roster, participants.size(), definitions).isEmpty())
                    issues.add(new net.methanium.veiled.map.validation.ValidationIssue(net.methanium.veiled.map.validation.IssueSeverity.ERROR, "game.admin_role_assignments.infeasible", "adminRoleAssignments"));
            } catch (IllegalArgumentException invalid) {
                issues.add(new net.methanium.veiled.map.validation.ValidationIssue(net.methanium.veiled.map.validation.IssueSeverity.ERROR, "game.admin_role_assignments.infeasible", "adminRoleAssignments"));
            }
        }
        pinValidationInputs = inputs;
        pinValidationIssues = List.copyOf(issues);
        return pinValidationIssues;
    }

    private void usingServerThread() {
        if (!server.isSameThread()) throw new IllegalStateException("Administrative mutations require server thread");
    }
}
