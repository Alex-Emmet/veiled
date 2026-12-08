package net.methanium.veiled.game.action;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.methanium.veiled.game.content.ContentRuleContributions;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.definition.RoleModifierBinding;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.history.HistoryFact;
import net.methanium.veiled.game.history.life.LethalReplacementRecord;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy;
import net.methanium.veiled.game.mechanics.action.effect.role.RoleTransformEffect;
import net.methanium.veiled.game.mechanics.action.eligibility.ActionCommitmentScope;
import net.methanium.veiled.game.mechanics.action.mutation.ActionMutationPolicy;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.death.model.DeathRequest;
import net.methanium.veiled.game.mechanics.death.rules.DeathSettlementContribution;
import net.methanium.veiled.game.mechanics.death.rules.LethalReplacement;
import net.methanium.veiled.game.mechanics.death.rules.LethalReplacementRule;
import net.methanium.veiled.game.mechanics.death.rules.ReplacementDeathEvidence;
import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.session.state.GameSession;
import org.junit.jupiter.api.Test;

class DeathSettlementContributionTest {
    @Test
    void contributedReplacementKeepsTheCommittedAttackReplacementAndDeathLinks() {
        var core = TestSessionFactory.initializeCoreContent();
        var rules = new ContentRuleContributions(Map.of(), List.of(), session -> ActionCommitmentScope.NONE,
            ActionMutationPolicy.NONE, Map.of(), Map.of(), Map.of(), List.of(new DeathSettlementContribution() {
                @Override public Optional<DeathEvidence> evidence(GameSession session, CommittedDeath death) {
                    return Optional.of(new DeathEvidence(death.factId()));
                }
            }));
        var session = TestSessionFactory.createConfiguredRoles(TestSessionFactory.fastConfig().build(),
            TestSessionFactory.withRuleContributions(core, rules), "imp", "monk", "soldier");
        var actor = session.players().getFirst();
        var victim = session.players().get(1);
        var attack = new LethalAttempt(actor.id(), victim.id(), "test_attack", AttackKind.SPECIAL, LethalPolicy.NORMAL);
        var firstReplacement = new LethalReplacementRecord(session.round(), actor.id(), actor.role().definition().id(),
            attack.abilityId(), victim.id(), "test_replacement");
        var secondReplacement = new LethalReplacementRecord(session.round(), actor.id(), actor.role().definition().id(),
            attack.abilityId(), victim.id(), "another_replacement");
        var transform = new RoleTransformEffect(actor.id(), victim.id(), "soldier");
        var first = replacementRule(attack, firstReplacement, List.of(transform));
        var second = replacementRule(attack, secondReplacement, List.of());
        PlayerTestAccess.setRole(actor, new RoleInstance(actor.role().definition().withLethalReplacements(
            List.of(RoleModifierBinding.aliveOnly("first_replacement", first), RoleModifierBinding.aliveOnly("second_replacement", second)))));

        var request = new DeathRequest(victim.id(), DeathCause.ABILITY, List.of(), false, List.of(attack));
        session.deaths().beginFinalLethal(List.of(request), new ArrayList<>(), null, ignored -> {}).finishBlocking();

        assertFalse(victim.alive());
        var evidence = session.ledger().factValues(ReplacementEvidence.class);
        var death = session.ledger().factValues(DeathEvidence.class).getFirst();
        assertEquals(List.of(firstReplacement, secondReplacement), evidence.stream()
            .map(receipt -> session.ledger().fact(receipt.replacementId()).orElseThrow().value()).toList());
        for (var receipt : evidence) {
            assertEquals(attack, session.ledger().fact(receipt.attackId()).orElseThrow().value());
            assertEquals(session.ledger().deaths().getFirst(), session.ledger().fact(receipt.deathId()).orElseThrow().value());
            assertEquals(death.deathId(), receipt.deathId());
        }
    }

    private static LethalReplacementRule replacementRule(LethalAttempt attack, LethalReplacementRecord replacement,
            List<RoleTransformEffect> transformations) {
        return (context, request) -> {
            var evidence = new ReplacementDeathEvidence(attack.target(), attack, replacement,
                (session, attackId, replacementId) -> {
                    assertEquals("soldier", session.player(attack.target()).role().definition().id());
                    return death -> Optional.of(new ReplacementEvidence(attackId, replacementId, death.factId()));
                });
            return new LethalReplacement(request, transformations, List.of(), List.of(), List.of(replacement), List.of(), evidence);
        };
    }

    private record DeathEvidence(long deathId) implements HistoryFact {}
    private record ReplacementEvidence(long attackId, long replacementId, long deathId) implements HistoryFact {}
}
