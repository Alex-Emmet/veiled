package net.methanium.veiled.game;

import static net.methanium.veiled.game.ExpandedRoleTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.ability.*;
import net.methanium.veiled.game.action.*;
import net.methanium.veiled.game.core.CoreMemoryKeys;
import net.methanium.veiled.game.core.CoreStatuses;
import net.methanium.veiled.game.history.AbilityDecisionRecord;
import net.methanium.veiled.game.history.RegistrationCheckRecord;
import net.methanium.veiled.game.information.registration.RegistrationIdentity;
import net.methanium.veiled.game.role.*;
import net.methanium.veiled.game.status.StatusExpiry;

class ExorcistProfessorTest {
    @Test
    void freshExorcistInstanceDoesNotInheritPreviousTarget() {
        var session = session("exorcist", "imp", "monk", "chef", "poisoner");
        session.advanceRound();
        var actor = session.players().getFirst();
        var old = ability(actor, "exorcist_choose");
        session.ledger().abilityDecision(session.factContext(), new AbilityDecisionRecord(actor.id(), old.instanceId(),
            "exorcist_choose", AbilityDecisionRecord.DecisionKind.SELECTED, target(session, 1)));
        session.roles().transform(actor.id(), RoleRegistry.get("monk"));
        session.roles().transform(actor.id(), RoleRegistry.get("exorcist"));
        session.advanceRound();
        var fresh = ability(actor, "exorcist_choose");
        assertNotEquals(old.instanceId(), fresh.instanceId());
        var spec = fresh.definition().effectiveTargetSpec(new TargetSpecContext(session, actor, fresh));
        assertTrue(spec.exclusions().isEmpty());
        assertTrue(AbilityTargetValidator.valid(session, actor, fresh, spec, target(session, 1)));
    }

    @Test
    void professorRevivesMonkWithUsesFrozenAcrossNightReset() {
        var session = session("professor", "monk", "imp", "chef", "poisoner");
        session.beginLaterNightForTesting(0);
        var monk = session.players().get(1);
        var protect = ability(monk, "monk_protect");
        protect.consume();
        session.deaths().resolve(monk.id(), DeathCause.NIGHT_KILL);
        var role = monk.role();
        session.beginLaterNightForTesting(0);
        session.resetAbilityUses(UseResetPolicy.EACH_NIGHT);
        assertFalse(protect.hasUses());
        session.effects().apply(List.of(resolve(session, 0, "professor_revive", target(session, 1))), DeathCause.NIGHT_KILL);
        assertTrue(monk.alive());
        assertSame(role, monk.role());
        assertSame(protect, ability(monk, "monk_protect"));
        assertFalse(protect.hasUses());
        session.resetAbilityUses(UseResetPolicy.EACH_NIGHT);
        assertTrue(protect.hasUses());
    }

    @Test
    void exorcistPreviousChoiceComesFromLedgerEvenWhenDysfunctional() {
        var session = session("exorcist", "imp", "monk", "chef", "poisoner");
        session.advanceRound();
        var actor = session.players().getFirst();
        var ability = ability(actor, "exorcist_choose");
        ability.setExecutionMode(AbilityExecutionMode.DUD);
        TestSessionFactory.applyStatus(session, new StatusApplication(actor.id(), actor.id(), CoreStatuses.POISONED, 1));
        session.ledger().abilityDecision(session.factContext(), new AbilityDecisionRecord(actor.id(), ability.instanceId(),
            "exorcist_choose", AbilityDecisionRecord.DecisionKind.SELECTED, target(session, 1)));
        assertTrue(resolve(session, 0, "exorcist_choose", target(session, 1)).effects().suppressions().isEmpty());
        session.advanceRound();
        var spec = ability.definition().effectiveTargetSpec(new TargetSpecContext(session, actor, ability));
        assertEquals("tooltip.veiled.target.exorcist_previous", spec.exclusions().getFirst().reasonTranslationKey());
        assertFalse(AbilityTargetValidator.valid(session, actor, ability, spec, target(session, 1)));
        assertTrue(AbilityTargetValidator.valid(session, actor, ability, spec, target(session, 2)));
        session.advanceRound();
        assertTrue(ability.definition().effectiveTargetSpec(new TargetSpecContext(session, actor, ability)).exclusions().isEmpty());
    }

    @Test
    void exorcistSuppressesExactInstancesGivesPrivateFeedbackAndExpiresAtMorning() {
        var session = session("exorcist", "imp", "chambermaid", "chef", "monk");
        session.advanceRound();
        var imp = session.players().get(1);
        var old = ability(imp, "imp_kill");
        session.effects().apply(List.of(resolve(session, 0, "exorcist_choose", target(session, 1))), DeathCause.NIGHT_KILL);
        assertTrue(session.suppressions().blocked(imp, old));
        var fresh = session.newAbilityInstance(imp, old.definition());
        imp.abilities().add(fresh);
        assertFalse(session.suppressions().blocked(imp, fresh));
        var blocked = resolve(session, 1, "imp_kill", target(session, 3));
        assertTrue(blocked.effects().lethalAttempts().isEmpty());
        assertEquals(imp.id(), blocked.effects().notices().getFirst().recipient());
        assertEquals("feedback.veiled.action.interfered", blocked.effects().notices().getFirst().translationKey());
        ExpandedLockedInformationTest.decision(session, 1, "imp_kill", AbilityDecisionRecord.DecisionKind.SELECTED);
        assertEquals(1, resolve(session, 2, "chambermaid_info", pair(session, 1, 3)).effects().observations().getFirst().mechanicalValue().integerValue());
        session.roles().transform(imp.id(), RoleRegistry.get("fang_gu"));
        assertFalse(session.suppressions().blocked(imp, ability(imp, "fang_gu_kill")));
        session.suppressions().expire(StatusExpiry.START_OF_MORNING);
        assertFalse(session.suppressions().blocked(imp, old));
        assertTrue(session.ledger().timeline().stream().anyMatch(fact -> fact.value() instanceof RegistrationCheckRecord));
    }

    @Test
    void falseInstigatorRegistrationDoesNotSuppressNonInstigatorAbilities() {
        var session = session("exorcist", "monk", "imp", "chef", "poisoner");
        session.advanceRound();
        var target = session.players().get(1);
        var original = target.role().definition();
        assign(session, target, new RoleDefinition(original.id(), original.text(), Team.GOOD, RoleArchetype.VILLAGER,
            original.abilityIds(), RosterModifiers.NONE, List.of(), List.of(),
            List.of(RoleModifierBinding.persistsAfterDeath("false_instigator_registration", (context, identity) ->
                List.of(new RegistrationIdentity("imp", Team.BAD, RoleArchetype.INSTIGATOR)))), List.of(),
            original.scores(), RoleSetupHooks.NONE, List.of(), List.of()));
        assertTrue(resolve(session, 0, "exorcist_choose", target(session, 1)).effects().suppressions().isEmpty());
    }

    @Test
    void fullNightChambermaidCountsSelectedButExorcisedAction() {
        var session = session("exorcist", "imp", "chambermaid", "chef", "soldier");
        session.beginLaterNightForTesting(0);
        var exorcist = session.players().getFirst();
        var imp = session.players().get(1);
        var chambermaid = session.players().get(2);
        session.actions().select(exorcist.id(), ability(exorcist, "exorcist_choose").instanceId(), target(session, 1));
        session.actions().select(imp.id(), ability(imp, "imp_kill").instanceId(), target(session, 3));
        session.actions().select(chambermaid.id(), ability(chambermaid, "chambermaid_info").instanceId(), pair(session, 1, 3));
        session.skipPhase();
        assertTrue(session.players().get(3).alive());
        assertEquals(1, chambermaid.knowledge().entries().getLast().value().integerValue());
        assertTrue(session.auditEntries().stream().anyMatch(entry -> entry.type().equals("private_ability_feedback")));
    }

    @Test
    void suppressionSendsNoNoticeWhenThereIsNoSelectedAction() {
        var session = session("exorcist", "imp", "monk", "chef", "soldier");
        session.beginLaterNightForTesting(0);
        var exorcist = session.players().getFirst();
        var imp = session.players().get(1);
        session.actions().select(exorcist.id(), ability(exorcist, "exorcist_choose").instanceId(), target(session, 1));
        session.actions().forceResolveNightDecisions();
        var intents = session.actions().lockAllAndSnapshot();
        assertFalse(intents.containsKey(ability(imp, "imp_kill").instanceId()));
        new NightResolver(session, new AbilityExecutor(session), session.effects()).resolve(intents);
        assertTrue(session.suppressions().blocked(imp, ability(imp, "imp_kill")));
        assertTrue(session.auditEntries().stream().noneMatch(entry -> entry.type().equals("private_ability_feedback")));
    }

    @Test
    void requiredExorcistWithNoLegalTargetsDoesNotBlockNight() {
        var session = session("exorcist", "monk", "chef", "imp", "poisoner");
        session.advanceRound();
        var actor = session.players().getFirst();
        session.ledger().abilityDecision(session.factContext(), new AbilityDecisionRecord(actor.id(),
            ability(actor, "exorcist_choose").instanceId(), "exorcist_choose", AbilityDecisionRecord.DecisionKind.SELECTED, target(session, 0)));
        session.beginLaterNightForTesting(0);
        session.players().stream().skip(1).forEach(player -> player.markDead());
        assertEquals(NightDecisionState.NOT_APPLICABLE, session.actions().nightDecisionState(actor, ability(actor, "exorcist_choose")));
        assertTrue(session.actions().nightComplete(actor));
        assertTrue(session.ledger().publicActions().isEmpty());
    }

    @Test
    void professorRejectsLivingTargetsAndFirstNightAndUsesRegistration() {
        var session = session("professor", "monk", "imp", "chef", "poisoner");
        var professor = session.players().getFirst();
        var ability = ability(professor, "professor_revive");
        var spec = ability.definition().targetSpec();
        assertFalse(AbilityTargetValidator.valid(session, professor, ability, spec, target(session, 1)));
        session.players().get(1).markDead();
        assertTrue(AbilityTargetValidator.valid(session, professor, ability, spec, target(session, 1)));
        assertFalse(resolve(session, 0, "professor_revive", target(session, 1)).successful());
        session.advanceRound();
        assertEquals(1, resolve(session, 0, "professor_revive", target(session, 1)).effects().revivals().size());
        session.players().get(2).markDead();
        assertTrue(resolve(session, 0, "professor_revive", target(session, 2)).effects().revivals().isEmpty());
    }

    @Test
    void professorPreservesRoleStateAndAlreadyRevivedTargetIsNoOpAfterOwnerDies() {
        var session = session("professor", "slayer", "imp", "chef", "poisoner");
        session.beginLaterNightForTesting(0);
        var professor = session.players().getFirst();
        var slayer = session.players().get(1);
        var role = slayer.role();
        var shot = ability(slayer, "slayer_shot");
        shot.consume();
        role.memory().set(CoreMemoryKeys.VIRGIN_USED, true);
        slayer.markDead();
        session.actions().select(professor.id(), ability(professor, "professor_revive").instanceId(), target(session, 1));
        session.actions().forceResolveNightDecisions();
        session.actions().lockAllAndSnapshot();
        professor.markDead();
        var result = resolve(session, 0, "professor_revive", target(session, 1));
        session.effects().apply(List.of(result), DeathCause.NIGHT_KILL);
        assertTrue(slayer.alive());
        assertSame(role, slayer.role());
        assertSame(shot, ability(slayer, "slayer_shot"));
        assertFalse(shot.hasUses());
        assertTrue(role.memory().getOrDefault(CoreMemoryKeys.VIRGIN_USED, false));
        assertTrue(professor.knowledge().entries().isEmpty());
        int revivals = (int) session.ledger().timeline().stream().filter(fact -> fact.value() instanceof net.methanium.veiled.game.history.RevivalRecord).count();
        session.effects().apply(List.of(resolve(session, 0, "professor_revive", target(session, 1))), DeathCause.NIGHT_KILL);
        assertEquals(revivals, session.ledger().timeline().stream().filter(fact -> fact.value() instanceof net.methanium.veiled.game.history.RevivalRecord).count());
    }
}
