package net.methanium.veiled.server.match;

import net.methanium.veiled.game.session.error.GameRuleException;

import net.methanium.veiled.server.item.physical.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.server.*;

import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class MatchAdministrationServices {
    private final MinecraftServer server;
    private final Supplier<GameSession> session;
    private final Supplier<GameSession> requireSession;
    private final Predicate<GameSession> healthyMatch;
    private final BooleanSupplier matchTerminating;
    private final Runnable usingServerThread;
    private final net.methanium.veiled.server.item.physical.MatchThrowService itemThrows;
    private final Predicate<ServerPlayer> inMatchLevel;
    private net.methanium.veiled.server.match.PausedParticipantGuard pauseGuard;

    public MatchAdministrationServices(MinecraftServer server, Supplier<GameSession> session, Supplier<GameSession> requireSession,
            Predicate<GameSession> healthyMatch, BooleanSupplier matchTerminating, Runnable usingServerThread,
            net.methanium.veiled.server.item.physical.MatchThrowService itemThrows, Predicate<ServerPlayer> inMatchLevel) {
        this.server = server;
        this.session = session;
        this.requireSession = requireSession;
        this.healthyMatch = healthyMatch;
        this.matchTerminating = matchTerminating;
        this.usingServerThread = usingServerThread;
        this.itemThrows = itemThrows;
        this.inMatchLevel = inMatchLevel;
    }

    public boolean hasPauseGuard() { return pauseGuard != null; }
    public void clearPauseGuard() { if (pauseGuard != null) pauseGuard.clear(); }
    public void enforcePause(GameSession active) { pauseGuard.enforce(active); }
    public void reanchorPausedParticipant(UUID id) { if (pauseGuard != null) pauseGuard.reanchor(id); }

    public net.methanium.veiled.game.participant.admin.AdminResult pauseMatch(boolean paused,
            net.methanium.veiled.game.participant.admin.AdminActor actor) {
        usingServerThread.run();
        var active = requireSession.get();
        if (!healthyMatch.test(active)) return net.methanium.veiled.game.participant.admin.AdminResult.rejected(
            net.methanium.veiled.game.participant.admin.AdminResult.Code.FAILED, "match_faulted");
        if (paused == active.paused()) return active.setPaused(paused, server.getTickCount(), actor);
        if (paused && !active.canPause()) return net.methanium.veiled.game.participant.admin.AdminResult.rejected(
            net.methanium.veiled.game.participant.admin.AdminResult.Code.LOCKED, "pause_boundary_required");
        if (pauseGuard == null) pauseGuard = new net.methanium.veiled.server.match.PausedParticipantGuard(server);
        if (paused) pauseGuard.prepareAnchors(active);
        var result = active.setPaused(paused, server.getTickCount(), actor);
        if (paused && result.changed()) {
            pauseGuard.enterPreparedPause();
            for (var participant : active.players()) itemThrows.discard(participant.id());
        } else if (!paused) pauseGuard.clear();
        return result;
    }
    public net.methanium.veiled.game.participant.admin.AdminResult setPlayerRole(UUID player, String roleId,
            net.methanium.veiled.game.participant.admin.TeamPolicy policy, net.methanium.veiled.game.participant.admin.AdminActor actor, String reason) {
        usingServerThread.run();
        var active = session.get();
        if (active == null) return net.methanium.veiled.game.participant.admin.AdminResult.rejected(
            net.methanium.veiled.game.participant.admin.AdminResult.Code.UNAVAILABLE, "ACTIVE_MATCH_REQUIRED");
        if (!healthyMatch.test(active)) return net.methanium.veiled.game.participant.admin.AdminResult.rejected(
            net.methanium.veiled.game.participant.admin.AdminResult.Code.FAILED, "MATCH_UNHEALTHY");
        return active.adminRoles().set(player, roleId, policy, actor, reason);
    }
    public net.methanium.veiled.game.participant.admin.AdminResult chooseAdminDecision(net.methanium.veiled.game.participant.admin.AdminActor actor,
            UUID owner, UUID token, java.util.function.Supplier<AbilityTarget> parser) {
        usingServerThread.run();
        var active = requireSession.get();
        if (!healthyMatch.test(active)) return net.methanium.veiled.game.participant.admin.AdminResult.rejected(
            net.methanium.veiled.game.participant.admin.AdminResult.Code.FAILED, "match_faulted");
        return active.adminDecisions().choose(actor, owner, token, parser);
    }
    public net.methanium.veiled.game.participant.admin.AdminResult recoverAdminDecision(net.methanium.veiled.game.participant.admin.AdminActor actor,
            UUID owner, UUID token) {
        usingServerThread.run();
        var active = requireSession.get();
        if (!healthyMatch.test(active)) return net.methanium.veiled.game.participant.admin.AdminResult.rejected(
            net.methanium.veiled.game.participant.admin.AdminResult.Code.FAILED, "match_faulted");
        return active.adminDecisions().recover(actor, owner, token);
    }
    public boolean canForceNightProgress() {
        GameSession active = session.get();
        if (!healthyMatch.test(active) || active.paused()) return false;
        return switch (active.phase()) {
            case NIGHT_SELECTION -> active.resolution().stable() && !active.actions().inputsFrozen();
            case NIGHT_RESOLUTION -> active.prompts().hasPending();
            default -> false;
        };
    }











    public List<net.methanium.veiled.debug.AuditEntry> auditEntries() {
        return session.get() == null ? List.of() : session.get().auditEntries();
    }
    public void skipPhase() {
        var active = requireSession.get();
        if (!healthyMatch.test(active)) throw new GameRuleException("MATCH_FAULTED");
        if (active.paused()) throw new GameRuleException("MATCH_PAUSED");
        if (!active.resolution().stable()) throw new GameRuleException("RESOLUTION_UNSETTLED");
        active.skipPhase();
    }

    public void forceNightProgress() {
        GameSession active = requireSession.get();
        if (!healthyMatch.test(active)) throw new GameRuleException("MATCH_FAULTED");
        if (active.paused()) throw new GameRuleException("MATCH_PAUSED");
        switch (active.phase()) {
            case NIGHT_SELECTION -> {
                active.forceCloseNightSelection();
            }
            case NIGHT_RESOLUTION -> {
                if (!active.prompts().hasPending()) {
                    throw VeiledOperationException.translated("error.veiled.game.night_not_awaiting_prompt");
                }
                int forced = active.prompts().forceResolveAccordingToPolicy();
                if (forced == 0) throw VeiledOperationException.translated("error.veiled.game.prompt_recovery_requires_choice");
                active.audit("admin_force_night_prompts", Integer.toString(forced));
            }
            default -> throw VeiledOperationException.translated("error.veiled.game.not_waiting_for_night_input");
        }
        active.views().publishAll();
    }

    public net.methanium.veiled.game.participant.admin.AdminResult forceNightPlayer(UUID playerId,
            net.methanium.veiled.game.participant.admin.AdminActor actor) {
        usingServerThread.run();
        GameSession active = requireSession.get();
        if (!healthyMatch.test(active)) return net.methanium.veiled.game.participant.admin.AdminResult.rejected(
            net.methanium.veiled.game.participant.admin.AdminResult.Code.FAILED, "match_faulted");
        if (active.phase() != net.methanium.veiled.game.session.state.MatchPhase.NIGHT_SELECTION)
            throw VeiledOperationException.translated("error.veiled.game.not_waiting_for_night_input");
        if (!active.resolution().stable()) return net.methanium.veiled.game.participant.admin.AdminResult.rejected(
            net.methanium.veiled.game.participant.admin.AdminResult.Code.LOCKED, "resolution_unsettled");
        var pending = active.adminDecisions().pending(playerId).stream()
            .filter(value -> value.descriptor().reference() instanceof net.methanium.veiled.game.participant.admin.AdminDecisionRef.Night).toList();
        int[] changed = { 0 };
        active.views().mutate(() -> {
            for (var decision : pending)
                if (active.adminDecisions().emergencySkip(actor, playerId, decision.token()).changed()) changed[0]++;
        });
        return changed[0] == 0 ? net.methanium.veiled.game.participant.admin.AdminResult.unchanged("no_missing_decisions")
            : net.methanium.veiled.game.participant.admin.AdminResult.applied("night_skipped");
    }

    public net.methanium.veiled.game.participant.admin.AdminResult forceNightPlayer(UUID playerId) {
        return forceNightPlayer(playerId, new net.methanium.veiled.game.participant.admin.AdminActor(null, "server"));
    }

    public net.methanium.veiled.game.participant.admin.AdminResult addDiscussionTime(long seconds,
            net.methanium.veiled.game.participant.admin.AdminActor actor) {
        usingServerThread.run();
        var active = requireSession.get();
        if (!healthyMatch.test(active)) return net.methanium.veiled.game.participant.admin.AdminResult.rejected(
            net.methanium.veiled.game.participant.admin.AdminResult.Code.FAILED, "match_faulted");
        final long ticks;
        try { ticks = Math.multiplyExact(seconds, net.methanium.veiled.config.model.VeiledTicks.SECOND); }
        catch (ArithmeticException invalid) { return net.methanium.veiled.game.participant.admin.AdminResult.rejected(
            net.methanium.veiled.game.participant.admin.AdminResult.Code.INVALID, "invalid_duration"); }
        return active.extendDiscussion(ticks, actor);
    }

    public net.methanium.veiled.game.participant.admin.AdminResult returnPlayer(UUID id) {
        usingServerThread.run();
        var active = session.get();
        var player = server.getPlayerList().getPlayer(id);
        if (active == null || active.finished() || matchTerminating.getAsBoolean() || player == null
                || active.findPlayer(id) == null || !active.player(id).connected()
                || active.positionController().assignment(id) == null || !inMatchLevel.test(player))
            return net.methanium.veiled.game.participant.admin.AdminResult.rejected(
                net.methanium.veiled.game.participant.admin.AdminResult.Code.UNAVAILABLE, "position_unavailable");
        active.positionController().forceIntoPosition(List.of(id));
        reanchorPausedParticipant(id);
        active.views().publish(id);
        return net.methanium.veiled.game.participant.admin.AdminResult.applied("player_returned");
    }

}
