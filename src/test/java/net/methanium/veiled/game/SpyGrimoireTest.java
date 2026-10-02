package net.methanium.veiled.game;

import net.methanium.veiled.game.information.InformationSubject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.core.CoreStatuses;
import net.methanium.veiled.game.death.AttackKind;
import net.methanium.veiled.game.history.NightLethalAttemptRecord;
import net.methanium.veiled.game.history.NightProtectionRecord;
import net.methanium.veiled.game.history.NightStatusApplicationRecord;
import net.methanium.veiled.game.information.GrimoireEntry;
import net.methanium.veiled.game.information.GrimoireInformationDomains;
import net.methanium.veiled.game.information.GrimoireMark;
import net.methanium.veiled.game.information.InformationRecipientPolicy;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.action.ObservationRequest;
import net.methanium.veiled.game.information.ObservationType;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.status.StatusRegistry;
import net.methanium.veiled.game.action.StatusApplication;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.role.Team;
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
        session.advanceRound();
        var players = session.playersBySeat();
        var monk = players.getFirst();
        var imp = players.get(1);
        var target = players.get(2);
        var monkAbility = new AbilityInstance(AbilityRegistry.get("monk_protect"));
        var impAbility = new AbilityInstance(AbilityRegistry.get("imp_kill"));
        session.ledger().protection(new NightProtectionRecord(session.round(), 1, monk.id(),
            monkAbility.instanceId(), "monk_protect", target.id(),
            net.methanium.veiled.game.death.LethalAttackScope.INSTIGATOR_NIGHT_KILL));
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
        session.advanceRound();
        var players = session.playersBySeat();
        var poisoner = players.getFirst();
        var actualTarget = players.get(1);
        var alternativeTarget = players.get(2);
        var ability = new AbilityInstance(AbilityRegistry.get("poisoner_poison"));
        poisoner.abilities().add(ability);
        session.grimoire().captureNightOpportunities();
        session.statuses().apply(new StatusApplication(poisoner.id(), actualTarget.id(),
            StatusRegistry.POISONED, 1), new net.methanium.veiled.game.action.EffectProvenance(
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
        session.advanceRound();
        var poisoner = session.playersBySeat().getFirst();
        poisoner.abilities().add(new AbilityInstance(AbilityRegistry.get("poisoner_poison")));
        session.grimoire().captureNightOpportunities();

        List<InformationValue> candidates = session.grimoire()
            .plausibleSnapshots(session.grimoire().snapshot());

        assertTrue(candidates.stream().anyMatch(candidate -> candidate.grimoire().stream()
            .anyMatch(entry -> entry.marks().contains(GrimoireMark.status("poisoned")))));
    }

    @Test
    void monkCanHavePlausibleAlternativeProtectionTarget() {
        GameSession session = configuredSession("monk", "washerwoman", "washerwoman", "washerwoman");
        session.advanceRound();
        var players = session.playersBySeat();
        var monk = players.getFirst();
        var ability = new AbilityInstance(AbilityRegistry.get("monk_protect"));
        monk.abilities().add(ability);
        session.grimoire().captureNightOpportunities();
        session.ledger().protection(new NightProtectionRecord(session.round(), 1, monk.id(),
            ability.instanceId(), "monk_protect", players.get(1).id(),
            net.methanium.veiled.game.death.LethalAttackScope.INSTIGATOR_NIGHT_KILL));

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

    private static GameSession configuredSession(String... roles) {
        GameSession session = TestSessionFactory.create(roles.length);
        var players = session.playersBySeat();
        for (int index = 0; index < roles.length; index++) {
            players.get(index).setRole(new RoleInstance(RoleRegistry.get(roles[index])));
        }
        return session;
    }

    private static GrimoireEntry entryFor(InformationValue value, java.util.UUID player) {
        return value.grimoire().stream().filter(entry -> entry.player().equals(player)).findFirst().orElseThrow();
    }
}
