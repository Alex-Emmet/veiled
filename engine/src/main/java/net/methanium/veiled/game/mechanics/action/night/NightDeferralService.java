package net.methanium.veiled.game.mechanics.action.night;

import net.methanium.veiled.game.mechanics.death.life.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.PendingActionDeathPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext;

import net.methanium.veiled.game.mechanics.action.intent.LockedNightAction;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.event.GameEvent;

public final class NightDeferralService {
    private final GameSession session;
    private final List<LockedNightAction> pending = new ArrayList<>();
    public record NightDeferred(int round, UUID source) implements net.methanium.veiled.game.history.HistoryFact {}

    public NightDeferralService(GameSession session) { this.session = session; }
    public boolean receivingDeferredNight() {
        return wasDeferred(session.round() - 1) || pending.stream().anyMatch(action -> action.resolveRound() == session.round());
    }
    public boolean wasDeferred(int round) {
        return session.ledger().timeline().stream().anyMatch(fact -> fact.value() instanceof NightDeferred deferred && deferred.round() == round);
    }
    public boolean active() { return wasDeferred(session.round()); }

    public void hold(List<LockedNightAction> selected, AbilityExecutor executor) {
        var actions = new ArrayList<>(selected.stream()
            .filter(action -> action.ability().definition().resolutionTiming() == ResolutionTiming.NIGHT_END).toList());
        actions.addAll(automaticActions(executor));
        for (var action : actions) {
            var locked = action.ability().lockedCopy();
            if (locked.definition().id().equals("hydra_resolve"))
                session.collectiveNightActions().lockedHydra().ifPresent(decision ->
                    locked.memory().set(net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys.HYDRA_LOCKED_DECISION, decision));
            pending.add(new LockedNightAction(action.actor(), locked, action.intent(), action.event(), action.selectedRound(),
                session.round() + 1, action.ownerRoleGeneration(), action.selectionSequence(), action.selectionSpec(),
                null, action.executionId(), action.ownerLife()));
            var source = session.ledger().timeline().stream().filter(fact -> fact.value() instanceof NightDeferred deferred
                && deferred.round() == session.round()).reduce((first, second) -> second).orElse(null);
            if (source != null) {
                var deferred = (NightDeferred) source.value();
                session.ledger().causalFact(session.factContext(), new DeferredAction(source.id(),
                    net.methanium.veiled.game.history.role.HistoricalIdentity.from(session.player(deferred.source())), action.executionId()));
            }
            if (action.event() != null && action.ability().definition().resetPolicy() == UseResetPolicy.NEVER) action.ability().consume();
        }
    }

    public List<LockedNightAction> automaticActions(AbilityExecutor executor) {
        var actions = new ArrayList<LockedNightAction>();
        for (var player : session.playersBySeat()) for (var ability : player.abilities()) {
            if (ability.definition().trigger() != AbilityTrigger.EACH_NIGHT) continue;
            var event = new GameEvent.NightStep(session.round(), ability.definition().resolutionStep());
            if (!ability.definition().eventRule().matches(session, player, ability, event) || !executor.canTrigger(player, ability, event)) continue;
            actions.add(new LockedNightAction(player.id(), ability, new AbilityIntent(player.id(), ability.instanceId(), new AbilityTarget.NoTarget()),
                event, session.round(), session.round(), player.roleGeneration(), session.ledger().latestFactId(),
                ability.definition().effectiveTargetSpec(new TargetSpecContext(session, player, ability)), null,
                net.methanium.veiled.game.mechanics.death.life.LifeBoundary.capture(player)));
        }
        return List.copyOf(actions);
    }

    public List<LockedNightAction> takeDue() {
        for (var action : pending) if (action.resolveRound() <= session.round()
                && (action.resolveRound() != session.round() || !valid(action))) {
            session.ledger().actionResolution(session.factContext(), new net.methanium.veiled.game.history.action.ActionResolutionRecord(
                action.executionId(), action.actor(), action.ability().instanceId(), action.ability().definition().id(),
                action.selectedRound(), net.methanium.veiled.game.session.state.MatchPhase.NIGHT_SELECTION,
                net.methanium.veiled.game.history.action.ActionResolutionStatus.INVALIDATED, List.of()));
        }
        var due = pending.stream().filter(action -> action.resolveRound() == session.round()).filter(this::valid).toList();
        pending.removeIf(action -> action.resolveRound() <= session.round());
        return due;
    }

    public boolean valid(LockedNightAction action) {
        if (!session.selectedRoles().grantAvailable(action.ability(), action.selectedRound())) return false;
        var actor = session.player(action.actor());
        if (actor.roleGeneration() != action.ownerRoleGeneration()) return false;
        if (action.ability().definition().pendingDeathPolicy() != PendingActionDeathPolicy.CANCEL_ON_DEATH) return true;
        return action.ownerLife().sameLivingLife(actor);
    }

    public List<LockedNightAction> pending() { return List.copyOf(pending); }
    public record DeferredAction(long deferralFactId, net.methanium.veiled.game.history.role.HistoricalIdentity source,
            net.methanium.veiled.game.history.action.ActionExecutionId executionId) implements net.methanium.veiled.game.history.HistoryFact {}
    public void clear() { pending.clear(); }
}
