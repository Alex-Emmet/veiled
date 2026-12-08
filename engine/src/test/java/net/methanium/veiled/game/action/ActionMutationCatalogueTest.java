package net.methanium.veiled.game.action;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.ContentRuleContributions;
import net.methanium.veiled.game.content.RoleLifecycleContributions;
import net.methanium.veiled.game.content.contract.LethalProductionContract;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityNature;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.action.ActionMutationCatalogue;
import net.methanium.veiled.game.mechanics.action.effect.role.PairedRoleTransformEffect;
import net.methanium.veiled.game.mechanics.action.eligibility.ActionCommitmentScope;
import net.methanium.veiled.game.mechanics.action.mutation.ActionMutationPolicy;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import org.junit.jupiter.api.Test;

class ActionMutationCatalogueTest {
    @Test
    void replacementRequiresCurrentOwnedMechanicalCapability() {
        for (var ownership : Ownership.values()) {
            var session = ExpandedRoleTestSupport.session("potential_man_burdener", "monk", "imp", "snake_charmer");
            var actor = session.players().get(1);
            var original = ExpandedRoleTestSupport.ability(actor, "monk_protect");
            SessionTestAccess.beginLaterNight(session, 0);
            if (ownership != Ownership.ABSENT) {
                int generation = actor.roleGeneration() - (ownership == Ownership.STALE ? 1 : 0);
                var capability = new AbilityInstance(UUID.randomUUID(), session.content().ability("snake_charmer_choose"), generation);
                if (ownership == Ownership.APPARENT) capability.setNature(AbilityNature.APPARENT);
                PlayerTestAccess.addAbility(actor, capability);
            }
            var ownedBefore = List.copyOf(actor.abilities());

            var candidates = ActionMutationCatalogue.candidates(session, actor, original, session.round(), false);

            assertEquals(ownership == Ownership.CURRENT, candidates.stream()
                .anyMatch(candidate -> candidate.ability().definition().id().equals("snake_charmer_choose")), ownership.name());
            assertEquals(ownedBefore, actor.abilities());
        }
    }

    @Test
    void pairedTransformationRejectsAnActorWithoutOwnedCapability() {
        var session = ExpandedRoleTestSupport.session("monk", "imp", "soldier");
        var actor = session.players().getFirst();
        var target = session.players().get(1);
        var effect = new PairedRoleTransformEffect(actor.id(), actor.id(), "monk", "imp", target.id(), "imp",
            "lunatic", "snake_charmer", actor.roleGeneration(), target.roleGeneration());
        var events = new ArrayList<GameEvent>();

        session.roleTransitions().snakeCharm(effect, events);

        assertEquals("monk", actor.role().definition().id());
        assertEquals("imp", target.role().definition().id());
        assertTrue(events.isEmpty());
    }

    @Test
    void syntheticEligibilityRuleBlocksTheNamedCapability() {
        var core = TestSessionFactory.initializeCoreContent();
        var contributions = new ContentRuleContributions(Map.of(),
            List.of((session, actor, ability) -> ability.definition().id().equals("empath_info")),
            session -> ActionCommitmentScope.NONE, ActionMutationPolicy.NONE, Map.of(), Map.of(), Map.of(), List.of());
        var content = TestSessionFactory.withRuleContributions(core, contributions);
        var session = TestSessionFactory.createConfiguredRoles(TestSessionFactory.fastConfig().build(), content, "empath", "soldier", "imp");
        var actor = session.players().getFirst();
        var ability = session.newAbilityInstance(actor, content.ability("empath_info"));
        var event = new GameEvent.NightStep(session.round(), ability.definition().resolutionStep());

        assertFalse(new AbilityExecutor(session).canTrigger(actor, ability, event));
    }

    @Test
    void contributedRewriteCannotReplaceAnAdmittedTargetWithAnInvalidTarget() {
        var completion = new AtomicReference<Boolean>();
        var scope = new ActionCommitmentScope() {
            @Override public ActionCommitmentScope terminalCopy() { throw new AssertionError("Expected gameplay evaluation"); }
            @Override public boolean suppress(GamePlayer actor, AbilityInstance ability) { return false; }
            @Override public PreparedRewrite prepareRewrite(AbilityIntent intent, AbilityInstance ability, int round, TargetSpec spec) {
                return new PreparedRewrite() {
                    @Override public AbilityTarget target() { return new AbilityTarget.PlayerTarget(intent.actorId()); }
                    @Override public void finish(boolean successful, ResolutionAccumulator output) { completion.set(successful); }
                };
            }
        };
        var rules = new ContentRuleContributions(Map.of(), List.of(), session -> scope, ActionMutationPolicy.NONE,
            Map.of(), Map.of(), Map.of(), List.of());
        var content = TestSessionFactory.withRuleContributions(TestSessionFactory.initializeCoreContent(), rules);
        var session = TestSessionFactory.createConfiguredRoles(TestSessionFactory.fastConfig().build(), content, "monk", "soldier", "imp");
        SessionTestAccess.beginLaterNight(session, 0);
        var actor = session.players().getFirst();
        var ability = session.newAbilityInstance(actor, content.ability("monk_protect"));
        PlayerTestAccess.addAbility(actor, ability);
        var target = session.players().get(1).id();
        var original = new AbilityIntent(actor.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(target));

        var resolution = new AbilityExecutor(session).execute(original, null);

        assertEquals(Boolean.FALSE, completion.get());
        assertEquals(original, resolution.intent());
        assertTrue(resolution.successful());
        assertEquals(target, resolution.effects().protections().getFirst().target());
    }

    @Test
    void catalogueRejectsAnUnknownReplacementAdmissionAbility() {
        var contributions = new ContentRuleContributions(Map.of(), List.of(),
            session -> ActionCommitmentScope.NONE, ActionMutationPolicy.NONE,
            Map.of("unknown", (session, actor, replacement) -> true), Map.of(), Map.of(), List.of());
        var error = assertThrows(IllegalArgumentException.class, () -> new ContentCatalog(
            Map.of(), Map.of(), Map.of(), List.of(), Map.of(), Map.of(), Map.of(), RoleLifecycleContributions.NONE,
            LethalProductionContract.LEGACY_PERMISSIVE, contributions));
        assertEquals("Unknown replacement admission ability unknown", error.getMessage());
    }

    private enum Ownership { ABSENT, APPARENT, STALE, CURRENT }
}
