package net.methanium.veiled.game;

import static net.methanium.veiled.game.ExpandedRoleTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.ability.AbilityExecutionMode;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.information.*;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;

class PublicInformationDomainTest {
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
            base.playersBySeat().stream().map(net.methanium.veiled.game.player.GamePlayer::id).toList(), base.map(), base.roster());
        session.playersBySeat().forEach(player -> assign(session, player, base.player(player.id()).role().definition()));
        return session;
    }
}
