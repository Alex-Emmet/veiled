package net.methanium.veiled.game.role.attack;

import net.methanium.veiled.game.mechanics.death.life.*;
import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.util.List;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext;
import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.mechanics.status.StatusLifetime;

class PlaguebearerInfectionTest {
    @Test
    void plaguebearerDeathRemovesItsInfections() {
        var session = ExpandedRoleTestSupport.session("plaguebearer", "monk", "soldier", "drunk", "spy", "imp");
        var plaguebearer = session.players().getFirst();
        var target = session.players().get(1);
        var result = ExpandedRoleTestSupport.resolve(session, 0, "plaguebearer_infect",
            ExpandedRoleTestSupport.target(session, 1));
        assertTrue(result.successful());
        var application = result.effects().statusApplications().getFirst();
        assertEquals(CoreStatuses.PLAGUE_INFECTED, application.status());
        assertInstanceOf(StatusLifetime.SourceDeath.class, application.lifetime());
        new net.methanium.veiled.game.mechanics.action.resolution.EffectResolver(session)
            .apply(List.of(result), net.methanium.veiled.game.mechanics.death.model.DeathCause.ABILITY);
        assertTrue(session.statuses().find(target, CoreStatuses.PLAGUE_INFECTED, plaguebearer.id()).isPresent());
        session.statuses().expireSourceDeath(plaguebearer.id());
        assertTrue(session.statuses().find(target, CoreStatuses.PLAGUE_INFECTED, plaguebearer.id()).isEmpty());
    }

    @Test
    void endedSourceLifeSuppressesStatusButNotTheSeparateLethalBranch() {
        var session = ExpandedRoleTestSupport.session("plaguebearer", "monk", "drunk", "imp");
        var owner = session.players().getFirst();
        var ability = ExpandedRoleTestSupport.ability(owner, "plaguebearer_infect");
        var life = net.methanium.veiled.game.mechanics.death.life.LifeBoundary.capture(owner);
        owner.markDead();
        owner.revive();
        var context = new net.methanium.veiled.game.mechanics.action.resolution.ResolutionContext(session, ability, null, life);
        var status = new net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator();
        var statusIntent = new net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent(owner.id(),
            ability.instanceId(), ExpandedRoleTestSupport.target(session, 1));
        assertTrue(ability.definition().effect().resolve(context, statusIntent, status));
        assertTrue(status.statusApplications().isEmpty());
        var lethal = new net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator();
        var lethalIntent = new net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent(owner.id(),
            ability.instanceId(), ExpandedRoleTestSupport.target(session, 2));
        assertTrue(ability.definition().effect().resolve(context, lethalIntent, lethal));
        assertEquals(1, lethal.lethalAttempts().size());
    }

    @Test
    void successorStartsNewPlagueSchedule() {
        var session = ExpandedRoleTestSupport.session("plaguebearer", "scarlet_woman", "monk", "soldier", "spy", "imp");
        SessionTestAccess.advanceRound(session);
        var successor = session.players().get(1);
        session.roles().transform(successor.id(), session.content().role("plaguebearer"));
        assertEquals(net.methanium.veiled.game.content.core.abilities.policy.PlagueSchedule.firstAvailableNightRound(session),
            successor.role().memory().get(net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys.PLAGUE_START_ROUND).orElseThrow());
    }

    @Test
    void directInfectionAppliesStatusToOrdinaryTarget() {
        var session = ExpandedRoleTestSupport.session("plaguebearer", "monk", "soldier", "drunk", "spy", "imp");

        var result = ExpandedRoleTestSupport.resolve(session, 0, "plaguebearer_infect", ExpandedRoleTestSupport.target(session, 1));

        assertTrue(result.successful());
        assertEquals(1, result.effects().statusApplications().size());
        assertEquals(session.players().get(1).id(), result.effects().statusApplications().getFirst().target());
        assertEquals(CoreStatuses.PLAGUE_INFECTED, result.effects().statusApplications().getFirst().status());
        assertTrue(result.effects().lethalAttempts().isEmpty());
    }

    @Test
    void directInfectionOnBurdenerProducesLethalOnly() {
        assertLethalOnly(3);
    }

    @Test
    void directInfectionOnAccompliceProducesLethalOnly() {
        assertLethalOnly(4);
    }

    @Test
    void protectedBurdenerSurvivesAndRemainsUninfected() {
        var session = ExpandedRoleTestSupport.session("plaguebearer", "monk", "soldier", "drunk", "spy", "imp");
        var plaguebearer = session.players().getFirst();
        var target = session.players().get(3);
        var result = ExpandedRoleTestSupport.resolve(session, 0, "plaguebearer_infect",
            ExpandedRoleTestSupport.target(session, 3));
        result.effects().protect(new net.methanium.veiled.game.mechanics.action.effect.life.ProtectionEffect(
            session.players().get(1).id(), target.id(), "test_protection"));

        new net.methanium.veiled.game.mechanics.action.resolution.EffectResolver(session)
            .apply(List.of(result), net.methanium.veiled.game.mechanics.death.model.DeathCause.NIGHT_KILL);

        assertTrue(target.alive());
        assertTrue(session.statuses().find(target, CoreStatuses.PLAGUE_INFECTED, plaguebearer.id()).isEmpty());
    }

    @Test
    void alreadyInfectedTargetIsRejectedServerSide() {
        var session = sessionWithInfectedTarget();
        var plaguebearer = session.players().getFirst();
        var target = session.players().get(1);

        var result = ExpandedRoleTestSupport.resolve(session, 0, "plaguebearer_infect", ExpandedRoleTestSupport.target(session, 1));

        assertFalse(result.successful());
        assertTrue(result.effects().statusApplications().isEmpty());
        assertTrue(result.effects().lethalAttempts().isEmpty());
    }

    @Test
    void targetSpecMarksAlreadyInfectedPlayersUnavailable() {
        var session = sessionWithInfectedTarget();
        var plaguebearer = session.players().getFirst();
        var target = session.players().get(1);
        var ability = ExpandedRoleTestSupport.ability(plaguebearer, "plaguebearer_infect");

        assertEquals(List.of("tooltip.veiled.target.already_plague_infected"),
            net.methanium.veiled.game.fixtures.RoleAbilityTestSupport.exclusions(session, plaguebearer, ability, target));
    }

    @Test
    void spreadRunsEveryEveningWithoutChainingOrDuplicating() {
        var session = sessionWithDeterministicSpread();
        var plaguebearer = session.players().getFirst();
        // Seats 1 (monk) and 3 (drunk) are infected; their neighbor sets share seat 2.
        infect(session, plaguebearer, session.players().get(1));
        infect(session, plaguebearer, session.players().get(3));

        var result = ExpandedRoleTestSupport.trigger(session, 0, "plaguebearer_spread", new GameEvent.EveningStarted(0));

        assertTrue(result.successful());
        var targets = result.effects().statusApplications().stream().map(application -> application.target()).toList();
        assertEquals(2, targets.size());
        assertTrue(targets.contains(session.players().get(0).id()));
        assertTrue(targets.contains(session.players().get(2).id()));
        // Accomplice neighbor receives a lethal attempt instead of the infection status.
        assertTrue(result.effects().statusApplications().stream().noneMatch(application ->
            application.target().equals(session.players().get(4).id())));
        assertEquals(1, result.effects().lethalAttempts().stream().filter(attempt ->
            attempt.target().equals(session.players().get(4).id())
                && attempt.abilityId().equals("plague_infection")).count());
        // Already infected players receive no second application, and nobody chains within the same evening.
        assertTrue(targets.stream().noneMatch(target -> target.equals(session.players().get(1).id())
            || target.equals(session.players().get(3).id())));
        assertEquals(2, result.effects().statusApplications().size());
    }

    private static void assertLethalOnly(int seat) {
        var session = ExpandedRoleTestSupport.session("plaguebearer", "monk", "soldier", "drunk", "spy", "imp");
        var target = session.players().get(seat);

        var result = ExpandedRoleTestSupport.resolve(session, 0, "plaguebearer_infect", ExpandedRoleTestSupport.target(session, seat));

        assertTrue(result.successful());
        assertTrue(result.effects().statusApplications().stream().noneMatch(application ->
            application.target().equals(target.id())
                && application.status().equals(CoreStatuses.PLAGUE_INFECTED)));
        assertEquals(1, result.effects().lethalAttempts().stream().filter(attempt ->
            attempt.target().equals(target.id()) && attempt.abilityId().equals("plague_infection")).count());
    }

    private static GameSession sessionWithInfectedTarget() {
        var session = ExpandedRoleTestSupport.session("plaguebearer", "monk", "soldier", "drunk", "spy", "imp");
        infect(session, session.players().getFirst(), session.players().get(1));
        return session;
    }

    private static GameSession sessionWithDeterministicSpread() {
        var b = TestSessionFactory.fastConfig();
        b.setRoleRule("plagueInfectionInterval", "0");
        b.setRoleRule("plagueSpreadBothDirections", "true");
        var config = b.build();
        var session = TestSessionFactory.createConfiguredRoles(config,
            "plaguebearer", "monk", "soldier", "drunk", "spy", "imp");
        for (var player : session.players()) ExpandedRoleTestSupport.assign(session, player, player.role().definition());
        return session;
    }

    private static void infect(GameSession session, GamePlayer plaguebearer, GamePlayer target) {
        TestSessionFactory.applyStatus(session, new net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication(
            plaguebearer.id(), target.id(), CoreStatuses.PLAGUE_INFECTED, 0, new StatusLifetime.SourceDeath()));
    }
}
