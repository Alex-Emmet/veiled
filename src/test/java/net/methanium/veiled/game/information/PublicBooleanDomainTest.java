package net.methanium.veiled.game.information;

import net.methanium.veiled.game.mechanics.meeting.HandStateService;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.knowledge.information.domain.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.fixtures.FakeMatchHost;

import net.methanium.veiled.server.match.*;

import static net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.mechanics.ability.policy.AbilityExecutionMode;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;

class PublicBooleanDomainTest {
    @Test
    void threePlayerFortuneTellerCannotReceiveImpossibleNo() {
        var session = session("fortune_teller", "monk", "imp");
        var actor = session.players().getFirst();
        session.effects().apply(List.of(resolve(session, 0, "fortune_teller_setup", new AbilityTarget.NoTarget())), DeathCause.ABILITY);
        var domain = PublicBooleanDomains.fortuneTeller(actor.id(), pair(session, 1, 2).players());
        assertEquals(List.of(InformationValue.yesNo(true)), domain.candidates(session, null));
        for (var mode : List.of(AbilityExecutionMode.NORMAL, AbilityExecutionMode.DUD)) {
            var ability = ability(actor, "fortune_teller_info");
            ability.resetUses();
            ability.setExecutionMode(mode);
            assertReading(resolve(session, 0, "fortune_teller_info", pair(session, 1, 2)), true);
        }
    }

    @Test
    void noNominationsOrYesVotesMakesHistoryReadingsUnambiguous() {
        for (String role : List.of("town_crier", "flowergirl")) {
            var session = session(role, "monk", "chef", "imp", "poisoner");
            SessionTestAccess.advanceRound(session);
            var actor = session.players().getFirst();
            ability(actor, role + "_info").setExecutionMode(AbilityExecutionMode.DUD);
            assertReading(resolve(session, 0, role + "_info", new AbilityTarget.NoTarget()), false);
        }
    }

    @Test
    void seamstressPairCoveringAllOtherPlayersRespectsRosterTeams() {
        var session = restrictedSession("seamstress", "monk", "imp");
        var actor = session.players().getFirst();
        var domain = PublicBooleanDomains.sameTeam(actor.id(), session.players().get(1).id(), session.players().get(2).id());
        assertEquals(List.of(InformationValue.yesNo(false)), domain.candidates(session, null));
        ability(actor, "seamstress_info").setExecutionMode(AbilityExecutionMode.DUD);
        assertReading(resolve(session, 0, "seamstress_info", pair(session, 1, 2)), false);
    }

    @Test
    void everyoneElseActingForcesHistoryResultWithoutRegistrationAlternatives() {
        for (String role : List.of("town_crier", "flowergirl")) {
            var session = restrictedSession(role, "monk", "chef", "imp", "poisoner");
            var actor = session.players().getFirst();
            var subjects = session.players().stream().skip(1)
                .map(player -> new PublicBooleanDomains.HistoricalSubject(player.id(), true)).toList();
            var archetype = role.equals("town_crier") ? net.methanium.veiled.game.content.role.definition.RoleArchetype.ACCOMPLICE
                : net.methanium.veiled.game.content.role.definition.RoleArchetype.INSTIGATOR;
            var domain = PublicBooleanDomains.anyRegistration(actor.id(), subjects, archetype);
            assertEquals(List.of(InformationValue.yesNo(true)), domain.candidates(session, null), role);
        }
    }

    @Test
    void historicalRegistrationUsesLifeAtTheEventInsteadOfLifeAtReading() {
        var session = restrictedSession("town_crier", "monk", "chef", "imp", "spy");
        var actor = session.players().getFirst();
        var subjects = session.players().stream().skip(1)
            .map(player -> new PublicBooleanDomains.HistoricalSubject(player.id(), true)).toList();
        session.players().stream().skip(1).forEach(player -> player.markDead());
        var domain = PublicBooleanDomains.anyRegistration(actor.id(), subjects,
            net.methanium.veiled.game.content.role.definition.RoleArchetype.ACCOMPLICE);
        assertEquals(List.of(InformationValue.yesNo(false), InformationValue.yesNo(true)), domain.candidates(session, null));
        var deadSubjects = subjects.stream().map(subject -> new PublicBooleanDomains.HistoricalSubject(subject.player(), false)).toList();
        assertEquals(List.of(InformationValue.yesNo(true)), PublicBooleanDomains.anyRegistration(actor.id(), deadSubjects,
            net.methanium.veiled.game.content.role.definition.RoleArchetype.ACCOMPLICE).candidates(session, null));
    }

    @Test
    void coronerCannotInventGoodNightKillsWithoutAnEligibleGoodRole() {
        var session = restrictedSession("coroner", "monk", "chef", "imp", "poisoner");
        SessionTestAccess.beginLaterNight(session, 0);
        session.forceCloseNightSelection();
        var actor = session.players().getFirst();
        ability(actor, "coroner_info").setExecutionMode(AbilityExecutionMode.DUD);
        assertReading(resolve(session, 0, "coroner_info", new AbilityTarget.NoTarget()), false);
        session.deaths().resolve(session.players().get(2).id(), DeathCause.NIGHT_KILL);
        ability(actor, "coroner_info").resetUses();
        assertReading(resolve(session, 0, "coroner_info", new AbilityTarget.NoTarget()), false);
    }

    @Test
    void coronerCannotDenyGoodContributionWhenBadCapacityCannotExplainTheDeaths() {
        var session = restrictedSession("coroner", "grandmother", "monk", "imp", "poisoner");
        SessionTestAccess.beginLaterNight(session, 0);
        session.forceCloseNightSelection();
        session.players().get(1).role().memory().set(net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys.GRANDMOTHER_LINKED_PLAYER,
            session.players().get(2).id());
        session.applyAbilityResolutions(List.of(resolve(session, 3, "imp_kill", target(session, 2))), DeathCause.NIGHT_KILL);
        assertEquals(2, session.ledger().deathsTonight(session.round()).size());
        var actor = session.players().getFirst();
        ability(actor, "coroner_info").setExecutionMode(AbilityExecutionMode.DUD);
        assertReading(resolve(session, 0, "coroner_info", new AbilityTarget.NoTarget()), true);
    }

    private static void assertReading(net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution result, boolean truth) {
        assertEquals(1, result.effects().observations().size());
        var request = result.effects().observations().getFirst();
        assertEquals(InformationValue.yesNo(truth), request.mechanicalValue());
    }

    private static GameSession restrictedSession(String... roles) {
        var base = session(roles);
        var pool = new java.util.HashSet<>(List.of(roles));
        pool.addAll(List.of("soldier", "slayer", "virgin"));
        var players = new java.util.LinkedHashMap<java.util.UUID, net.methanium.veiled.game.participant.player.GamePlayer>();
        base.players().forEach(player -> players.put(player.id(), player));
        var session = new GameSession(base.matchId(), new FakeMatchHost(), base.config(),
            base.rosterConfiguration().withPossibleRoleIds(pool), base.map(), players, base.roster(), 0,
            new net.methanium.veiled.game.mechanics.meeting.HandStateService(), new net.methanium.veiled.debug.InMemoryMatchAuditStore(), base.content());
        session.players().forEach(player -> assign(session, player, player.role().definition()));
        return session;
    }
}
