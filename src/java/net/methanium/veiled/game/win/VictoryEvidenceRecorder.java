package net.methanium.veiled.game.win;

import java.util.ArrayList;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.core.CoreMemoryKeys;
import net.methanium.veiled.game.core.CoreNextRoleParameters;
import net.methanium.veiled.game.history.*;

public final class VictoryEvidenceRecorder {
    private VictoryEvidenceRecorder() {}

    public static void record(GameSession session, WinDecision decision) {
        var facts = session.ledger().timeline();
        for (var claim : decision.decisiveClaims().stream().distinct().toList()) {
            UUID target = null; String namedRole = null; Long quantity = null;
            var support = new ArrayList<Long>();
            for (var effect : session.committedEffects().executionWins()) {
                if (!effect.ruleId().equals(claim.ruleId()) || !Objects.equals(effect.source().actor(), claim.owner())
                        || claim.ownerIdentity() != null && effect.source().roleGeneration() != claim.ownerIdentity().roleGeneration()) continue;
                for (var fact : facts) if (fact.value() instanceof ExecutionRecord execution && execution.died()
                        && execution.player().equals(effect.executionTarget())
                        && (effect.nominationId() == null || Objects.equals(effect.nominationId(), execution.nominationId()))) {
                    target = execution.player(); support.add(fact.id());
                }
            }
            var owner = claim.owner() == null ? null : session.findPlayer(claim.owner());
            if (owner != null && owner.role() != null) {
                switch (claim.ruleId()) {
                    case "hunter_trophies" -> quantity = (long) session.memory().getOrDefault(CoreMemoryKeys.HUNTER_TROPHIES, 0);
                    case "devourer_threshold" -> quantity = CoreNextRoleParameters.livingDevouredBy(session, owner);
                    case "turncoat_execution" -> target = owner.role().memory().get(CoreMemoryKeys.TURNCOAT_TARGET).orElse(null);
                    case "prosecutor_execution" -> target = owner.role().memory().get(CoreMemoryKeys.PROSECUTOR_TARGET).orElse(target);
                    case "demagogue_executions" -> {
                        var progress = owner.role().memory().getOrDefault(CoreMemoryKeys.DEMAGOGUE_PROGRESS,
                            net.methanium.veiled.game.core.DemagogueProgress.empty());
                        quantity = (long) progress.count();
                        for (var fact : facts) if (fact.value() instanceof ExecutionRecord execution && execution.died()
                                && progress.executedPlayers().contains(execution.player())) target = execution.player();
                    }
                    default -> { }
                }
            }
            if (claim.ruleId().equals("saint_executed") || claim.ruleId().equals("martyr_executed")
                    || claim.ruleId().equals("goblin_execution") || claim.ruleId().equals("good_twin_executed")) target = claim.owner();
            if (claim.ruleId().equals("mastermind_execution")) {
                for (var fact : facts) if (fact.value() instanceof ExecutionRecord execution && execution.died()
                        && execution.round() == session.round()) { target = execution.player(); support.add(fact.id()); }
            }
            // A revived player can have several executions. Only the qualifying
            // committed episode, or the latest terminal execution, supplies evidence.
            RecordedFact<?> terminalExecution = null;
            for (var fact : facts) {
                if (fact.value() instanceof ExecutionRecord execution && execution.died() && Objects.equals(execution.player(), target)
                        && (support.isEmpty() || support.contains(fact.id()))) terminalExecution = fact;
                if (fact.value() instanceof RegistrationCheckRecord check && Objects.equals(check.actor(), claim.owner())
                        && (claim.ruleId().equals("heretic_execution") || claim.ruleId().equals("klutz_chose_evil"))
                        && (check.abilityId().equals("heretic_name_role") || check.abilityId().equals("klutz_choice"))
                        && (target == null || check.subject().equals(target))) {
                    target = check.subject(); namedRole = check.resolution().registeredIdentity().roleId(); support.add(fact.id());
                }
            }
            if (terminalExecution != null) {
                support.add(terminalExecution.id());
                if (claim.ruleId().equals("martyr_executed")) quantity = (long) ((ExecutionRecord) terminalExecution.value()).round();
            }
            session.ledger().causalFact(session.factContext(), new VictoryClaimEvidence(claim.ruleId(), claim.owner(),
                claim.ownerIdentity() == null ? -1 : claim.ownerIdentity().roleGeneration(),
                target, namedRole, quantity, support.stream().distinct().toList()));
        }
    }
}
