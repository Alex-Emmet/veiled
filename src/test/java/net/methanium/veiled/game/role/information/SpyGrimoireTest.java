package net.methanium.veiled.game.role.information;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.mechanics.death.model.*;
import net.methanium.veiled.game.mechanics.death.rules.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.domain.*;
import net.methanium.veiled.game.knowledge.information.grimoire.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import net.methanium.veiled.game.knowledge.information.value.InformationSubject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;
import java.util.Set;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.history.life.NightLethalAttemptRecord;
import net.methanium.veiled.game.history.life.NightProtectionRecord;
import net.methanium.veiled.game.history.life.NightStatusApplicationRecord;
import net.methanium.veiled.game.knowledge.information.grimoire.GrimoireEntry;
import net.methanium.veiled.game.knowledge.information.domain.GrimoireInformationDomains;
import net.methanium.veiled.game.knowledge.information.grimoire.GrimoireMark;
import net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.mechanics.status.StatusRegistry;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.content.role.definition.Team;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SpyGrimoireTest {
    @BeforeEach
    void initializeContent() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
    }

    @Test
    void canonicalSnapshotUsesActualRolesAndNightFacts() {
        GameSession session = configuredSession("monk", "imp", "washerwoman", "washerwoman");
        SessionTestAccess.advanceRound(session);
        var players = session.playersBySeat();
        var monk = players.getFirst();
        var imp = players.get(1);
        var target = players.get(2);
        var monkAbility = new AbilityInstance(AbilityRegistry.get("monk_protect"));
        var impAbility = new AbilityInstance(AbilityRegistry.get("imp_kill"));
        session.ledger().protection(new NightProtectionRecord(session.round(), 1, monk.id(),
            monkAbility.instanceId(), "monk_protect", target.id(),
            net.methanium.veiled.game.mechanics.death.rules.LethalAttackScope.INSTIGATOR_NIGHT_KILL));
        session.ledger().lethalAttempt(new NightLethalAttemptRecord(session.round(), 1, imp.id(),
            impAbility.instanceId(), "imp_kill", target.id(), AttackKind.DEMON_NIGHT_KILL,
            Team.BAD, imp.role().definition().archetype()));

        InformationValue truth = session.grimoire().snapshot();
        GrimoireEntry entry = entryFor(truth, target.id());

        assertTrue(entry.marks().contains(GrimoireMark.protectedPlayer()));
        assertTrue(entry.marks().contains(GrimoireMark.murderTarget()));
        for (GrimoireEntry candidate : truth.grimoire()) {
            var actual = session.player(candidate.player()).role().definition();
            assertEquals(actual.id(), candidate.roleId());
            assertEquals(actual.team().name(), candidate.team());
            assertEquals(actual.archetype().name(), candidate.archetype());
            assertEquals(session.player(candidate.player()).alive(), candidate.alive());
        }
    }

    @Test
    void poisonedCandidatesChangeMarksWithoutChangingIdentity() {
        GameSession session = configuredSession("poisoner", "washerwoman", "washerwoman", "washerwoman");
        SessionTestAccess.advanceRound(session);
        var players = session.playersBySeat();
        var poisoner = players.getFirst();
        var actualTarget = players.get(1);
        var alternativeTarget = players.get(2);
        var ability = new AbilityInstance(AbilityRegistry.get("poisoner_poison"));
        PlayerTestAccess.addAbility(poisoner, ability);
        session.grimoire().captureNightOpportunities();
        session.statuses().apply(new StatusApplication(poisoner.id(), actualTarget.id(),
            StatusRegistry.POISONED, 1), new net.methanium.veiled.game.mechanics.action.resolution.EffectProvenance(
                poisoner.id(), ability.instanceId(), "poisoner_poison"));
        session.ledger().statusApplication(new NightStatusApplicationRecord(session.round(), 2,
            poisoner.id(), ability.instanceId(), "poisoner_poison", actualTarget.id(), CoreStatuses.POISONED.id()));

        InformationValue truth = session.grimoire().snapshot();
        var request = ObservationRequest.modifiable(poisoner.id(), new InformationSubject.None(), ObservationType.CUSTOM, truth,
            InformationRecipientPolicy.ALIVE_ONLY, GrimoireInformationDomains.plausibleSnapshot());
        List<InformationValue> candidates = request.domain().validatedCandidates(session, request);

        assertTrue(candidates.contains(truth));
        assertTrue(candidates.stream().anyMatch(candidate ->
            entryFor(candidate, alternativeTarget.id()).marks().contains(GrimoireMark.status("poisoned"))
                && entryFor(candidate, actualTarget.id()).marks().stream()
                    .noneMatch(mark -> mark.equals(GrimoireMark.status("poisoned")))));
        for (InformationValue candidate : candidates) {
            for (GrimoireEntry entry : candidate.grimoire()) {
                var actual = session.player(entry.player()).role().definition();
                assertEquals(actual.id(), entry.roleId());
                assertEquals(actual.team().name(), entry.team());
                assertEquals(actual.archetype().name(), entry.archetype());
                assertEquals(session.player(entry.player()).alive(), entry.alive());
            }
        }
    }

    @Test
    void unusedPoisonerStillHasPlausibleTargets() {
        GameSession session = configuredSession("poisoner", "washerwoman", "washerwoman", "washerwoman");
        SessionTestAccess.advanceRound(session);
        var poisoner = session.playersBySeat().getFirst();
        PlayerTestAccess.addAbility(poisoner, new AbilityInstance(AbilityRegistry.get("poisoner_poison")));
        session.grimoire().captureNightOpportunities();

        List<InformationValue> candidates = session.grimoire()
            .plausibleSnapshots(session.grimoire().snapshot());

        assertTrue(candidates.stream().anyMatch(candidate -> candidate.grimoire().stream()
            .anyMatch(entry -> entry.marks().contains(GrimoireMark.status("poisoned")))));
    }

    @Test
    void monkCanHavePlausibleAlternativeProtectionTarget() {
        GameSession session = configuredSession("monk", "washerwoman", "washerwoman", "washerwoman");
        SessionTestAccess.advanceRound(session);
        var players = session.playersBySeat();
        var monk = players.getFirst();
        var ability = new AbilityInstance(AbilityRegistry.get("monk_protect"));
        PlayerTestAccess.addAbility(monk, ability);
        session.grimoire().captureNightOpportunities();
        session.ledger().protection(new NightProtectionRecord(session.round(), 1, monk.id(),
            ability.instanceId(), "monk_protect", players.get(1).id(),
            net.methanium.veiled.game.mechanics.death.rules.LethalAttackScope.INSTIGATOR_NIGHT_KILL));

        List<InformationValue> candidates = session.grimoire()
            .plausibleSnapshots(session.grimoire().snapshot());

        assertTrue(candidates.contains(session.grimoire().snapshot()));
        assertTrue(candidates.stream().anyMatch(candidate ->
            entryFor(candidate, players.get(2).id()).marks().contains(GrimoireMark.protectedPlayer())));
    }

    @Test
    void poisonedSpyCandidatesPreserveOwnRoleAndVaryOtherIdentities() {
        GameSession session = TestSessionFactory.createConfiguredRoles("spy", "imp", "washerwoman", "monk");
        var spy = session.playersBySeat().getFirst();
        var truth = session.grimoire().snapshot();
        var request = ObservationRequest.modifiable(spy.id(), new InformationSubject.None(), ObservationType.CUSTOM, truth,
            InformationRecipientPolicy.ALIVE_ONLY, GrimoireInformationDomains.plausibleSnapshot());
        var candidates = request.domain().validatedUnreliableCandidates(session, request);

        assertTrue(candidates.stream().allMatch(candidate -> entryFor(candidate, spy.id()).roleId().equals("spy")));
        assertTrue(session.playersBySeat().stream().filter(player -> !player.id().equals(spy.id())).anyMatch(player -> {
            String actual = player.role().definition().id();
            return candidates.stream().anyMatch(candidate -> !entryFor(candidate, player.id()).roleId().equals(actual));
        }));
        Set<String> actualRoles = truth.grimoire().stream().map(GrimoireEntry::roleId)
            .collect(java.util.stream.Collectors.toSet());
        assertTrue(candidates.stream().anyMatch(candidate -> {
            Set<String> candidateRoles = candidate.grimoire().stream().map(GrimoireEntry::roleId)
                .collect(java.util.stream.Collectors.toSet());
            return !candidateRoles.equals(actualRoles);
        }));
    }

    @Test
    void poisonedSpyCandidatesPreserveKnownBadTeamArchetypes() {
        var session = TestSessionFactory.createConfiguredRoles("spy", "poisoner", "imp", "monk", "chef");
        var spy = session.playersBySeat().getFirst();
        for (var candidate : spyCandidates(session, spy.id())) {
            for (var known : session.playersBySeat()) {
                if (known.role().definition().team() != Team.BAD) continue;
                var entry = entryFor(candidate, known.id());
                assertEquals(Team.BAD.name(), entry.team());
                assertEquals(known.role().definition().archetype().name(), entry.archetype());
            }
        }
    }

    @Test
    void poisonedSpyNeverShowsKnownAbsentSafeClaimRole() {
        var session = TestSessionFactory.createConfiguredRoles("spy", "poisoner", "imp", "monk", "chef");
        var spy = session.playersBySeat().getFirst();
        for (String source : List.of("instigator_safe_claims", "snitch_safe_claims")) {
            spy.knowledge().add(new net.methanium.veiled.game.knowledge.information.delivery.KnowledgeEntry(ObservationType.ROLE_ABSENT,
                InformationSubject.none(), InformationValue.roles(List.of("soldier", "slayer")), source, 0, MatchPhase.STARTING));
        }
        for (var candidate : spyCandidates(session, spy.id())) {
            assertFalse(candidate.grimoire().stream().anyMatch(entry -> Set.of("soldier", "slayer").contains(entry.roleId())));
        }
    }

    @Test
    void poisonedSpyNeverShowsMarkWithoutPlausibleSourceRole() {
        var session = ExpandedRoleTestSupport.session("spy", "poisoner", "imp", "monk", "chef");
        SessionTestAccess.advanceRound(session);
        session.grimoire().captureNightOpportunities();
        var poisoner = session.players().get(1);
        var poison = ExpandedRoleTestSupport.ability(poisoner, "poisoner_poison");
        session.statuses().apply(new StatusApplication(poisoner.id(), session.players().getLast().id(), CoreStatuses.POISONED, 1),
            new net.methanium.veiled.game.mechanics.action.resolution.EffectProvenance(poisoner.id(), poison.instanceId(), "poisoner_poison"));
        session.ledger().statusApplication(new NightStatusApplicationRecord(session.round(), 2,
            poisoner.id(), poison.instanceId(), "poisoner_poison", session.players().getLast().id(), CoreStatuses.POISONED.id()));
        var monk = session.players().get(3);
        var imp = session.players().get(2);
        session.ledger().protection(new NightProtectionRecord(session.round(), 2, monk.id(),
            ExpandedRoleTestSupport.ability(monk, "monk_protect").instanceId(), "monk_protect", session.players().getLast().id(),
            net.methanium.veiled.game.mechanics.death.rules.LethalAttackScope.INSTIGATOR_NIGHT_KILL));
        session.ledger().lethalAttempt(new NightLethalAttemptRecord(session.round(), 2, imp.id(),
            ExpandedRoleTestSupport.ability(imp, "imp_kill").instanceId(), "imp_kill", session.players().getLast().id(),
            AttackKind.DEMON_NIGHT_KILL, Team.BAD, imp.role().definition().archetype()));
        for (var candidate : spyCandidates(session, session.players().getFirst().id())) {
            for (var mark : List.of(GrimoireMark.status("poisoned"), GrimoireMark.protectedPlayer(), GrimoireMark.murderTarget())) {
                assertEquals(1, candidate.grimoire().stream().flatMap(entry -> entry.marks().stream()).filter(mark::equals).count());
            }
            if (candidate.grimoire().stream().anyMatch(entry -> entry.marks().contains(GrimoireMark.status("poisoned")))) {
                assertTrue(candidate.grimoire().stream().anyMatch(entry -> entry.roleId().equals("poisoner") || entry.roleId().equals("adder")));
            }
            assertEquals("poisoner", entryFor(candidate, poisoner.id()).roleId());
            assertEquals("imp", entryFor(candidate, session.players().get(2).id()).roleId());
            assertEquals("monk", entryFor(candidate, session.players().get(3).id()).roleId());
            for (var entry : candidate.grimoire()) {
                var role = session.content().role(entry.roleId());
                assertEquals(role.team().name(), entry.team());
                assertEquals(role.archetype().name(), entry.archetype());
                assertEquals(session.player(entry.player()).alive(), entry.alive());
            }
        }
    }

    @Test
    void firstNightCandidatesIncludeJointMonkChefSwap() {
        var session = TestSessionFactory.createConfiguredRoles("spy", "imp", "monk", "chef");
        var spy = session.players().getFirst();
        assertTrue(spyCandidates(session, spy.id()).stream().anyMatch(value ->
            entryFor(value, session.players().get(2).id()).roleId().equals("chef")
                && entryFor(value, session.players().get(3).id()).roleId().equals("monk")));
    }

    @Test
    void candidatesRemainPossibleAfterBadTeammateSucceedsInstigator() {
        var session = TestSessionFactory.createConfiguredRoles("spy", "imp", "poisoner", "monk", "chef");
        session.players().get(1).markDead();
        session.roles().transform(session.players().get(2).id(), session.content().role("imp"));
        var candidates = spyCandidates(session, session.players().getFirst().id());
        assertTrue(candidates.size() > 1);
        assertTrue(candidates.stream().allMatch(value ->
            entryFor(value, session.players().get(2).id()).archetype().equals("INSTIGATOR")));
    }

    @Test
    void singletonSpyDomainReturnsTruth() {
        var base = TestSessionFactory.createConfiguredRoles("spy", "imp", "monk", "chef");
        var configuration = base.rosterConfiguration().withPossibleRoleIds(Set.of("spy", "imp", "monk", "chef", "soldier", "slayer"));
        var session = TestSessionFactory.create(base.matchId(), base.config(), configuration,
            base.playersBySeat().stream().map(net.methanium.veiled.game.participant.player.GamePlayer::id).toList(), base.map(), base.roster());
        session.playersBySeat().forEach(player -> PlayerTestAccess.setRole(player, new RoleInstance(base.player(player.id()).role().definition())));
        SessionTestAccess.advanceRound(session);
        var spy = session.players().getFirst();
        spy.knowledge().add(new net.methanium.veiled.game.knowledge.information.delivery.KnowledgeEntry(ObservationType.ROLE_ABSENT,
            InformationSubject.none(), InformationValue.roles(List.of("soldier", "slayer")), "snitch_safe_claims", 0, MatchPhase.STARTING));
        var truth = session.grimoire().snapshot();
        assertEquals(List.of(truth), spyCandidates(session, spy.id()));
        var request = ObservationRequest.modifiable(spy.id(), InformationSubject.none(), ObservationType.CUSTOM, truth,
            InformationRecipientPolicy.ALIVE_ONLY, GrimoireInformationDomains.plausibleSnapshot()).forcedUnreliable();
        session.information().resolve(request, net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming.IMMEDIATE, "spy_grimoire");
        assertEquals(truth, spy.knowledge().entries().getLast().value());
    }

    private static List<InformationValue> spyCandidates(GameSession session, java.util.UUID observer) {
        var request = ObservationRequest.modifiable(observer, InformationSubject.none(), ObservationType.CUSTOM,
            session.grimoire().snapshot(), InformationRecipientPolicy.ALIVE_ONLY, GrimoireInformationDomains.plausibleSnapshot());
        return request.domain().validatedUnreliableCandidates(session, request);
    }

    private static GameSession configuredSession(String... roles) {
        GameSession session = TestSessionFactory.create(roles.length);
        var players = session.playersBySeat();
        for (int index = 0; index < roles.length; index++) {
            PlayerTestAccess.setRole(players.get(index), new RoleInstance(RoleRegistry.get(roles[index])));
        }
        return session;
    }

    private static GrimoireEntry entryFor(InformationValue value, java.util.UUID player) {
        return value.grimoire().stream().filter(entry -> entry.player().equals(player)).findFirst().orElseThrow();
    }
}
