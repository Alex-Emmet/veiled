package net.methanium.veiled.game.role.content;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.mechanics.action.NightAdmissionTestAccess;

import static net.methanium.veiled.game.fixtures.TestSessionFactory.recordSuccessfulExecution;

import net.methanium.veiled.game.mechanics.death.life.*;
import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.domain.*;
import net.methanium.veiled.game.knowledge.information.grimoire.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.core.roles.state.SelectedRoleState;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.game.content.core.roles.policies.BorrowableAbilities;
import net.methanium.veiled.game.content.core.abilities.action.TribunalAttackAbilities;

import net.methanium.veiled.game.history.action.AbilityDecisionRecord;
import net.methanium.veiled.game.history.action.ActionExecutionId;
import net.methanium.veiled.game.history.action.HouseEnteredRecord;
import net.methanium.veiled.game.history.economy.DailyIncomeTransferRecord;
import net.methanium.veiled.game.history.information.ObservationDeliveryRecord;
import net.methanium.veiled.game.history.life.ExecutionRecord;
import net.methanium.veiled.game.history.meeting.VoteRecord;
import net.methanium.veiled.game.history.role.RoleSnapshot;

import net.methanium.veiled.game.knowledge.information.delivery.Observation;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityNature;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;

import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.mechanics.action.effect.life.ExecutionEffect;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.life.ProtectionEffect;
import net.methanium.veiled.game.mechanics.action.effect.role.PairedRoleTransformEffect;
import net.methanium.veiled.game.mechanics.action.effect.role.TeamChangeEffect;
import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;
import net.methanium.veiled.game.mechanics.action.resolution.EffectResolver;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator;

import static org.junit.jupiter.api.Assertions.*;
import static net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.mechanics.action.*;
import net.methanium.veiled.game.content.core.*;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.history.*;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;
import net.methanium.veiled.network.projection.gameplay.PlayerViewService;

class SelectedRolesTest {
    private static void apply(GameSession session, AbilityResolution result) {
        new EffectResolver(session).apply(List.of(result), DeathCause.ABILITY);
    }

    private static void commit(GameSession session, net.methanium.veiled.game.history.HistoryFact fact) {
        session.ledger().causalFact(session.factContext(), fact);
    }

    @Test void allNineteenRolesAreRegisteredWithAbilitiesAndScores() {
        CoreContent.initialize();
        assertEquals(19, CoreSelectedRoles.ROLE_IDS.size());
        for (String id : CoreSelectedRoles.ROLE_IDS) {
            var role = RoleRegistry.get(id);
            assertNotEquals(RoleScores.UNSCORED, role.scores(), id);
            role.abilityIds().forEach(AbilityRegistry::get);
        }
        assertTrue(RoleRegistry.find("debtor").isEmpty());
    }

    @Test void snakeCharmerSwapsActualRolesWithoutChangingStartingRolesOrKnowledge() {
        var session = session("snake_charmer", "imp", "monk", "soldier");
        var charmer = session.players().getFirst();
        var instigator = session.players().get(1);
        charmer.knowledge().add(new KnowledgeEntry(ObservationType.CUSTOM, InformationSubject.none(), InformationValue.integer(7),
            "chef_info", 0, MatchPhase.MORNING));
        var result = resolve(session, 0, "snake_charmer_choose", target(session, 1));
        apply(session, result);
        assertEquals("imp", charmer.role().definition().id());
        assertEquals("snake_charmer", charmer.role().startingDefinition().id());
        assertEquals(Team.BAD, charmer.effectiveTeam());
        assertEquals("lunatic", instigator.role().definition().id());
        assertEquals("imp", instigator.role().startingDefinition().id());
        assertEquals("imp", instigator.role().apparentDefinition().id());
        assertEquals(Team.GOOD, instigator.effectiveTeam());
        assertEquals(List.of("imp_kill"), instigator.abilities().stream().map(ability -> ability.definition().id()).toList());
        assertEquals(AbilityNature.APPARENT, instigator.abilities().getFirst().nature());
        assertTrue(charmer.knowledge().entries().stream().anyMatch(entry -> entry.value().equals(InformationValue.integer(7))));
        assertEquals(1, session.selectedRoles().facts(SelectedRoleState.PairedTransformation.class).size());
    }

    @Test void staleAndFailedPairedEffectsNeverApplyHalfASwap() {
        var session = session("snake_charmer", "imp", "monk");
        var result = resolve(session, 0, "snake_charmer_choose", target(session, 1));
        session.roles().transform(session.players().get(1).id(), session.content().role("monk"));
        apply(session, result);
        assertEquals("snake_charmer", session.players().getFirst().role().definition().id());
        var failed = new ResolutionAccumulator();
        failed.changeTeam(new TeamChangeEffect(session.players().getFirst().id(), session.players().getFirst().id(), Team.BAD, "failed"));
        failed.pairedTransform(new PairedRoleTransformEffect(session.players().getFirst().id(), session.players().getFirst().id(), "snake_charmer",
            "imp", session.players().get(1).id(), "monk", "lunatic", "failed", session.players().getFirst().roleGeneration(), session.players().get(1).roleGeneration()));
        apply(session, new AbilityResolution(result.ability(), result.intent(), failed, false));
        assertEquals(Team.GOOD, session.players().getFirst().effectiveTeam());
        assertEquals("monk", session.players().get(1).role().definition().id());
    }

    @Test void nonInstigatorCharmDoesNotTransformEvenAnEvilAccomplice() {
        var session = session("snake_charmer", "poisoner", "imp");
        apply(session, resolve(session, 0, "snake_charmer_choose", target(session, 1)));
        assertEquals("snake_charmer", session.players().getFirst().role().definition().id());
        assertEquals("poisoner", session.players().get(1).role().definition().id());
    }

    @Test void lunaticViewsAndLockedNotificationsStayPrivateAndCannotKill() {
        var session = session("lunatic", "imp", "poisoner", "monk", "soldier");
        var lunatic = session.players().getFirst();
        session.selectedRoles().presentLunatic(lunatic, "imp");
        SessionTestAccess.beginLunaticNight(session);
        var fake = ability(lunatic, "imp_kill");
        session.actions().select(lunatic.id(), fake.instanceId(), target(session, 3));
        assertEquals(target(session, 3), new PlayerViewService().build(session, session.players().get(1).id())
            .roleState().observedLunaticDecisions().getFirst().target().toDomain());
        assertTrue(session.players().get(1).knowledge().entries().stream().noneMatch(entry -> entry.source().equals("lunatic_fake_kill")));
        session.actions().forceResolveNightDecisions();
        NightAdmissionTestAccess.lockAllAndSnapshot(session);
        NightAdmissionTestAccess.lockAllAndSnapshot(session);
        assertEquals(1, session.players().get(1).knowledge().entries().stream().filter(entry -> entry.source().equals("lunatic_fake_kill")).count());
        assertTrue(session.players().get(2).knowledge().entries().stream().noneMatch(entry -> entry.source().equals("lunatic_fake_kill")));
        apply(session, resolve(session, 0, "imp_kill", target(session, 3)));
        assertTrue(session.players().get(3).alive());
        assertTrue(session.ledger().lethalAttemptsTonight(session.round()).isEmpty());
        for (var entry : session.grimoire().snapshot().grimoire()) {
            assertEquals(entry.player().equals(session.players().get(3).id())
                ? List.of(GrimoireMark.badge("lunatic_kill")) : List.of(), entry.marks());
        }
        var views = new PlayerViewService();
        var self = views.build(session, lunatic.id());
        assertEquals("imp", self.ownRole().id());
        assertFalse(self.abilities().stream().anyMatch(view -> view.id().equals("lunatic_fake_kill")));
        assertFalse(self.badTeamMembers().isEmpty());
        assertTrue(views.build(session, session.players().get(1).id()).knowledge().stream().anyMatch(entry -> entry.source().equals("lunatic_identity")));
        assertFalse(views.build(session, session.players().get(3).id()).knowledge().stream().anyMatch(entry -> entry.source().equals("lunatic_identity")));
        assertEquals(RoleArchetype.BURDENER, session.registration().beginQuery(session.players().get(3).id()).resolve(lunatic.id()).archetype());
    }

    @Test void apprenticeRetriesNeutralThenKeepsAdoptedTeamAcrossRoleChanges() {
        var session = session("apprentice", "heir", "imp", "monk");
        var apprentice = session.players().getFirst();
        apply(session, resolve(session, 0, "apprentice_choose", target(session, 1)));
        assertEquals(Team.NEUTRAL, apprentice.effectiveTeam());
        apply(session, resolve(session, 0, "apprentice_choose", target(session, 2)));
        assertEquals(Team.BAD, apprentice.effectiveTeam());
        assertEquals("apprentice", apprentice.role().definition().id());
        assertTrue(apprentice.knowledge().entries().isEmpty());
        session.roles().transform(apprentice.id(), session.content().role("monk"));
        assertEquals(Team.BAD, apprentice.effectiveTeam());
    }

    @Test void heirInheritsTheEffectiveTeamCapturedAtDeathNotThePatronsLaterRole() {
        var session = session("heir", "monk", "imp", "soldier");
        var heir = session.players().getFirst();
        var patron = session.players().get(1);
        var choose = ability(heir, "heir_patron");
        apply(session, session.executeTriggered(new AbilityIntent(heir.id(), choose.instanceId(), target(session, 1)), new GameEvent.GameStarted()));
        PlayerTestAccess.setTeamOverride(patron, Team.BAD);
        var death = session.deaths().resolve(patron.id(), DeathCause.ABILITY);
        session.roles().transform(patron.id(), session.content().role("soldier"));
        PlayerTestAccess.setTeamOverride(patron, Team.GOOD);
        apply(session, trigger(session, 0, "heir_inherit", new GameEvent.PlayerDied(death)));
        assertEquals(Team.BAD, heir.effectiveTeam());
        assertEquals("heir", heir.role().definition().id());
    }

    @Test void groundskeeperCountsDistinctFreeDayBoundaryEntriesButNotTeleportsOrSelf() {
        var session = session("groundskeeper", "monk", "soldier", "imp");
        SessionTestAccess.beginFreeDay(session, 0);
        var owner = session.players().getFirst().id();
        for (int visitor : List.of(1, 2)) {
            var id = session.players().get(visitor).id();
            session.houseEntries().sample(id, null, true);
            session.houseEntries().sample(id, owner, visitor == 1);
            session.houseEntries().sample(id, null, true);
            session.houseEntries().sample(id, owner, true);
        }
        session.houseEntries().sample(owner, null, true);
        session.houseEntries().sample(owner, owner, true);
        SessionTestAccess.advanceRound(session);
        var result = trigger(session, 0, "groundskeeper_info", new GameEvent.MorningStarted(session.round()));
        assertEquals(2, result.effects().observations().getFirst().mechanicalValue().integerValue());
        assertEquals(3, session.selectedRoles().facts(HouseEnteredRecord.class).size());
    }

    private static void vote(GameSession session, int voter, int victim, long nomination, boolean baseYes, boolean countedYes) {
        session.ledger().vote(session.factContext(), new VoteRecord(session.round(), nomination, session.players().get(victim).id(),
            session.players().get(voter).id(), baseYes ? VoteIntent.YES : VoteIntent.NO, true, false, baseYes, countedYes, null, null));
    }

    @Test void tribunalUsesCountedVotesAndFallsBackWhenAllCountedVotersAreDead() {
        var session = session("tribunal", "monk", "soldier", "poisoner");
        SessionTestAccess.beginLaterNight(session, 0);
        recordSuccessfulExecution(session, 3, 1, 9);
        vote(session, 1, 3, 9, true, false);
        vote(session, 2, 3, 9, false, true);
        var spec = TribunalAttackAbilities.tribunalSpec(session, session.players().getFirst().id(), session.round());
        assertTrue(spec.excludedPlayers().contains(session.players().get(1).id()));
        assertFalse(spec.excludedPlayers().contains(session.players().get(2).id()));
        assertFalse(resolve(session, 0, "tribunal_kill", target(session, 1)).successful());
        assertTrue(resolve(session, 0, "tribunal_kill", target(session, 2)).successful());
        session.players().get(2).markDead();
        assertTrue(TribunalAttackAbilities.tribunalSpec(session, session.players().getFirst().id(), session.round()).excludedPlayers().isEmpty());
    }

    @Test void marionettistReadsOriginalTargetsAndChoosesBySeatNotClickOrder() {
        var session = session("marionettist", "chambermaid", "monk", "soldier");
        SessionTestAccess.beginLaterNight(session, 0);
        var actor = session.players().get(1);
        session.ledger().abilityDecision(session.factContext(), new AbilityDecisionRecord(actor.id(), actor.abilities().getFirst().instanceId(),
            "chambermaid_info", AbilityDecisionRecord.DecisionKind.SELECTED, pair(session, 3, 2)));
        var result = resolve(session, 0, "marionettist_kill", target(session, 1));
        assertEquals(session.players().get(2).id(), result.effects().lethalAttempts().getFirst().target());
        assertEquals(session.players().getFirst().id(), result.effects().lethalAttempts().getFirst().source());
    }

    @Test void vendettaCommitsEveryExecutionDeduplicatesReplayAndSurvivesOwnerDeath() {
        var session = session("vendetta", "poisoner", "monk", "soldier", "imp");
        SessionTestAccess.beginLaterNight(session, 0);
        session.players().getFirst().markDead();
        var first = recordSuccessfulExecution(session, 1, 1, 10);
        var second = recordSuccessfulExecution(session, 0, 2, 11);
        vote(session, 2, 1, 10, false, true);
        vote(session, 3, 0, 11, true, true);
        for (var event : List.of(first, first, second)) apply(session, trigger(session, 0, "vendetta_retaliation", new GameEvent.PlayerExecuted(event)));
        assertEquals(2, session.selectedRoles().facts(SelectedRoleState.Retaliation.class).size());
        session.players().get(2).markDead();
        var attacks = session.selectedRoles().takeRetaliations();
        assertEquals(1, attacks.size());
        assertEquals(session.players().get(3).id(), attacks.getFirst().target());
        assertEquals(Team.BAD, attacks.getFirst().sourceRole().team());
        assertTrue(session.selectedRoles().takeRetaliations().isEmpty());
    }

    @Test void borrowedAbilityUsesFreshInstanceThenExpiresWithoutChangingRole() {
        var session = session("grave_robber", "monk", "soldier", "imp");
        SessionTestAccess.beginLaterNight(session, 0);
        recordSuccessfulExecution(session, 1, 1, 10);
        var robber = session.players().getFirst();
        var choice = ability(robber, "grave_robber_choose");
        apply(session, session.executeTriggered(new AbilityIntent(robber.id(), choice.instanceId(), target(session, 1)), new GameEvent.MeetingEnded(session.round(), 1)));
        var borrowed = ability(robber, "monk_protect");
        assertTrue(session.selectedRoles().borrowed(borrowed));
        assertNotEquals(ability(session.players().get(1), "monk_protect").instanceId(), borrowed.instanceId());
        assertEquals("grave_robber", robber.role().definition().id());
        assertFalse(choice.hasUses());
        assertTrue(resolve(session, 0, "monk_protect", target(session, 2)).successful());
        SessionTestAccess.advanceRound(session);
        session.selectedRoles().expireGrants();
        assertEquals(1, robber.abilities().size());
        assertFalse(BorrowableAbilities.IDS.contains("imp_kill"));
        assertFalse(BorrowableAbilities.IDS.contains("registrar_info"));
    }

    @Test void misdirectorWaitsUntilNextNightAndPreservesTheOriginalDecision() {
        var session = session("misdirector", "monk", "soldier", "imp");
        SessionTestAccess.beginLaterNight(session, 0);
        apply(session, resolve(session, 0, "misdirector_redirect", pair(session, 2, 3)));
        var sameNight = resolve(session, 1, "monk_protect", target(session, 2));
        assertEquals(session.players().get(2).id(), sameNight.effects().protections().getFirst().target());
        SessionTestAccess.beginLaterNight(session, 1);
        var monk = session.players().get(1);
        var ability = ability(monk, "monk_protect");
        session.actions().select(monk.id(), ability.instanceId(), target(session, 2));
        session.actions().forceResolveNightDecisions();
        NightAdmissionTestAccess.lockAllAndSnapshot(session);
        var redirected = resolve(session, 1, "monk_protect", target(session, 2));
        assertEquals(session.players().get(3).id(), redirected.effects().protections().getFirst().target());
        assertEquals(target(session, 2), session.ledger().abilityDecisionsInRound(session.round()).stream()
            .filter(decision -> decision.actor().equals(monk.id())).findFirst().orElseThrow().target());
        SessionTestAccess.beginLaterNight(session, 2);
        var next = resolve(session, 1, "monk_protect", target(session, 2));
        assertEquals(session.players().get(2).id(), next.effects().protections().getFirst().target());
    }

    @Test void collectorCopiesTheExactUnreliableValueOnceWithoutRecursion() {
        var session = session("collector", "collector", "registrar", "imp");
        apply(session, resolve(session, 0, "collector_copy", target(session, 2)));
        apply(session, resolve(session, 1, "collector_copy", target(session, 0)));
        var recipient = session.players().get(2);
        var request = ObservationRequest.modifiable(recipient.id(), InformationSubject.player(session.players().get(3).id()),
            ObservationType.BOOLEAN_RESULT, InformationValue.yesNo(true), InformationRecipientPolicy.ALIVE_ONLY, InformationDomains.booleans(true, true)).forcedUnreliable();
        session.information().resolve(request, DeliveryTiming.IMMEDIATE, "registrar_info");
        var original = recipient.knowledge().entries().getFirst();
        var copy = session.players().getFirst().knowledge().entries().getFirst();
        assertEquals(original.value(), copy.value());
        assertEquals(original.plausibleValues(), copy.plausibleValues());
        org.junit.jupiter.api.Assertions.assertSame(original.candidates(), copy.candidates());
        assertEquals(original.subject(), copy.subject());
        assertTrue(session.players().get(1).knowledge().entries().isEmpty());
        session.information().resolve(request, DeliveryTiming.IMMEDIATE, "registrar_info");
        assertEquals(1, session.players().getFirst().knowledge().entries().size());
    }

    @Test void pariahDeduplicatesNeighboursAndDailyIncomeRetries() {
        var session = session("pariah", "monk");
        var pariah = session.players().getFirst();
        var other = session.players().get(1);
        var nomination = new GameEvent.PlayerNominated(other.id(), pariah.id(), 0, 1);
        apply(session, trigger(session, 0, "pariah_nomination", nomination));
        apply(session, trigger(session, 0, "pariah_nomination", nomination));
        assertEquals(1, other.statuses().size());
        assertTrue(pariah.statuses().isEmpty());
        int before = session.itemSystems().wallets().balance(other.id());
        int paid = session.income().payForDay(pariah.id(), 1);
        assertEquals(before + paid, session.itemSystems().wallets().balance(other.id()));
        assertEquals(0, session.income().payForDay(pariah.id(), 1));
        assertEquals(1, session.selectedRoles().facts(DailyIncomeTransferRecord.class).size());
    }

    @Test void grudgeSuppressesOnlyTheNextActiveAttemptAndExpiresByRound() {
        var session = session("grudge", "monk", "imp", "soldier");
        SessionTestAccess.beginLaterNight(session, 0);
        var grudge = session.players().getFirst();
        var nominator = session.players().get(1);
        apply(session, trigger(session, 0, "grudge_nomination", new GameEvent.PlayerNominated(nominator.id(), grudge.id(), session.round(), 10)));
        assertFalse(resolve(session, 1, "monk_protect", target(session, 3)).successful());
        assertTrue(resolve(session, 1, "monk_protect", target(session, 3)).successful());
        commit(session, new SelectedRoleState.Suppression(grudge.id(), nominator.id(), session.round()));
        SessionTestAccess.advanceRound(session);
        assertTrue(resolve(session, 1, "monk_protect", target(session, 3)).successful());
    }

    @Test void scapegoatOnlyReplacesAnExecutionActuallyPreventedByProtection() {
        var session = session("scapegoat", "fool", "monk", "imp");
        session.ledger().nomination(new net.methanium.veiled.game.history.meeting.NominationRecord(
            session.round(), session.currentTick(), session.players().get(2).id(), session.players().get(1).id(), 17L));
        var result = session.execution().execute(new ExecutionEffect(session.players().get(2).id(), session.players().get(1).id(), true, 17L));
        assertFalse(result.execution().died());
        assertTrue(session.players().get(1).alive());
        assertFalse(session.players().getFirst().alive());
        var executed = session.execution().drainResolved().stream().filter(GameEvent.PlayerExecuted.class::isInstance)
            .map(GameEvent.PlayerExecuted.class::cast).toList();
        assertEquals(1, executed.size());
        assertEquals(session.players().getFirst().id(), executed.getFirst().player());
        assertEquals(17L, executed.getFirst().execution().nominationId());
        assertEquals(1, session.selectedRoles().facts(net.methanium.veiled.game.mechanics.death.life.ExecutionService.ScapegoatSubstitution.class).size());
        var ordinary = session("scapegoat", "monk", "imp", "soldier");
        ordinary.execution().execute(new ExecutionEffect(ordinary.players().get(2).id(), ordinary.players().get(1).id(), true));
        assertTrue(ordinary.players().getFirst().alive());
    }

    @Test void vigilantTriggersOnDefendedAttemptsOnceAndDoesNotPreventAnAttack() {
        for (boolean defended : List.of(false, true)) {
            var session = session("vigilant", "monk", "imp", "soldier");
            SessionTestAccess.beginLaterNight(session, 0);
            session.forceCloseNightSelection();
            apply(session, resolve(session, 0, "vigilant_guard", target(session, 1)));
            var kill = resolve(session, 2, "imp_kill", target(session, 1));
            if (defended) kill.effects().protect(new ProtectionEffect(session.players().getFirst().id(), session.players().get(1).id(), "vigilant_test"));
            new EffectResolver(session).apply(List.of(kill), DeathCause.NIGHT_KILL);
            assertEquals(defended, session.players().get(1).alive());
            assertTrue(session.statuses().find(session.players().get(2), CoreStatuses.POISONED).isPresent());
            session.selectedRoles().reactToAttacks();
            assertEquals(1, session.players().get(2).statuses().size());
        }
    }

    @Test void registrarSeesReversedRoleChangesButNotAllegianceChanges() {
        var session = session("registrar", "monk", "imp", "soldier");
        var target = session.players().get(1);
        PlayerTestAccess.setTeamOverride(target, Team.BAD);
        assertFalse(resolve(session, 0, "registrar_info", target(session, 1)).effects().observations().getFirst().mechanicalValue().booleanValue());
        session.roles().transform(target.id(), session.content().role("monk"));
        assertFalse(resolve(session, 0, "registrar_info", target(session, 1)).effects().observations().getFirst().mechanicalValue().booleanValue());
        session.roles().transform(target.id(), session.content().role("soldier"));
        session.roles().transform(target.id(), session.content().role("monk"));
        assertTrue(resolve(session, 0, "registrar_info", target(session, 1)).effects().observations().getFirst().mechanicalValue().booleanValue());
    }

    @Test void trackerCountsDistinctOriginalActorsIncludingSuppressedAndFakeSelections() {
        var session = session("tracker", "lunatic", "monk", "imp", "soldier");
        SessionTestAccess.beginLaterNight(session, 0);
        for (int index : List.of(0, 1, 2, 4)) {
            var actor = session.players().get(index);
            session.ledger().abilityDecision(session.factContext(), new AbilityDecisionRecord(actor.id(), UUID.randomUUID(), "test",
                AbilityDecisionRecord.DecisionKind.SELECTED, target(session, 4)));
        }
        var actor = session.players().get(2);
        session.ledger().abilityDecision(session.factContext(), new AbilityDecisionRecord(actor.id(), UUID.randomUUID(), "other",
            AbilityDecisionRecord.DecisionKind.SELECTED, target(session, 4)));
        assertEquals(3, resolve(session, 0, "tracker_info", target(session, 4)).effects().observations().getFirst().mechanicalValue().integerValue());
    }

    @Test void invalidSelfRedirectDoesNotConsumeAValidLaterRedirect() {
        var session = session("misdirector", "monk", "soldier", "imp");
        SessionTestAccess.beginLaterNight(session, 0);
        commit(session, new SelectedRoleState.Redirect(session.players().getFirst().id(), session.players().get(2).id(), session.players().get(1).id(), session.round()));
        var first = resolve(session, 1, "monk_protect", target(session, 2));
        assertEquals(session.players().get(2).id(), first.effects().protections().getFirst().target());
        var next = resolve(session, 3, "imp_kill", target(session, 2));
        assertTrue(next.successful());
        assertEquals(session.players().get(1).id(), next.effects().lethalAttempts().getFirst().target());
    }

    @Test void collectorIgnoresGrimoireAndReceivesMorningDeliveryOnlyOnce() {
        var session = session("collector", "registrar", "monk", "imp");
        apply(session, resolve(session, 0, "collector_copy", target(session, 1)));
        var recipient = session.players().get(1);
        var grimoire = new Observation(ObservationType.CUSTOM, recipient.id(), InformationSubject.none(), session.grimoire().snapshot(),
            session.grimoire().snapshot(), InformationRecipientPolicy.ALIVE_ONLY, 0, MatchPhase.NIGHT_RESOLUTION,
            "spy_grimoire", false, InformationProvenance.empty(), List.of(session.grimoire().snapshot()));
        session.information().deliverStored(grimoire);
        assertTrue(session.players().getFirst().knowledge().entries().isEmpty());
        var executionId = net.methanium.veiled.game.history.action.ActionExecutionId.create();
        var observation = new Observation(ObservationType.BOOLEAN_RESULT, recipient.id(), InformationSubject.player(session.players().get(2).id()),
            InformationValue.yesNo(true), InformationValue.yesNo(false), InformationRecipientPolicy.ALIVE_ONLY, 0,
            MatchPhase.NIGHT_RESOLUTION, "registrar_info", true, InformationProvenance.empty(), List.of(InformationValue.yesNo(true), InformationValue.yesNo(false)), executionId, 123)
            .withValidity(new net.methanium.veiled.game.knowledge.information.delivery.InformationValidity.SameLivingLife(
                net.methanium.veiled.game.mechanics.death.life.LifeBoundary.capture(recipient)));
        UUID delivery = UUID.randomUUID();
        session.information().deliverStoredOnce(delivery, observation);
        recipient.markDead();
        recipient.revive();
        session.information().deliverStoredOnce(delivery, observation);
        assertEquals(1, session.players().getFirst().knowledge().entries().size());
        assertEquals(InformationValue.yesNo(false), session.players().getFirst().knowledge().entries().getFirst().value());
        var copy = session.ledger().timeline().stream().map(fact -> fact.value())
            .filter(net.methanium.veiled.game.history.information.ObservationDeliveryRecord.class::isInstance)
            .map(net.methanium.veiled.game.history.information.ObservationDeliveryRecord.class::cast)
            .filter(record -> record.observation().observer().equals(session.players().getFirst().id())).findFirst().orElseThrow();
        assertEquals(executionId, copy.executionId());
        assertEquals(123, copy.generationFactId());
        assertInstanceOf(net.methanium.veiled.game.knowledge.information.delivery.InformationValidity.Always.class,
            copy.observation().validity());
    }

    @Test void pariahWithoutAnotherLivingRecipientReceivesTheSinglePayment() {
        var session = session("pariah", "imp");
        var pariah = session.players().getFirst();
        session.players().get(1).markDead();
        int before = session.itemSystems().wallets().balance(pariah.id());
        int paid = session.income().payForDay(pariah.id(), 1);
        assertEquals(before + paid, session.itemSystems().wallets().balance(pariah.id()));
        assertEquals(0, session.income().payForDay(pariah.id(), 1));
        assertTrue(session.selectedRoles().facts(DailyIncomeTransferRecord.class).isEmpty());
    }

    @Test void registrarAndTrackerLockedTargetsStillResolveAfterTheTargetDies() {
        for (String role : List.of("registrar", "tracker")) {
            var session = session(role, "monk", "imp", "soldier");
            SessionTestAccess.beginLaterNight(session, 0);
            var actor = session.players().getFirst();
            var ability = ability(actor, role + "_info");
            session.actions().select(actor.id(), ability.instanceId(), target(session, 1));
            session.actions().forceResolveNightDecisions();
            NightAdmissionTestAccess.lockAllAndSnapshot(session);
            session.players().get(1).markDead();
            var result = resolve(session, 0, role + "_info", target(session, 1));
            assertTrue(result.successful());
            assertEquals(1, result.effects().observations().size());
            session.resetAbilityUses(UseResetPolicy.EACH_NIGHT);
            assertEquals(role.equals("tracker"), ability.hasUses());
        }
    }

    @Test void aGoodRecruitKeepsAllegianceAfterBecomingAnInstigatorWithoutGainingAnEvilKill() {
        var session = session("apprentice", "monk", "imp", "soldier");
        apply(session, resolve(session, 0, "apprentice_choose", target(session, 1)));
        var recruit = session.players().getFirst();
        session.roles().transform(recruit.id(), session.content().role("imp"));
        SessionTestAccess.beginLaterNight(session, 0);
        var kill = ability(recruit, "imp_kill");
        assertEquals(Team.GOOD, recruit.effectiveTeam());
        assertEquals(NightDecisionState.NOT_APPLICABLE, session.actions().nightDecisionState(recruit, kill));
        assertFalse(resolve(session, 0, "imp_kill", target(session, 1)).successful());
    }

    @Test void registrarCannotRegainItsMatchUseThroughATransformationReversal() {
        var session = session("registrar", "monk", "imp", "soldier");
        var registrar = session.players().getFirst();
        SessionTestAccess.beginLaterNight(session, 0);
        var first = ability(registrar, "registrar_info");
        session.actions().select(registrar.id(), first.instanceId(), target(session, 1));
        session.actions().forceResolveNightDecisions();
        NightAdmissionTestAccess.lockAllAndSnapshot(session);
        session.roles().transform(registrar.id(), session.content().role("soldier"));
        session.roles().transform(registrar.id(), session.content().role("registrar"));
        SessionTestAccess.beginLaterNight(session, 1);
        assertEquals(NightDecisionState.NOT_APPLICABLE, session.actions().nightDecisionState(registrar, ability(registrar, "registrar_info")));
    }

    @Test void fakeChoicesCannotRecruitGoonOrEmitMechanicalAbilityEvents() {
        var session = session("lunatic", "goon", "tinkerer", "imp", "soldier");
        var lunatic = session.players().getFirst();
        session.selectedRoles().presentLunatic(lunatic, "imp");
        SessionTestAccess.beginLaterNight(session, 0);
        session.actions().select(lunatic.id(), ability(lunatic, "imp_kill").instanceId(), target(session, 1));
        session.actions().forceResolveNightDecisions();
        NightAdmissionTestAccess.lockAllAndSnapshot(session);
        assertEquals(Team.NEUTRAL, session.players().get(1).effectiveTeam());
        assertTrue(lunatic.statuses().isEmpty());
        var resolved = resolve(session, 0, "imp_kill", target(session, 2));
        assertTrue(new EffectResolver(session).apply(List.of(resolved), DeathCause.NIGHT_KILL).producedEvents().isEmpty());
        assertTrue(session.players().stream().allMatch(player -> player.alive()));
    }

}
