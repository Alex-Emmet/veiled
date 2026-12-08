package net.methanium.veiled.game.role.content;

import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.mechanics.action.NightAdmissionTestAccess;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.knowledge.information.grimoire.*;
import net.methanium.veiled.game.knowledge.information.publicmodel.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.AbilityExecutionMode;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.policy.ActionVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.ConsumptionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.PendingActionDeathPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.TargetValidationPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.TriggerInteraction;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTargetValidator;
import net.methanium.veiled.game.mechanics.ability.target.SeatDirection;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext;

import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;
import net.methanium.veiled.game.mechanics.action.resolution.EffectResolver;
import net.methanium.veiled.game.mechanics.action.resolution.NightResolver;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;

import static org.junit.jupiter.api.Assertions.*;
import static net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport.*;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.mechanics.action.*;
import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;
import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.history.action.AbilityDecisionRecord;
import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;

class ProposedRoleCompletionTest {
    @Test void mutationKeepsTheSameSelectionAndUseAccountingAcrossBudgetSlices() {
        assertEquals(mutationResult(1), mutationResult(10_000));
    }

    @Test void mutationRejectsAnOriginalAbilityRevokedAfterChargingItsAttempt() {
        var attempt = pendingMutationAttempt();
        assertEquals(0, attempt.original().usesRemaining());
        var actor = attempt.session().players().getFirst();
        PlayerTestAccess.removeAbility(actor, attempt.original());
        assertStaleMutation(attempt);
    }

    @Test void mutationRejectsChangedTargetInputsAfterRolling() {
        var attempt = pendingMutationAttempt();
        attempt.session().players().get(1).markDead();
        assertStaleMutation(attempt);
    }

    @Test void mutationRejectsLostPotentialManEligibilityAfterRolling() {
        var attempt = pendingMutationAttempt();
        var actor = attempt.session().players().getFirst().id();
        TestSessionFactory.applyStatus(attempt.session(), new StatusApplication(actor, actor, CoreStatuses.DEVOURED, 1));
        assertStaleMutation(attempt);
    }

    private static MutationAttempt pendingMutationAttempt() {
        var attempt = mutationAttempt();
        assertFalse(attempt.work().advance(new ResolutionWorkBudget(1)));
        return attempt;
    }

    private static void assertStaleMutation(MutationAttempt attempt) {
        var result = advance(attempt.work(), 1);
        assertFalse(result.successful());
        assertFalse(result.effects().hasGameplayEffects());
        assertTrue(result.effects().causalFacts().isEmpty());
        assertEquals(0, attempt.original().usesRemaining());
    }

    private static MutationResult mutationResult(int slice) {
        var attempt = mutationAttempt();
        var original = attempt.original();
        var result = advance(attempt.work(), slice);

        assertTrue(result.successful());
        assertEquals(original.definition().id(), result.selectedAbilityId());
        assertEquals(original.instanceId(), result.selectedAbilityInstanceId());
        assertNotEquals(result.selectedAbilityId(), result.ability().definition().id());
        assertEquals(0, original.usesRemaining());
        assertEquals(result.ability().definition().maximumUses(), result.ability().usesRemaining());
        var target = result.intent().target();
        return new MutationResult(result.ability().definition().id(), target.getClass(),
            target.explicitPlayers().stream().map(id -> attempt.session().player(id).seatIndex()).toList(),
            attempt.session().random().nextLong());
    }

    private record MutationResult(String ability, Class<?> targetType, List<Integer> seats, long nextDraw) {}

    private static MutationAttempt mutationAttempt() {
        var config = TestSessionFactory.fastConfig();
        config.setRoleRule("potentialMutationDenominator", "1");
        var session = constrainedSession(config.build(), new RosterCounts(2, 1, 0, 1),
            List.of("potential_man_burdener", "monk", "imp", "soldier"));
        var actor = session.players().getFirst();
        var definition = new AbilityDefinition("test_attempt", "test", "test", AbilityTrigger.ACTIVE_NIGHT,
            ActionWindow.NIGHT, ResolutionTiming.NIGHT_END, ResolutionStep.CONTROL, DeliveryTiming.IMMEDIATE,
            ConsumptionTiming.ON_RESOLUTION_ATTEMPT, UseResetPolicy.NEVER, OwnerLifePolicy.ALIVE_ONLY,
            PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, TargetValidationPolicy.SELECTION_AND_RESOLUTION,
            1, TargetRules.NONE, (context, intent, out) -> true, context -> context.ability().hasUses(),
            TargetSpec.none(), TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE);
        var original = session.newAbilityInstance(actor, definition);
        PlayerTestAccess.addAbility(actor, original);
        var work = new AbilityExecutor(session).begin(new AbilityIntent(actor.id(), original.instanceId(), new AbilityTarget.NoTarget()), null);
        return new MutationAttempt(session, original, work);
    }

    private record MutationAttempt(GameSession session, AbilityInstance original, ExactWork<AbilityResolution> work) {}

    @Test void mutatedActionsExecuteAcrossInputTypesWithoutChangingTheOriginalRoleOrAbilityUses() {
        var session = mutationSession();
        var actor = session.players().getFirst();
        var original = session.newAbilityInstance(actor, session.content().ability("monk_protect"));
        PlayerTestAccess.addAbility(actor, original);
        var triggers = new java.util.HashSet<AbilityTrigger>();
        var stages = new java.util.HashSet<ResolutionStep>();
        for (int attempt = 0; attempt < 80; attempt++) {
            var result = assertDoesNotThrow(() -> new AbilityExecutor(session).execute(
                new AbilityIntent(actor.id(), original.instanceId(), target(session, 1)), null));
            assertNotEquals("monk_protect", result.ability().definition().id());
            triggers.add(result.ability().definition().trigger());
            stages.add(result.ability().definition().resolutionStep());
            assertEquals("potential_man_burdener", actor.role().definition().id());
        }
        assertTrue(triggers.size() > 1, triggers.toString());
        assertTrue(stages.size() > 1, stages.toString());
    }

    @Test void lethalMutationUsesTheReplacementDeclaration() {
        var config = TestSessionFactory.fastConfig();
        config.setRoleRule("potentialMutationDenominator", "1");
        var session = constrainedSession(config.build(), new RosterCounts(2, 0, 0, 0), List.of("slayer", "soldier"));
        var actor = session.players().getFirst();
        var victim = session.players().getLast();
        assign(session, actor, session.content().role("potential_man_burdener"));
        assign(session, victim, session.content().role("imp"));
        var original = session.newAbilityInstance(actor, session.content().ability("monk_protect"));
        PlayerTestAccess.addAbility(actor, original);

        var result = new AbilityExecutor(session).execute(new AbilityIntent(actor.id(), original.instanceId(),
            new AbilityTarget.PlayerTarget(victim.id())), null);
        assertTrue(result.successful());
        assertEquals("monk_protect", result.selectedAbilityId());
        assertSame(session.content().ability("slayer_shot"), result.ability().definition());
        assertEquals(1, result.effects().lethalAttempts().size());
        assertEquals(victim.id(), result.effects().lethalAttempts().getFirst().target());
    }

    private static GameSession mutationSession() {
        var config = TestSessionFactory.fastConfig();
        config.setRoleRule("potentialMutationDenominator", "1");
        var session = TestSessionFactory.createConfiguredRoles(config.build(), "potential_man_burdener", "monk", "imp", "soldier", "empath");
        for (var player : session.players()) assign(session, player, player.role().definition());
        SessionTestAccess.beginLaterNight(session, 0);
        return session;
    }

    @Test void mutationCatalogueIncludesDifferentWindowsAndStagesButRespectsFirstNightAndTeam() {
        var session = session("potential_man_burdener", "monk", "imp", "soldier", "slayer", "empath");
        var actor = session.players().getFirst();
        var original = session.newAbilityInstance(actor, session.content().ability("monk_protect"));
        var firstNight = ActionMutationCatalogue.candidates(session, actor, original, 0, false);
        assertFalse(firstNight.stream().anyMatch(candidate -> candidate.ability().definition().id().equals("imp_kill")));
        assertTrue(firstNight.stream().anyMatch(candidate -> candidate.ability().definition().id().equals("slayer_shot")));
        assertTrue(firstNight.stream().anyMatch(candidate -> candidate.ability().definition().id().equals("empath_info")));
        assertTrue(firstNight.stream().allMatch(candidate -> AbilityTargetValidator.valid(session, actor, candidate.ability(),
            candidate.ability().definition().effectiveTargetSpec(new TargetSpecContext(session, actor, candidate.ability())), candidate.target())));
        SessionTestAccess.beginLaterNight(session, 0);
        var evil = session.players().get(2);
        assertTrue(ActionMutationCatalogue.candidates(session, evil, ability(evil, "imp_kill"), 1, false).stream()
            .anyMatch(candidate -> candidate.ability().definition().id().equals("imp_kill")));
    }

    @Test void potentialVillagerExecutesTheSelectedInformationActionWithoutItsMechanicalEffects() {
        assertEquals(borrowedInformation(1), borrowedInformation(10_000));
    }

    private static BorrowedInformation borrowedInformation(int slice) {
        var config = TestSessionFactory.fastConfig();
        config.setRoleRule("potentialActualActionDenominator", "1");
        config.setRoleRule("potentialAccuracyDenominator", "1");
        var session = constrainedSession(config.build(), new RosterCounts(4, 0, 0, 1),
            List.of("potential_man_villager", "dreamer", "monk", "imp", "soldier"));
        var observer = session.players().getFirst();
        var source = session.players().get(1);
        session.ledger().abilityDecision(session.factContext(), new AbilityDecisionRecord(source.id(),
            ability(source, "dreamer_info").instanceId(), "dreamer_info", AbilityDecisionRecord.DecisionKind.SELECTED,
            new AbilityTarget.PlayerTarget(observer.id())));
        var original = ability(observer, "potential_man_info");
        var result = advance(new AbilityExecutor(session).begin(
            new AbilityIntent(observer.id(), original.instanceId(), new AbilityTarget.NoTarget()), null), slice);
        assertTrue(result.successful());
        assertFalse(result.effects().hasUnsafeMechanicalEffects());
        var request = result.effects().observations().getFirst();
        var packet = request.mechanicalValue().receivedInformation();
        assertEquals("dreamer_info", packet.sourceId());
        assertEquals(InformationValueType.ROLES, packet.deliveredValue().type());
        assertEquals(2, packet.deliveredValue().roleIds().size());
        assertFalse(request.forceUnreliable());
        assertTrue(request.domain().validatedCandidates(session, request).contains(request.mechanicalValue()));
        return new BorrowedInformation(packet.deliveredValue().roleIds(), session.random().nextLong());
    }

    private record BorrowedInformation(List<String> roles, long nextDraw) {}

    private static GameSession constrainedSession(GameConfig config, RosterCounts counts, List<String> roleIds) {
        net.methanium.veiled.game.content.core.CoreContent.initialize();
        var content = ContentCatalog.fromRegistries();
        var assignments = new java.util.LinkedHashMap<UUID, RoleDefinition>();
        for (String id : roleIds) assignments.put(new UUID(0, assignments.size() + 1), content.role(id));
        var ids = List.copyOf(assignments.keySet());
        var rolePool = new java.util.HashSet<>(roleIds);
        rolePool.addAll(List.of("virgin", "ravenkeeper", "chef"));
        var configuration = new RosterConfiguration(counts, rolePool);
        var roster = new RoleRoster(assignments, List.copyOf(assignments.values()), counts);
        var session = TestSessionFactory.create(MatchId.create(), config, configuration, ids,
            TestSessionFactory.testMap(ids.size()), roster);
        assignments.forEach((id, role) -> assign(session, session.player(id), role));
        SessionTestAccess.beginLaterNight(session, 0);
        return session;
    }

    private static <T> T advance(ExactWork<T> work, int slice) {
        for (int attempt = 0; attempt < 10_000; attempt++) {
            if (work.advance(new ResolutionWorkBudget(slice))) return work.completedValue();
        }
        throw new AssertionError("Resolution exceeded the test budget");
    }

    @Test void goonSlotDoesNotAppearInAnyRoleValuedInformationOrPublicRoleDescription() {
        var session = session("goon_burdener", "spy", "imp", "soldier");
        var goon = session.players().getFirst();
        assertEquals(RoleArchetype.NEUTRAL, goon.role().definition().rosterArchetype());
        assertEquals(InformationValue.role("goon"), InformationValue.role("goon_burdener"));
        assertEquals(InformationValue.roles(List.of("goon")), InformationValue.roles(List.of("goon_burdener")));
        assertEquals(new PlayerRoleValue(goon.id(), "goon"), new PlayerRoleValue(goon.id(), "goon_burdener"));
        assertEquals(CandidateRoleValue.candidates(List.of(goon.id(), session.players().get(1).id()), "goon"),
            CandidateRoleValue.candidates(List.of(goon.id(), session.players().get(1).id()), "goon_burdener"));
        assertEquals(new GrimoireEntry(goon.id(), "goon", "NEUTRAL", "VILLAGER", true, List.of()),
            new GrimoireEntry(goon.id(), "goon_burdener", "NEUTRAL", "BURDENER", true, List.of()));
        assertEquals(net.methanium.veiled.network.projection.gameplay.RoleViewProjector.project(session.content().role("goon")),
            net.methanium.veiled.network.projection.gameplay.RoleViewProjector.project(goon.role().definition()));
        assertEquals("goon", session.registration().beginQuery(session.players().get(1).id()).resolve(goon.id()).roleId());
        assertTrue(goon.role().definition().abilityIds().isEmpty());
    }

    @Test void dreamerCanReportGoonBeforeAndAfterRecruitmentWithoutRevealingItsSlot() {
        for (String role : List.of("goon", "goon_burdener")) {
            for (Team team : Team.values()) {
                var session = session(role, "dreamer", "imp", "soldier");
                PlayerTestAccess.setTeamOverride(session.players().getFirst(), team);
                var result = resolve(session, 1, "dreamer_info", target(session, 0));
                assertTrue(result.successful());
                var reading = result.effects().observations().getFirst();
                assertTrue(reading.mechanicalValue().roleIds().contains("goon"));
                assertFalse(reading.mechanicalValue().roleIds().contains("goon_burdener"));
                assertTrue(reading.domain().validatedCandidates(session, reading).contains(reading.mechanicalValue()));
            }
        }
    }

    @Test void heldAutomaticAbilityKeepsItsOwnUsesAndMemory() {
        var session = session("ice_witch", "empath", "imp", "monk", "soldier");
        SessionTestAccess.beginLaterNight(session, 0);
        var empath = session.players().get(1);
        var original = ability(empath, "empath_info");
        var key = new net.methanium.veiled.game.knowledge.memory.MemoryKey<>("selected", Integer.class);
        original.memory().set(key, 7);
        session.nightDeferrals().hold(List.of(), new AbilityExecutor(session));
        var held = session.nightDeferrals().pending().stream().filter(action -> action.ability().definition().id().equals("empath_info"))
            .findFirst().orElseThrow();
        original.memory().set(key, 9);
        original.consume();
        assertTrue(held.ability().hasUses());
        assertEquals(7, held.ability().memory().get(key).orElseThrow());
        SessionTestAccess.advanceRound(session);
        var result = new AbilityExecutor(session).executeLocked(held);
        assertTrue(result.successful());
        assertEquals(held.executionId(), result.executionId());
        assertEquals(1, result.effects().observations().size());
        assertFalse(original.hasUses());
    }

    @Test void heldHostessProtectionUsesCurrentLife() {
        for (boolean revive : List.of(false, true)) {
            var session = session("hostess", "monk", "imp", "chef");
            SessionTestAccess.beginLaterNight(session, 0);
            var hostess = session.players().getFirst();
            session.nightDeferrals().hold(List.of(), new AbilityExecutor(session));
            var held = session.nightDeferrals().pending().stream()
                .filter(action -> action.ability().definition().id().equals("hostess_protection"))
                .findFirst().orElseThrow();
            hostess.markDead();
            if (revive) hostess.revive();
            SessionTestAccess.advanceRound(session);
            var result = new AbilityExecutor(session).executeLocked(held);
            assertTrue(result.successful());
            assertEquals(revive ? 2 : 0, result.effects().protections().size());
        }
    }

    @Test void heldShabalothRevivalUsesCurrentLife() {
        boolean revivedStepProducedEffect = false;
        for (int attempt = 0; attempt < 20; attempt++) {
            for (boolean revive : List.of(false, true)) {
                net.methanium.veiled.game.content.core.CoreContent.initialize();
                var session = TestSessionFactory.createConfiguredRoles(attempt, TestSessionFactory.fastConfig().build(), Set.of(),
                    "shabaloth", "monk", "chef", "soldier", "poisoner");
                for (var player : session.players()) assign(session, player, player.role().definition());
                var shabaloth = session.players().getFirst();
                var victim = session.players().get(1);
                session.deaths().resolve(List.of(new net.methanium.veiled.game.mechanics.death.model.DeathRequest(victim.id(), DeathCause.NIGHT_KILL,
                    List.of(new net.methanium.veiled.game.mechanics.death.model.DeathSource(shabaloth.id(), "shabaloth_kill",
                        net.methanium.veiled.game.mechanics.death.model.AttackKind.DEMON_NIGHT_KILL,
                        net.methanium.veiled.game.content.role.definition.Team.BAD, net.methanium.veiled.game.content.role.definition.RoleArchetype.INSTIGATOR)), false)));
                SessionTestAccess.beginLaterNight(session, 0);
                session.nightDeferrals().hold(List.of(), new AbilityExecutor(session));
                var held = session.nightDeferrals().pending().stream()
                    .filter(action -> action.ability().definition().id().equals("shabaloth_revival"))
                    .findFirst().orElseThrow();
                shabaloth.markDead();
                if (revive) shabaloth.revive();
                SessionTestAccess.advanceRound(session);
                var result = new AbilityExecutor(session).executeLocked(held);
                assertTrue(result.successful());
                if (revive) revivedStepProducedEffect |= !result.effects().revivals().isEmpty();
                else assertTrue(result.effects().revivals().isEmpty());
            }
        }
        assertTrue(revivedStepProducedEffect);
    }

    @Test void heldHydraConsensusDoesNotReadTheReceivingNightsTargets() {
        var session = session("ice_witch", "hydra", "poisoner", "monk", "soldier", "empath");
        var hydra = session.players().get(1);
        session.memory().set(CoreMemoryKeys.HYDRA_ACTIVE_HOLDER, hydra.id());
        SessionTestAccess.beginLaterNight(session, 0);
        for (var player : List.of(hydra, session.players().getFirst(), session.players().get(2))) {
            var decision = session.collectiveNightActions().viewsFor(player.id()).getFirst();
            session.collectiveNightActions().select(player.id(), decision.instanceId(), pair(session, 3, 4));
        }
        session.actions().forceResolveNightDecisions();
        NightAdmissionTestAccess.lockAllAndSnapshot(session);
        session.collectiveNightActions().lock();
        session.nightDeferrals().hold(List.of(), new AbilityExecutor(session));
        var held = session.nightDeferrals().pending().stream().filter(action -> action.ability().definition().id().equals("hydra_resolve"))
            .findFirst().orElseThrow();
        SessionTestAccess.advanceRound(session);
        session.collectiveNightActions().beginNight();
        var result = new AbilityExecutor(session).executeLocked(held);
        assertTrue(result.successful());
        assertEquals(Set.of(session.players().get(3).id(), session.players().get(4).id()),
            result.effects().lethalAttempts().stream().map(LethalAttempt::target).collect(java.util.stream.Collectors.toSet()));
    }

    @Test void deferredChargedPoKeepsItsThreeTargetDecision() {
        var session = session("ice_witch", "po", "monk", "soldier", "empath", "chef", "butler", "poisoner");
        SessionTestAccess.beginLaterNight(session, 0);
        var po = session.players().get(1);
        ability(po, "po_kill").memory().set(CoreMemoryKeys.PO_CHARGE_ROUND, 0);
        session.actions().select(session.players().getFirst().id(),
            ability(session.players().getFirst(), "ice_witch_defer").instanceId(), new AbilityTarget.NoTarget());
        var targets = List.of(session.players().get(2).id(), session.players().get(4).id(), session.players().get(5).id());
        session.actions().select(po.id(), ability(po, "po_kill").instanceId(), new AbilityTarget.PlayerListTarget(targets));
        session.actions().forceResolveNightDecisions();
        var resolver = NightAdmissionTestAccess.advancePreparation(session, new EffectResolver(session));
        assertTrue(resolver.complete());
        assertTrue(session.ledger().deaths().isEmpty());
        resolveMergedNight(session, resolver);
        assertTrue(targets.stream().allMatch(id -> !session.player(id).alive()));
        assertEquals(3, session.ledger().deaths().size());
    }

    @Test void mergedScytheStepsAdvanceItsRouteOnceForEachSourceNight() {
        var session = session("ice_witch", "scythe", "poisoner", "monk", "soldier", "empath", "chef", "butler");
        var scythe = session.players().get(1);
        scythe.role().memory().set(CoreMemoryKeys.SCYTHE_ROUTE,
            new net.methanium.veiled.game.content.core.roles.state.ScytheRoute(session.players().get(2).id(), SeatDirection.CLOCKWISE));
        SessionTestAccess.beginLaterNight(session, 0);
        session.actions().select(session.players().getFirst().id(),
            ability(session.players().getFirst(), "ice_witch_defer").instanceId(), new AbilityTarget.NoTarget());
        session.actions().forceResolveNightDecisions();
        var resolver = NightAdmissionTestAccess.advancePreparation(session, new EffectResolver(session));
        assertTrue(session.ledger().deaths().isEmpty());
        resolveMergedNight(session, resolver);
        assertFalse(session.players().get(3).alive());
        assertTrue(session.players().get(4).alive());
        assertEquals(session.players().get(4).id(), scythe.role().memory().get(CoreMemoryKeys.SCYTHE_ROUTE).orElseThrow().cursor());
    }

    private static void resolveMergedNight(net.methanium.veiled.game.session.state.GameSession session, NightResolver resolver) {
        SessionTestAccess.beginLaterNight(session, 1);
        session.actions().forceResolveNightDecisions();
        resolver.reset();
        resolver.resolve(NightAdmissionTestAccess.lockAllAndSnapshot(session));
        assertTrue(resolver.complete());
    }

    @Test void mummerRunsTheCopiedSetupHookAndMayorWinRuleWithoutChangingTrueIdentity() {
        for (String copied : List.of("fortune_teller", "grandmother", "mayor")) {
            var session = session("mummer", "monk", "imp", "soldier", "empath");
            var mummer = session.players().getFirst();
            mummer.role().setFunctionalDefinition(session.content().role(copied));
            mummer.role().setApparentDefinition(session.content().role(copied));
            session.content().role(copied).setupHook().initialSetup(session, mummer, mummer.role());
            PlayerTestAccess.clearAbilities(mummer);
            for (String id : session.content().role(copied).abilityIds())
                PlayerTestAccess.addAbility(mummer, session.newAbilityInstance(mummer, session.content().ability(id)));
            if (!copied.equals("mayor"))
                session.applyAbilityResolutions(List.of(trigger(session, 0, copied + "_setup", new GameEvent.GameStarted())));
            assertEquals("mummer", mummer.role().definition().id());
            if (copied.equals("fortune_teller")) assertTrue(mummer.role().memory().get(CoreMemoryKeys.FORTUNE_RED_HERRING).isPresent());
            if (copied.equals("grandmother")) assertTrue(mummer.role().memory().get(CoreMemoryKeys.GRANDMOTHER_LINKED_PLAYER).isPresent());
            if (copied.equals("mayor")) {
                session.players().get(3).markDead();
                session.players().get(4).markDead();
                SessionTestAccess.beginFreeDay(session, 0);
                session.ledger().meeting(session.factContext(), new net.methanium.veiled.game.history.meeting.MeetingRecord(session.round(), 0));
                assertTrue(session.winConditions().evaluate().filter(outcome -> outcome.winningTeam() == Team.GOOD).isPresent());
            }
        }
    }

    @Test void mummerDrunkAndSafeClaimsReserveDifferentAbsentRoles() {
        var session = session("mummer", "drunk", "imp", "poisoner", "soldier");
        var mummer = session.players().getFirst();
        var drunk = session.players().get(1);
        session.absentGoodRoles().initialize();
        for (var player : List.of(mummer, drunk))
            player.role().definition().setupHook().initialSetup(session, player, player.role());
        var appearances = Set.of(mummer.role().apparentDefinition().id(), drunk.role().apparentDefinition().id());
        assertEquals(2, appearances.size());
        assertEquals("mummer", mummer.role().definition().id());
        assertEquals(RoleArchetype.BURDENER, mummer.role().definition().archetype());
        assertEquals(mummer.role().apparentDefinition(), mummer.role().functionalDefinition());
        assertTrue(mummer.abilities().stream().allMatch(ability -> ability.executionMode() == AbilityExecutionMode.NORMAL));
        assertTrue(drunk.abilities().stream().allMatch(ability -> ability.executionMode() == AbilityExecutionMode.DUD));
        var entitlement = net.methanium.veiled.game.content.role.transition.AbsentGoodRoleReservations
            .startingPrimary(session.players().get(2).id());
        var claims = session.absentGoodRoles().requireBundle(entitlement).roleIds();
        assertEquals(2, Set.copyOf(claims).size());
        assertTrue(java.util.Collections.disjoint(claims, appearances));
        assertTrue(claims.stream().noneMatch(session.roster()::containsRole));
    }

    @Test void publicInformationWorldsAllowTheObserversAbsentMummerAppearance() {
        net.methanium.veiled.game.content.core.CoreContent.initialize();
        var content = ContentCatalog.fromRegistries();
        var observer = java.util.UUID.randomUUID();
        var mummer = content.role("mummer");
        var configuration = new RosterConfiguration(new RosterCounts(0, 1, 0, 0), Set.of("mummer", "empath"));
        var roster = new RoleRoster(java.util.Map.of(observer, mummer), List.of(mummer), new RosterCounts(1, 0, 0, 0));
        var session = TestSessionFactory.create(MatchId.create(), TestSessionFactory.fastConfig().build(), configuration,
            List.of(observer), TestSessionFactory.testMap(1), roster);
        var player = session.player(observer);
        assign(session, player, mummer);
        session.absentGoodRoles().initialize();
        mummer.setupHook().initialSetup(session, player, player.role());
        assertEquals("empath", player.role().apparentDefinition().id());
        assertTrue(new PublicWorldQuery(session, observer).possible());
        assertTrue(new PublicWorldQuery(session, observer).registration(observer, identity -> identity.roleId().equals("empath")).possible());
        assertFalse(new PublicWorldQuery(session, observer).role(observer, role -> role.id().equals("empath")).possible());
    }
}
