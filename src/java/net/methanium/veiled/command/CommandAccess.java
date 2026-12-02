package net.methanium.veiled.command;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.runtime.*;
import net.methanium.veiled.server.setup.*;

import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.runtime.AdministrationAvailability;
import net.methanium.veiled.server.runtime.VeiledPermissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

public final class CommandAccess {
    private CommandAccess() {}

    public static boolean administrator(CommandSourceStack source) {
        return VeiledPermissions.canAdminister(source);
    }

    public static boolean player(CommandSourceStack source) {
        return source.getEntity() instanceof ServerPlayer
            && ServerRuntime.find(source.getServer()) != null;
    }

    public static boolean administratorPlayer(CommandSourceStack source) {
        return administrator(source) && source.getEntity() instanceof ServerPlayer;
    }

    private static AdministrationAvailability availability(CommandSourceStack source) {
        var manager = ServerRuntime.find(source.getServer());
        if (manager == null) return null;
        var player = source.getPlayer();
        return manager.setupAccess().administrationAvailability(player == null ? null : player.getUUID());
    }

    private static boolean allowed(CommandSourceStack source, boolean playerOnly,
            java.util.function.Predicate<AdministrationAvailability> capability) {
        if (!(playerOnly ? administratorPlayer(source) : administrator(source))) return false;
        var availability = availability(source);
        return availability != null && capability.test(availability);
    }

    public static boolean canStartMatch(CommandSourceStack source) {
        var available = availability(source);
        return canConfigureWaiting(source) && available != null && available.canStartMatch();
    }

    public static boolean canStopMatch(CommandSourceStack source) {
        return allowed(source, false, AdministrationAvailability::canStopMatch);
    }

    public static boolean canOpenEditor(CommandSourceStack source) {
        return allowed(source, true, AdministrationAvailability::canOpenEditor);
    }

    public static boolean canModifyEditor(CommandSourceStack source) {
        return allowed(source, true, AdministrationAvailability::canModifyEditor);
    }

    public static boolean canInspectEditor(CommandSourceStack source) {
        return allowed(source, true, AdministrationAvailability::canInspectEditor);
    }

    public static boolean canCancelEditor(CommandSourceStack source) {
        return allowed(source, true, AdministrationAvailability::canCancelEditor);
    }

    public static boolean canOpenPreview(CommandSourceStack source) {
        return allowed(source, true, AdministrationAvailability::canOpenPreview);
    }

    public static boolean canExitPreview(CommandSourceStack source) {
        return allowed(source, true, AdministrationAvailability::canExitPreview);
    }

    public static boolean canConfigureWaiting(CommandSourceStack source) {
        return net.methanium.veiled.server.setup.SetupAuthority.mayConfigure(source);
    }

    public static boolean canConfigureWaitingPlayer(CommandSourceStack source) {
        return source.getEntity() instanceof ServerPlayer && canConfigureWaiting(source);
    }

    public static boolean canRetryCleanup(CommandSourceStack source) {
        return allowed(source, false, AdministrationAvailability::pendingCleanup);
    }

    public static boolean canForceNightProgress(CommandSourceStack source) {
        if (!administrator(source)) return false;
        var manager = ServerRuntime.find(source.getServer());
        return manager != null && manager.matchAdministration().canForceNightProgress();
    }

    public static boolean canEditNextAssignments(CommandSourceStack source) {
        return net.methanium.veiled.server.admin.AdminAuthority.mayManageNextAssignments(source)
            && !ServerRuntime.get(source.getServer()).nextMatchRoles().nextRoleAssignmentsLocked();
    }

    public static boolean canMutateMatch(CommandSourceStack source) {
        var manager = ServerRuntime.find(source.getServer());
        return administrator(source) && manager != null && manager.healthyMatch(manager.session());
    }

    public static boolean canSkipPhase(CommandSourceStack source) {
        if (!canMutateMatch(source)) return false;
        var active = ServerRuntime.get(source.getServer()).session();
        return !active.paused() && (active.resolution().stable()
            || active.phase() == net.methanium.veiled.game.session.state.MatchPhase.NIGHT_RESOLUTION
                && active.resolution().acceptsPromptInput() && active.prompts().hasPending());
    }

    public static boolean canSkipNightPlayer(CommandSourceStack source) {
        if (!canMutateMatch(source)) return false;
        var active = ServerRuntime.get(source.getServer()).session();
        return active.resolution().stable() && active.phase() == net.methanium.veiled.game.session.state.MatchPhase.NIGHT_SELECTION && !active.actions().inputsFrozen();
    }

    public static boolean canExtendDiscussion(CommandSourceStack source) {
        if (!canMutateMatch(source)) return false;
        var active = ServerRuntime.get(source.getServer()).session();
        return active.resolution().stable() && (active.phase() == net.methanium.veiled.game.session.state.MatchPhase.FREE_DAY
            || active.phase() == net.methanium.veiled.game.session.state.MatchPhase.MEETING
                && active.meeting().state() == net.methanium.veiled.game.mechanics.meeting.MeetingState.DISCUSSION);
    }
    public static boolean canReturnPlayer(CommandSourceStack source) {
        var manager = ServerRuntime.find(source.getServer());
        return administrator(source) && manager != null && manager.session() != null
            && !manager.session().finished() && !manager.matchTerminating();
    }
    public static boolean canTerminateFailedMatch(CommandSourceStack source) {
        var manager = ServerRuntime.find(source.getServer());
        return administrator(source) && manager != null && manager.session() != null
            && manager.session().resolution().status() == net.methanium.veiled.game.mechanics.resolution.ResolutionStatus.FAILED;
    }
    public static boolean canSetRole(CommandSourceStack source) {
        return canMutateMatch(source) && net.methanium.veiled.game.participant.admin.AdminRoleBoundary.rejection(
            ServerRuntime.get(source.getServer()).session()).isEmpty();
    }
    public static boolean canPauseMatch(CommandSourceStack source) {
        return canMutateMatch(source) && (ServerRuntime.get(source.getServer()).session().paused()
            || ServerRuntime.get(source.getServer()).session().canPause());
    }
    public static boolean canResumeMatch(CommandSourceStack source) {
        return canMutateMatch(source) && ServerRuntime.get(source.getServer()).session().phase()
            != net.methanium.veiled.game.session.state.MatchPhase.STARTING;
    }
    public static boolean canCheckMatch(CommandSourceStack source) {
        var manager = ServerRuntime.find(source.getServer());
        return administrator(source) && manager != null && manager.session() == null;
    }

    public static boolean canReloadMaps(CommandSourceStack source) {
        if (!administrator(source)) return false;
        var manager = ServerRuntime.find(source.getServer());
        return manager != null && manager.mapOperations().canReloadMaps();
    }

    public static boolean canDeleteMap(CommandSourceStack source) {
        if (!administrator(source)) return false;
        var manager = ServerRuntime.find(source.getServer());
        return manager != null && manager.mapOperations().canDeleteMapNow();
    }
}
