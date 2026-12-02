package net.methanium.veiled.game.information;

import net.methanium.veiled.game.mechanics.death.life.*;

import net.methanium.veiled.game.knowledge.information.domain.*;
import net.methanium.veiled.game.knowledge.information.publicmodel.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.mechanics.ability.policy.AbilityExecutionMode;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;

class PublicInformationDomainTest {
    @Test
    void deadRegisteredRolesExcludeObserversUniqueRoleEvenWithSpyInPool() {
        var session = restrictedSession("undertaker", "spy", "chef", "poisoner", "imp");
        var observer = session.players().getFirst();
        var target = session.players().get(1);
        target.markDead();
        SessionTestAccess.advanceRound(session);
        session.ledger().execution(net.methanium.veiled.game.history.life.ExecutionRecord.successful(
            session.round(), 100, target.id(), null, 1L, 1L));
        var request = resolve(session, 0, "undertaker_info", new AbilityTarget.NoTarget()).effects().observations().getFirst();
        var values = request.domain().validatedCandidates(session, request);
        assertFalse(values.contains(InformationValue.role("undertaker")));
        assertTrue(values.contains(InformationValue.role("spy")));
        assertTrue(PublicInformationDomains.possibleRegisteredRole(observer.id(), target.id(), true)
            .candidates(session, null).contains(InformationValue.role("undertaker")));
    }

    @Test
    void livingRavenkeeperTargetCanRegisterAsObserverOnlyThroughSpy() {
        var session = restrictedSession("ravenkeeper", "spy", "chef", "poisoner", "imp");
        var observer = session.players().getFirst();
        var target = session.players().get(1);
        assertTrue(PublicInformationDomains.possibleRegisteredRole(observer.id(), target.id(), true)
            .candidates(session, null).contains(InformationValue.role("ravenkeeper")));
        var noSpy = restrictedSession("ravenkeeper", "monk", "chef", "poisoner", "imp");
        assertFalse(PublicInformationDomains.possibleRegisteredRole(noSpy.players().getFirst().id(), noSpy.players().get(1).id(), true)
            .candidates(noSpy, null).contains(InformationValue.role("ravenkeeper")));
    }

    @Test
    void repeatedJugglerGuessesRespectJointRoleAndSpyUniqueness() {
        for (boolean spyPossible : List.of(false, true)) {
            var session = restrictedSession("juggler", "monk", "chef", spyPossible ? "spy" : "poisoner", "imp");
            var observer = session.players().getFirst();
            var guesses = List.of(new net.methanium.veiled.game.mechanics.ability.target.PlayerRoleGuess(session.players().get(1).id(), "juggler"),
                new net.methanium.veiled.game.mechanics.ability.target.PlayerRoleGuess(session.players().get(2).id(), "juggler"));
            observer.role().memory().set(net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys.JUGGLER_SUBMISSION,
                new net.methanium.veiled.game.content.core.abilities.information.JugglerInformation.Submission(guesses,
                    net.methanium.veiled.game.mechanics.death.life.LifeBoundary.capture(observer), false));
            ability(observer, "juggler_result").setExecutionMode(AbilityExecutionMode.DUD);
            var request = resolve(session, 0, "juggler_result", new AbilityTarget.NoTarget()).effects().observations().getFirst();
            assertEquals(spyPossible ? List.of(InformationValue.integer(0), InformationValue.integer(1))
                : List.of(InformationValue.integer(0)), request.domain().validatedCandidates(session, request));
        }
    }

    @Test
    void sagePairsRequireALivingPossibleKillerButAllowDeadDecoys() {
        var session = restrictedSession("sage", "monk", "chef", "poisoner", "imp");
        var observer = session.players().getFirst();
        session.players().get(1).markDead();
        session.players().get(2).markDead();
        var values = PublicInformationDomains.sagePairs(observer.id()).candidates(session, null);
        assertFalse(values.contains(InformationValue.players(pair(session, 1, 2).players())));
        assertTrue(values.contains(InformationValue.players(pair(session, 1, 4).players())));
    }

    @Test
    void nightwatchmanCanInformBadSuccessorWithoutRequiringTwoStartingInstigators() {
        var session = restrictedSession("nightwatchman", "poisoner", "imp", "monk", "chef");
        session.players().get(2).markDead();
        session.roles().transform(session.players().get(1).id(), session.content().role("imp"));
        var recipient = session.players().get(1);
        assertTrue(new PublicWorldQuery(session, recipient.id()).possible());
        ability(session.players().getFirst(), "nightwatchman_info").setExecutionMode(AbilityExecutionMode.DUD);
        var request = resolve(session, 0, "nightwatchman_info", target(session, 1)).effects().observations().getFirst();
        var values = request.domain().validatedCandidates(session, request);
        assertTrue(values.contains(InformationValue.player(session.players().getFirst().id())));
        assertFalse(values.contains(InformationValue.player(session.players().get(2).id())));
        session.information().resolve(request.forcedUnreliable(), net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming.IMMEDIATE, "nightwatchman_info");
        assertEquals(1, recipient.knowledge().entries().size());
    }

    @Test
    void playerReadingsRespectKnownBadTeamAndRegistrationSemantics() {
        var session = restrictedSession("spy", "poisoner", "imp", "monk", "chef");
        var observer = session.players().getFirst();
        var poisoner = session.players().get(1).id();
        var imp = session.players().get(2).id();
        assertFalse(PublicInformationDomains.steward(observer.id()).candidates(session, null)
            .contains(InformationValue.player(poisoner)));
        assertTrue(PublicInformationDomains.knight(observer.id()).candidates(session, null).stream()
            .noneMatch(value -> value.players().contains(imp)));
        assertTrue(PublicInformationDomains.noble(observer.id()).candidates(session, null).stream()
            .noneMatch(value -> value.players().containsAll(List.of(poisoner, imp))));
    }

    @Test
    void chambermaidCannotInventFirstNightSelectionsWithoutAvailableActiveRoles() {
        var session = restrictedSession("chambermaid", "monk", "chef", "spy", "imp");
        var request = resolve(session, 0, "chambermaid_info", pair(session, 1, 2)).effects().observations().getFirst();
        assertEquals(List.of(InformationValue.integer(0)), request.domain().validatedCandidates(session, request));
    }

    @Test
    void dysfunctionalNightwatchmanCannotNameKnownBadTeammateAsNightwatchman() {
        var session = session("nightwatchman", "poisoner", "imp", "monk", "chef");
        var recipient = session.players().get(1);
        ability(session.players().getFirst(), "nightwatchman_info").setExecutionMode(AbilityExecutionMode.DUD);
        var result = resolve(session, 0, "nightwatchman_info", target(session, 1));
        assertEquals(1, result.effects().observations().size());
        var request = result.effects().observations().getFirst();
        assertEquals(recipient.id(), request.observer());
        assertTrue(result.effects().unreliableInformationForced());
        for (var value : request.domain().validatedCandidates(session, request)) {
            assertEquals(Team.GOOD, session.player(value.player()).role().definition().team());
        }
    }

    @Test
    void grandmotherCannotClaimHerUniqueKnownRoleForAnotherPlayer() {
        var session = restrictedSession("grandmother", "monk", "chef", "poisoner", "imp");
        var result = resolve(session, 0, "grandmother_setup", new AbilityTarget.NoTarget());
        var request = result.effects().observations().getFirst();
        var values = request.domain().validatedCandidates(session, request);
        assertTrue(values.stream().noneMatch(value -> value.playerRoles().getFirst().roleId().equals("grandmother")));
        assertTrue(values.stream().noneMatch(value -> value.playerRoles().getFirst().player().equals(request.observer())));
    }

    @Test
    void candidateReadingRequiresARegistrationWitnessAndPreservesNoMatch() {
        var session = restrictedSession("washerwoman", "monk", "chef", "poisoner", "imp");
        var observer = session.players().getFirst();
        var request = resolve(session, 0, "washerwoman_info", new AbilityTarget.NoTarget()).effects().observations().getFirst();
        for (var value : request.domain().validatedCandidates(session, request)) {
            assertFalse(value.candidateRole().noMatchingRegistration());
            if (value.candidateRole().roleId().equals("washerwoman")) assertTrue(value.candidateRole().players().contains(observer.id()));
        }
        var noBurdeners = PublicInformationDomains.candidateRole(observer.id(), RoleArchetype.BURDENER);
        assertEquals(List.of(InformationValue.candidateNoMatch()), noBurdeners.candidates(session, null));
    }

    @Test
    void dreamerPairCannotUseObserversUniqueRoleAsItsOnlyPossibleTargetIdentity() {
        var base = session("dreamer", "monk", "imp");
        var session = restrict(base, Set.of("dreamer", "monk", "imp", "poisoner", "soldier", "slayer"));
        var request = resolve(session, 0, "dreamer_info", target(session, 1)).effects().observations().getFirst();
        var values = request.domain().validatedCandidates(session, request);
        assertFalse(values.contains(InformationValue.roles(List.of("dreamer", "poisoner"))));
        assertTrue(values.contains(InformationValue.roles(List.of("monk", "imp"))));
    }

    @Test
    void lookoutTripleRequiresAPossibleTrueTargetRole() {
        var base = session("lookout", "monk", "imp");
        var session = restrict(base, Set.of("lookout", "monk", "imp", "butler", "spy", "soldier", "slayer"));
        var request = resolve(session, 0, "lookout_info", target(session, 1)).effects().observations().getFirst();
        var values = request.domain().validatedCandidates(session, request);
        assertFalse(values.contains(InformationValue.roles(List.of("lookout", "butler", "spy"))));
        assertTrue(values.contains(InformationValue.roles(List.of("lookout", "monk", "imp"))));
    }

    @Test
    void drunkWorldUsesApparentIdentity() {
        var session = session("drunk", "monk", "chef", "poisoner", "imp");
        var observer = session.players().getFirst();
        observer.role().setApparentDefinition(session.content().role("town_crier"));
        assertFalse(new PublicWorldQuery(session, observer.id()).role(observer.id(), role -> role.id().equals("drunk")).possible());
        assertTrue(new PublicWorldQuery(session, observer.id()).possible());
    }

    private static GameSession restrictedSession(String... roles) {
        var base = session(roles);
        var pool = new java.util.HashSet<>(List.of(roles));
        pool.addAll(Set.of("soldier", "slayer"));
        return restrict(base, pool);
    }

    private static GameSession restrict(GameSession base, Set<String> pool) {
        var session = TestSessionFactory.create(base.matchId(), base.config(), base.rosterConfiguration().withPossibleRoleIds(pool),
            base.playersBySeat().stream().map(net.methanium.veiled.game.participant.player.GamePlayer::id).toList(), base.map(), base.roster());
        session.playersBySeat().forEach(player -> assign(session, player, base.player(player.id()).role().definition()));
        return session;
    }
}
