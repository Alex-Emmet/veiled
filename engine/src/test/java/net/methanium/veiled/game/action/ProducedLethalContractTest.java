package net.methanium.veiled.game.action;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.contract.LethalProductionContract;
import net.methanium.veiled.game.fixtures.RoleAbilityTestSupport;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.history.HistoryFact;
import net.methanium.veiled.game.history.action.AbilityDecisionRecord;
import net.methanium.veiled.game.history.semantics.RuleCommitmentFact;
import net.methanium.veiled.game.knowledge.information.publicmodel.LethalDeclaration;
import net.methanium.veiled.game.knowledge.information.publicmodel.LethalDeclaration.Production;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityEffect;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.action.effect.life.ExecutionEffect;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy;
import net.methanium.veiled.game.mechanics.action.effect.life.ScheduledLethalCommitment;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.participant.admin.TeamPolicy;
import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

class ProducedLethalContractTest {
    private static final String ABILITY = "test_production";
    private final ContentCatalog core = TestSessionFactory.initializeCoreContent();

    private record RawFact() implements HistoryFact {}
    private record ScheduledFact() implements RuleCommitmentFact {
        @Override public Set<Production> lethalProductions() { return Set.of(Production.SCHEDULED); }
    }

    @TestFactory
    Stream<DynamicTest> declaredProductionsSucceedAndUndeclaredProductionsFailWithOrWithoutCoroner() {
        return Stream.of(Output.DIRECT, Output.SCHEDULED, Output.TYPED_SCHEDULED, Output.EXECUTION)
            .map(output -> DynamicTest.dynamicTest(output.name(), () -> assertProductionContract(output)));
    }

    private void assertProductionContract(Output output) {
        var definition = definition(output, true);
        for (boolean coroner : new boolean[] {false, true}) {
            var declared = declared(definition, Map.of(ABILITY, new LethalDeclaration(output.production, null, "Test")),
                coroner);
            assertEquals(coroner, declared.abilities().containsKey("coroner_info"));
            assertTrue(run(session(declared), definition).successful());

            var match = session(declared(definition, Map.of(), coroner));
            long before = match.ledger().latestFactId();
            var failure = assertThrows(IllegalStateException.class, () -> run(match, definition));
            assertEquals("Undeclared " + output.diagnostic + " effect: " + ABILITY, failure.getMessage());
            assertEquals(before, match.ledger().latestFactId());
        }
    }

    @Test
    void customConvenienceCatalogueIsPermissiveEvenWithCoroner() {
        var definition = definition(Output.DIRECT, true);
        var content = new ContentCatalog(core.roles(), abilities(definition, true), core.presets());
        assertEquals(LethalProductionContract.LEGACY_PERMISSIVE, content.lethalProductionContract());
        assertTrue(run(session(content), definition).successful());
    }

    @Test
    void acquiredCapabilityUsesTheCanonicalDefinitionAndItsDeclaration() {
        assertEquals(LethalProductionContract.DECLARED_PRODUCTIONS, core.lethalProductionContract());
        var definition = definition(Output.DIRECT, true);
        var session = session(declared(definition, Map.of(ABILITY, new LethalDeclaration(Production.DIRECT, null, "Test")), false));
        var executor = new AbilityExecutor(session);
        var actor = session.players().getFirst().id();
        var target = new AbilityTarget.NoTarget();
        var result = executor.executeAcquired(actor, new AbilityInstance(definition), target, null);
        assertTrue(result.successful());
        assertSame(definition, result.ability().definition());
        assertEquals(1, result.effects().lethalAttempts().size());

        var clone = new AbilityInstance(definition(Output.DIRECT, true));
        var failure = assertThrows(IllegalStateException.class, () -> executor.executeAcquired(actor, clone, target, null));
        assertEquals("Unregistered effect definition: " + ABILITY, failure.getMessage());
    }

    @Test
    void rawFactsFailStrictValidationWhileFailedProducersDiscontinueBeforeIt() {
        var succeeded = definition(Output.RAW, true);
        var failure = assertThrows(IllegalStateException.class,
            () -> run(session(declared(succeeded, Map.of(), false)), succeeded));
        assertEquals("Unclassified fact emission: " + ABILITY, failure.getMessage());

        var failed = definition(Output.RAW, false);
        assertFalse(run(session(declared(failed, Map.of(), false)), failed).successful());
    }

    @Test
    void acquisitionPreparationValidatesBeforeForwardingFacts() {
        var definition = RoleAbilityTestSupport.postLethalEvent("noble_info", AbilityTrigger.START_OF_GAME,
            (context, intent, effects) -> {
                effects.causalFact(new ScheduledFact());
                return true;
            });
        var match = session(declared(definition, Map.of(), false));
        var actor = match.players().getFirst();
        long before = match.ledger().latestFactId();

        var failure = assertThrows(IllegalStateException.class, () -> match.roleAcquisitions().prepare(
            actor.id(), match.content().role("noble"), TeamPolicy.ROLE_DEFAULT));
        assertEquals("Undeclared scheduled lethal effect: noble_info", failure.getMessage());
        assertEquals(before, match.ledger().latestFactId());
        assertEquals("imp", actor.role().definition().id());
    }

    @Test
    void potentialManValidatesTheBorrowedReadingBeforeCopyingIt() {
        var base = core.ability("dreamer_info");
        var dreamer = new AbilityDefinition(base.id(), base.nameTranslationKey(), base.descriptionTranslationKey(),
            base.trigger(), base.input(), base.lifecycle(), (context, intent, effects) -> {
                effects.causalFact(new ScheduledFact());
                return true;
            }, base.availabilityRule(), base.triggerInteraction(), base.promptVisibility(), base.actionVisibility(),
            base.eventRule(), base.dysfunctionPolicy(), base.concepts());
        var config = TestSessionFactory.fastConfig();
        config.setRoleRule("potentialActualActionDenominator", "1");
        var session = TestSessionFactory.createConfiguredRoles(config.build(), declared(dreamer, Map.of(), true),
            "potential_man_villager", "dreamer", "imp");
        SessionTestAccess.advanceRound(session);
        var observer = session.players().getFirst().id();
        session.ledger().abilityDecision(session.factContext(), new AbilityDecisionRecord(session.players().get(1).id(),
            UUID.randomUUID(), dreamer.id(), AbilityDecisionRecord.DecisionKind.SELECTED, new AbilityTarget.PlayerTarget(observer)));

        var failure = assertThrows(IllegalStateException.class, () -> run(session, core.ability("potential_man_info")));
        assertEquals("Undeclared scheduled lethal effect: dreamer_info", failure.getMessage());
    }

    private ContentCatalog declared(AbilityDefinition definition, Map<String, LethalDeclaration> declarations, boolean coroner) {
        var roles = new LinkedHashMap<>(core.roles());
        if (!coroner) roles.remove("coroner");
        return new ContentCatalog(roles, abilities(definition, coroner), core.presets(), core.winBlockers(),
            core.winEvidence(), declarations, core.acquisitionPolicies(), core.lifecycle(), LethalProductionContract.DECLARED_PRODUCTIONS);
    }

    private Map<String, AbilityDefinition> abilities(AbilityDefinition definition, boolean coroner) {
        var abilities = new LinkedHashMap<>(core.abilities());
        abilities.put(definition.id(), definition);
        if (!coroner) abilities.remove("coroner_info");
        return abilities;
    }

    private static GameSession session(ContentCatalog catalogue) {
        return TestSessionFactory.createConfiguredRoles(TestSessionFactory.fastConfig().build(), catalogue, "imp", "monk", "saint");
    }

    private static AbilityResolution run(GameSession session, AbilityDefinition definition) {
        var actor = session.players().getFirst();
        var ability = new AbilityInstance(definition);
        PlayerTestAccess.addAbility(actor, ability);
        var intent = new AbilityIntent(actor.id(), ability.instanceId(), new AbilityTarget.NoTarget());
        return new AbilityExecutor(session).execute(intent, null);
    }

    private static AbilityDefinition definition(Output output, boolean success) {
        AbilityEffect effect = (context, intent, effects) -> {
            var target = context.session().players().getLast().id();
            switch (output) {
                case DIRECT -> effects.lethal(new LethalAttempt(intent.actorId(), target, ABILITY,
                    AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                case SCHEDULED -> effects.scheduleLethal(new ScheduledLethalCommitment(target, 1,
                    ResolutionStep.PROTECTION_AND_LETHAL, AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                case TYPED_SCHEDULED -> effects.causalFact(new ScheduledFact());
                case EXECUTION -> effects.execution(new ExecutionEffect(intent.actorId(), target, false));
                case RAW -> effects.causalFact(new RawFact());
            }
            return success;
        };
        return RoleAbilityTestSupport.postLethalEvent(ABILITY, AbilityTrigger.ACTIVE_NIGHT, effect);
    }

    private enum Output {
        DIRECT(Production.DIRECT, "direct lethal"),
        SCHEDULED(Production.SCHEDULED, "scheduled lethal"),
        TYPED_SCHEDULED(Production.SCHEDULED, "scheduled lethal"),
        EXECUTION(Production.EXECUTION, "execution"),
        RAW(null, null);

        private final Production production;
        private final String diagnostic;

        Output(Production production, String diagnostic) {
            this.production = production;
            this.diagnostic = diagnostic;
        }
    }
}
