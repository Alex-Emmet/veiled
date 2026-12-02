package net.methanium.veiled.game.participant.admin;

import net.methanium.veiled.game.session.state.*;

import java.util.HashMap;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.history.action.AbilityDecisionRecord.DecisionKind;
import net.methanium.veiled.game.history.action.AdminDecisionAccepted;

public final class AdminDecisionProvenance {
    private final GameSession session;
    private final Map<AdminDecisionRef, Long> active = new HashMap<>();
    public AdminDecisionProvenance(GameSession session) { this.session = session; }

    public long accepted(AdminActor actor, AdminDecisionRef reference, AbilityTarget target, boolean passed) {
        var fact = session.ledger().recordFact(session.factContext(), new AdminDecisionAccepted(actor, reference,
            passed ? DecisionKind.PASSED : DecisionKind.SELECTED, target));
        active.put(reference, fact.id());
        return fact.id();
    }
    public OptionalLong factId(AdminDecisionRef reference) {
        Long value = active.get(reference);
        return value == null ? OptionalLong.empty() : OptionalLong.of(value);
    }
    public void playerEdited(UUID owner, UUID id) {
        active.keySet().removeIf(ref -> ref.owner().equals(owner) && inputId(ref).equals(id));
    }
    public void beginNight() { active.keySet().removeIf(AdminDecisionRef.Night.class::isInstance); }
    public void execution(UUID owner, UUID input, net.methanium.veiled.game.history.action.ActionExecutionId execution) {
        active.entrySet().stream().filter(entry -> entry.getKey().owner().equals(owner)
                && inputId(entry.getKey()).equals(input)).findFirst().ifPresent(entry -> session.ledger().causalFact(
                    session.factContext(), new net.methanium.veiled.game.history.action.AdminDecisionExecution(execution, entry.getValue())));
    }
    private static UUID inputId(AdminDecisionRef reference) {
        return switch (reference) {
            case AdminDecisionRef.Night input -> input.instanceId();
            case AdminDecisionRef.Prompt input -> input.promptId();
            case AdminDecisionRef.Deferred input -> input.choiceId();
        };
    }
}
