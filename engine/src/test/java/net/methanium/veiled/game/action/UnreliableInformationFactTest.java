package net.methanium.veiled.game.action;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.methanium.veiled.game.content.core.roles.state.SelectedRoleState;
import net.methanium.veiled.game.fixtures.RoleAbilityTestSupport;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.history.HistoryFact;
import net.methanium.veiled.game.history.action.ActionResolutionRecord;
import net.methanium.veiled.game.history.action.ActionResolutionStatus;
import net.methanium.veiled.game.history.information.ObservationGeneratedRecord;
import net.methanium.veiled.game.history.semantics.PassiveEvidenceFact;
import net.methanium.veiled.game.history.semantics.RuleCommitmentFact;
import net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.knowledge.information.domain.InformationDomains;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInputSpec;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.meeting.voting.state.FirstYesVoteRule;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.session.state.GameSession;
import org.junit.jupiter.api.Test;

class UnreliableInformationFactTest {
    private record RawFact() implements HistoryFact {}
    private record Evidence(String value) implements PassiveEvidenceFact {}
    private record ConflictingFact() implements PassiveEvidenceFact, RuleCommitmentFact {}

    private final GameSession session = TestSessionFactory.createLegacyConfiguredRoles("imp", "monk", "saint");
    private final GamePlayer actor = session.players().getFirst();

    @Test
    void activeFactIsRejectedBeforeLedgerApplication() {
        assertRejected(new FirstYesVoteRule(actor.id(), actor.id(), "test", "test_reading", 0, 0));
    }

    @Test
    void rawFactIsRejectedBeforeLedgerApplication() {
        assertRejected(new RawFact());
    }

    private void assertRejected(HistoryFact fact) {
        var ability = addReading(fact);
        var intent = readingIntent(ability);
        long before = session.ledger().latestFactId();

        assertThrows(IllegalStateException.class, () -> new AbilityExecutor(session).execute(intent, null));
        assertEquals(before, session.ledger().latestFactId());
        assertEquals(1, ability.usesRemaining());
    }

    @Test
    void evidenceKeepsItsOrderAndLinksToTheAppliedObservation() {
        var first = new Evidence("first");
        var second = new Evidence("second");
        var intent = readingIntent(addReading(first, second));
        long before = session.ledger().latestFactId();

        var resolved = new AbilityExecutor(session).execute(intent, null);
        assertTrue(resolved.successful());
        assertEquals(List.of(first, second), resolved.effects().causalFacts());
        session.effects().apply(List.of(resolved), DeathCause.ABILITY);

        var facts = session.ledger().timeline().stream().filter(fact -> fact.id() > before).toList();
        var evidence = facts.stream().filter(fact -> fact.value() instanceof Evidence).toList();
        assertEquals(List.of(first, second), evidence.stream().map(fact -> fact.value()).toList());
        var observation = facts.stream().filter(fact -> fact.value() instanceof ObservationGeneratedRecord)
            .findFirst().orElseThrow();
        var applied = facts.stream().map(fact -> fact.value()).filter(ActionResolutionRecord.class::isInstance)
            .map(ActionResolutionRecord.class::cast).findFirst().orElseThrow();
        assertEquals(resolved.executionId(), applied.executionId());
        assertEquals(ActionResolutionStatus.APPLIED, applied.status());
        var expectedIds = List.of(evidence.getFirst().id(), evidence.getLast().id(), observation.id());
        assertEquals(expectedIds, applied.committedEffectFactIds().stream().filter(expectedIds::contains).toList());
    }

    @Test
    void contradictorySemanticMarkersAreRejectedAtEmission() {
        var effects = new ResolutionAccumulator();
        assertThrows(IllegalArgumentException.class, () -> effects.causalFact(new ConflictingFact()));
        assertTrue(effects.causalFacts().isEmpty());
    }

    @Test
    void rejectedReadingsLeaveTheRedirectAvailable() {
        var target = session.players().get(1).id();
        var substitute = session.players().getLast().id();
        session.ledger().causalFact(session.factContext(),
            new SelectedRoleState.Redirect(actor.id(), target, substitute, session.round()));
        var executor = new AbilityExecutor(session);
        var active = readingIntent(addReading(new FirstYesVoteRule(actor.id(), target, "test", "test_reading", 0, 0)));
        var conflicting = readingIntent(addReading(new ConflictingFact()));

        assertThrows(IllegalStateException.class, () -> executor.execute(active, null));
        assertThrows(IllegalArgumentException.class, () -> executor.execute(conflicting, null));

        var accepted = executor.execute(readingIntent(addReading()), null);
        assertTrue(accepted.successful());
        assertEquals(new AbilityTarget.PlayerTarget(substitute), accepted.intent().target());
    }

    private AbilityIntent readingIntent(AbilityInstance ability) {
        return new AbilityIntent(actor.id(), ability.instanceId(),
            new AbilityTarget.PlayerTarget(session.players().get(1).id()));
    }

    private AbilityInstance addReading(HistoryFact... facts) {
        var base = RoleAbilityTestSupport.postLethalEvent("test_reading", AbilityTrigger.ACTIVE_NIGHT,
            (context, intent, effects) -> {
                for (var fact : facts) effects.causalFact(fact);
                var answer = InformationValue.yesNo(true);
                effects.observe(ObservationRequest.modifiable(intent.actorId(), InformationSubject.none(),
                    ObservationType.BOOLEAN_RESULT, answer, InformationRecipientPolicy.ALIVE_ONLY,
                    InformationDomains.values(List.of(answer))));
                return true;
            });
        var input = new AbilityInputSpec(base.actionWindow(), TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            null, base.choiceRequirement(), base.promptTimeoutPolicy(), base.automaticPassPolicy());
        var ability = new AbilityInstance(new AbilityDefinition(base.id(), base.nameTranslationKey(),
            base.descriptionTranslationKey(), base.trigger(), input, base.lifecycle(), base.effect(),
            base.availabilityRule(), base.triggerInteraction(), base.promptVisibility(), base.actionVisibility(),
            base.eventRule(), DysfunctionPolicy.UNRELIABLE_INFORMATION));
        PlayerTestAccess.addAbility(actor, ability);
        return ability;
    }
}
