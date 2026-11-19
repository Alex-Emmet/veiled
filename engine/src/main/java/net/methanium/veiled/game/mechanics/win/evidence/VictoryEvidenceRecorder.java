package net.methanium.veiled.game.mechanics.win.evidence;

import net.methanium.veiled.game.mechanics.win.model.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.history.life.ExecutionRecord;
import net.methanium.veiled.game.history.outcome.VictoryClaimEvidence;

import java.util.ArrayList;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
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
            var provider = session.content().winEvidence().get(claim.ruleId());
            if (provider != null) {
                var contribution = provider.evidence(new WinEvidenceProvider.Context(session, claim, facts,
                    new WinEvidenceProvider.Contribution(target, namedRole, quantity, support)));
                target = contribution.target(); namedRole = contribution.namedRole(); quantity = contribution.quantity();
                support.clear(); support.addAll(contribution.supportingFacts());
            }
            if (provider == null && target != null) {
                RecordedFact<?> terminal = null;
                for (var fact : facts) if (fact.value() instanceof ExecutionRecord execution && execution.died()
                        && Objects.equals(execution.player(), target) && (support.isEmpty() || support.contains(fact.id()))) terminal = fact;
                if (terminal != null) support.add(terminal.id());
            }
            session.ledger().causalFact(session.factContext(), new VictoryClaimEvidence(claim.ruleId(), claim.owner(),
                claim.ownerIdentity() == null ? -1 : claim.ownerIdentity().roleGeneration(),
                target, namedRole, quantity, support.stream().distinct().toList()));
        }
    }
}
