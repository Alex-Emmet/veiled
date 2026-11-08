package net.methanium.veiled.game.action;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ability.*;
import net.methanium.veiled.game.event.GameEvent;

public final class NightDeferralService {
    private final GameSession session;
    private final List<LockedNightAction> pending = new ArrayList<>();
    private boolean selectionsStarted;
    public record NightDeferred(int round, UUID source) {}

    public NightDeferralService(GameSession session) { this.session = session; }
    public void beginNight() { selectionsStarted = false; }
    public boolean receivingDeferredNight() {
        return wasDeferred(session.round() - 1) || pending.stream().anyMatch(action -> action.resolveRound() == session.round());
    }
    public boolean wasDeferred(int round) {
        return session.ledger().timeline().stream().anyMatch(fact -> fact.value() instanceof NightDeferred deferred && deferred.round() == round);
    }
    public boolean active() { return wasDeferred(session.round()); }

    public boolean declarationPending() {
        return session.playersBySeat().stream().filter(player -> player.alive()).anyMatch(player -> player.abilities().stream()
            .filter(ability -> ability.definition().id().equals("ice_witch_defer"))
            .anyMatch(ability -> session.actions().nightDecisionState(player, ability) == NightDecisionState.UNRESOLVED));
    }

    public boolean permitsSelection(AbilityInstance ability) {
        if (ability.definition().id().equals("ice_witch_defer")) return !selectionsStarted;
        return !declarationPending();
    }

    public void selected(AbilityInstance ability) {
        if (!ability.definition().id().equals("ice_witch_defer")) selectionsStarted = true;
    }
    public void ordinarySelection() {
        if (declarationPending()) throw new net.methanium.veiled.server.GameRuleException("ICE_WITCH_DECLARATION_PENDING");
        selectionsStarted = true;
    }

    public void hold(List<LockedNightAction> selected, AbilityExecutor executor) {
        var actions = new ArrayList<>(selected);
        actions.addAll(automaticActions(executor));
        for (var action : actions) {
            var locked = action.ability().lockedCopy();
            if (locked.definition().id().equals("hydra_resolve"))
                session.collectiveNightActions().lockedHydra().ifPresent(decision ->
                    locked.memory().set(net.methanium.veiled.game.core.CoreMemoryKeys.HYDRA_LOCKED_DECISION, decision));
            pending.add(new LockedNightAction(action.actor(), locked, action.intent(), action.event(), action.selectedRound(),
                session.round() + 1, action.ownerRoleGeneration(), action.selectionSequence(), action.selectionSpec()));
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
                ability.definition().effectiveTargetSpec(new TargetSpecContext(session, player, ability))));
        }
        return List.copyOf(actions);
    }

    public List<LockedNightAction> takeDue() {
        var due = pending.stream().filter(action -> action.resolveRound() == session.round()).filter(this::valid).toList();
        pending.removeIf(action -> action.resolveRound() <= session.round());
        return due;
    }

    public boolean valid(LockedNightAction action) {
        if (!session.selectedRoles().grantAvailable(action.ability())) return false;
        var actor = session.player(action.actor());
        if (actor.roleGeneration() != action.ownerRoleGeneration()) return false;
        if (action.ability().definition().pendingDeathPolicy() != PendingActionDeathPolicy.CANCEL_ON_DEATH) return true;
        return actor.alive() && session.ledger().timeline().stream().noneMatch(fact -> fact.id() > action.selectionSequence()
            && fact.value() instanceof net.methanium.veiled.game.death.DeathRecord death && death.victim().equals(actor.id()));
    }

    public List<LockedNightAction> pending() { return List.copyOf(pending); }
    public void clear() { pending.clear(); selectionsStarted = false; }
}
