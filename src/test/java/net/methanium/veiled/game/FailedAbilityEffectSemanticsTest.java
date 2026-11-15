package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import net.methanium.veiled.game.ability.*;
import net.methanium.veiled.game.action.*;
import net.methanium.veiled.game.core.CoreStatuses;
import net.methanium.veiled.game.death.*;
import net.methanium.veiled.game.effect.CommittedEffectExpiry;
import net.methanium.veiled.game.information.*;
import net.methanium.veiled.game.memory.MemoryKey;
import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.game.status.*;
import net.methanium.veiled.game.win.WinPriority;

class FailedAbilityEffectSemanticsTest {
    @TestFactory
    Stream<DynamicTest> failedGameplayCategoriesCannotCommit() {
        return Stream.of("status", "removeStatus", "knowledge", "observation", "roleMemory", "roleMemorySet",
            "roleMemoryRemove", "abilityMemory", "matchMemory", "transform", "revive", "execute", "lethal",
            "protect", "redirect", "suppress", "schedule", "win", "registrationWin", "pardon", "nomination",
            "publicNotice", "causalFact", "explicitTarget").map(category -> DynamicTest.dynamicTest(category, () -> {
                var session = TestSessionFactory.createConfiguredRoles("imp", "monk", "saint");
                var actor = session.players().getFirst();
                var target = session.players().get(1);
                var dead = session.players().getLast();
                dead.markDead();
                var ability = new AbilityInstance(AbilityRegistry.get("imp_kill"));
                actor.abilities().add(ability);
                var key = new MemoryKey<>("failed_test", Integer.class);
                actor.role().memory().set(key, 7);
                TestSessionFactory.applyStatus(session, new StatusApplication(actor.id(), actor.id(), CoreStatuses.POISONED,
                    0, new StatusLifetime.SourceDeath()));
                var output = new ResolutionAccumulator();
                switch (category) {
                    case "status" -> output.status(new StatusApplication(actor.id(), target.id(), CoreStatuses.POISONED,
                        0, new StatusLifetime.SourceDeath()));
                    case "removeStatus" -> output.removeStatus(new StatusRemoval(actor.id(), actor.id(), CoreStatuses.POISONED));
                    case "knowledge" -> output.knowledge(new KnowledgeGrant(target.id(), new KnowledgeEntry(
                        ObservationType.PLAYER_ROLE, InformationSubject.of(actor.id()), InformationValue.role("imp"),
                        "imp_kill", 0, MatchPhase.STARTING)));
                    case "observation" -> output.observe(ObservationRequest.modifiable(target.id(), InformationSubject.of(actor.id()),
                        ObservationType.PLAYER_ROLE, InformationValue.role("imp"), InformationRecipientPolicy.ALIVE_ONLY,
                        InformationDomains.values(List.of(InformationValue.role("imp")))));
                    case "roleMemory" -> output.roleMemory(new RoleMemoryEffect.Set<>(actor.id(), key, 9));
                    case "roleMemorySet" -> output.setRoleMemory(new RoleMemorySetEffect(actor.id(), key, 9, RoleMemoryEffectPolicy.ALWAYS));
                    case "roleMemoryRemove" -> output.removeRoleMemory(new RoleMemoryRemoveEffect(actor.id(), key, RoleMemoryEffectPolicy.ALWAYS));
                    case "abilityMemory" -> output.abilityMemory(new AbilityMemoryEffect.Set<>(actor.id(), ability.instanceId(), key, 9));
                    case "matchMemory" -> output.matchMemory(new MatchMemoryEffect.Set<>(key, 9));
                    case "transform" -> output.transform(new RoleTransformEffect(actor.id(), target.id(), "imp"));
                    case "revive" -> output.revive(new ReviveEffect(actor.id(), dead.id()));
                    case "execute" -> output.execution(new ExecutionEffect(actor.id(), target.id(), false));
                    case "lethal" -> output.lethal(new LethalAttempt(actor.id(), target.id(), "imp_kill", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                    case "protect" -> output.protect(new ProtectionEffect(actor.id(), target.id(), "imp_kill"));
                    case "redirect" -> output.redirectLethal(new LethalRedirectEffect(actor.id(), target.id(), actor.id(), "imp_kill", LethalAttackScope.ANY));
                    case "suppress" -> output.suppress(new AbilitySuppression(actor.id(), actor.roleGeneration(),
                        AbilitySuppressionKind.ACTIVE_NIGHT, StatusExpiry.PERMANENT));
                    case "schedule" -> output.scheduleLethal(new ScheduledLethalCommitment(target.id(), 1,
                        ResolutionStep.PROTECTION_AND_LETHAL, AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                    case "win" -> output.executionWin(new ExecutionWinCommitment(target.id(), null, 1, Team.BAD,
                        WinPriority.ROLE_OVERRIDE, "test", "test"));
                    case "registrationWin" -> output.executionRegistrationWin(new ExecutionRegistrationWinCommitment("monk",
                        Team.BAD, WinPriority.ROLE_OVERRIDE, "test", "test", CommittedEffectExpiry.END_OF_ROUND));
                    case "pardon" -> output.executionPardon(new ExecutionPardonCommitment(target.id(), 1));
                    case "nomination" -> output.nominationPlacement(new NominationPlacementEffect(1,
                        new net.methanium.veiled.game.meeting.BoardPlacementEffect(actor.id(), "imp_kill",
                            net.methanium.veiled.game.meeting.BoardPlacementEffect.ActivationKind.NOMINATION, true, 1)));
                    case "publicNotice" -> output.publicNotice(new PublicNoticeEffect("test", "test"));
                    case "causalFact" -> output.causalFact("must not enter ledger");
                    case "explicitTarget" -> output.explicitTarget(target.id());
                    default -> fail(category);
                }
                assertTrue(output.hasGameplayEffects(), category);
                int facts = session.ledger().timeline().size();
                var result = new AbilityResolution(ability, new AbilityIntent(actor.id(), ability.instanceId(),
                    new AbilityTarget.NoTarget()), output, false);
                assertTrue(session.effects().apply(List.of(result), DeathCause.ABILITY).producedEvents().isEmpty());
                var recorded = session.ledger().timeline().subList(facts, session.ledger().timeline().size());
                assertEquals(1, recorded.size());
                var resolution = assertInstanceOf(net.methanium.veiled.game.history.ActionResolutionRecord.class,
                    recorded.getFirst().value());
                assertTrue(resolution.committedEffectFactIds().isEmpty());
                assertNotEquals(net.methanium.veiled.game.history.ActionResolutionStatus.APPLIED, resolution.status());
                assertTrue(target.alive());
                assertFalse(dead.alive());
                assertEquals("monk", target.role().definition().id());
                assertEquals(7, actor.role().memory().get(key).orElseThrow());
                assertTrue(ability.memory().get(key).isEmpty());
                assertTrue(session.memory().get(key).isEmpty());
                assertTrue(target.knowledge().entries().isEmpty());
                assertTrue(session.statuses().hasFlag(actor, StatusFlag.POISONED));
                assertFalse(session.statuses().hasFlag(target, StatusFlag.POISONED));
                assertFalse(session.suppressions().blocked(actor, ability));
                assertTrue(session.committedEffects().scheduledLethals().isEmpty());
                assertTrue(session.committedEffects().executionWins().isEmpty());
                assertTrue(session.committedEffects().executionRegistrationWins().isEmpty());
                assertTrue(session.committedEffects().pardons().isEmpty());
            }));
    }

    @Test
    void poisonedMechanicalAbilityResolvesAndConsumesWithoutFailureFeedback() {
        var session = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        var actor = session.players().getFirst();
        var definition = RuleResolutionBudgetTest.definition("empty", AbilityTrigger.ACTIVE_NIGHT,
            (context, intent, output) -> {
                output.protect(new ProtectionEffect(intent.actorId(), intent.actorId(), "empty"));
                return true;
            });
        var ability = new AbilityInstance(definition);
        actor.abilities().add(ability);
        TestSessionFactory.applyStatus(session, new StatusApplication(actor.id(), actor.id(), CoreStatuses.POISONED,
            0, new StatusLifetime.SourceDeath()));
        var result = new AbilityExecutor(session).execute(new AbilityIntent(actor.id(), ability.instanceId(), new AbilityTarget.NoTarget()), null);
        assertTrue(result.successful());
        assertEquals(1, result.effects().protections().size());
        assertEquals(0, ability.usesRemaining());
        session.effects().apply(List.of(result), DeathCause.ABILITY);
        assertTrue(session.auditEntries().stream().noneMatch(entry -> entry.type().equals("private_ability_feedback")));
    }

    @Test
    void failedDefensesCannotProtectOrRedirectASuccessfulAttack() {
        for (boolean redirect : List.of(false, true)) {
            var session = TestSessionFactory.createConfiguredRoles("imp", "monk", "saint");
            var actor = session.players().getFirst();
            var target = session.players().get(1);
            var ability = new AbilityInstance(AbilityRegistry.get("imp_kill"));
            actor.abilities().add(ability);
            var defense = new ResolutionAccumulator();
            if (redirect) defense.redirectLethal(new LethalRedirectEffect(actor.id(), target.id(), actor.id(),
                "imp_kill", LethalAttackScope.ANY));
            else defense.protect(new ProtectionEffect(actor.id(), target.id(), "imp_kill"));
            var attack = new ResolutionAccumulator();
            attack.lethal(new LethalAttempt(actor.id(), target.id(), "imp_kill", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
            var intent = new AbilityIntent(actor.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(target.id()));
            session.effects().apply(List.of(new AbilityResolution(ability, intent, defense, false),
                new AbilityResolution(ability, intent, attack, true)), DeathCause.NIGHT_KILL);
            assertFalse(target.alive());
            assertTrue(actor.alive());
        }
    }

    @Test
    void invalidProducerIsAuditedAndDoesNotTriggerAbilityResolved() {
        var session = TestSessionFactory.createConfiguredRoles("imp", "monk", "saint");
        var actor = session.players().getFirst();
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var source = new AbilityInstance(RuleResolutionBudgetTest.definition("failure", AbilityTrigger.ACTIVE_NIGHT,
            (context, intent, output) -> {
                output.transform(new RoleTransformEffect(actor.id(), actor.id(), "monk"));
                return false;
            }));
        actor.abilities().add(source);
        actor.abilities().add(new AbilityInstance(RuleResolutionBudgetTest.definition("reaction", AbilityTrigger.ON_ABILITY_RESOLVED,
            (context, intent, output) -> { calls.incrementAndGet(); return true; })));
        var result = new AbilityExecutor(session).execute(new AbilityIntent(actor.id(), source.instanceId(), new AbilityTarget.NoTarget()), null);
        session.applyAbilityResolutions(List.of(result));
        assertEquals(0, calls.get());
        assertEquals("imp", actor.role().definition().id());
        assertEquals(1, session.auditEntries().stream().filter(entry -> entry.type().equals("discarded_failed_ability_effects")).count());
    }
}
