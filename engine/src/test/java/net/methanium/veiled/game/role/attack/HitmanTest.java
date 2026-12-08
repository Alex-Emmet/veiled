package net.methanium.veiled.game.role.attack;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.fixtures.RoleAbilityTestSupport;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.model.GameConfigBuilder;
import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;
import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.death.model.DeathRequest;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.mechanics.death.model.DeathSource;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.mechanics.event.GameEvents;
import net.methanium.veiled.game.history.role.RoleSnapshot;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.mechanics.resolution.ResolutionStatus;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.mechanics.status.StatusLifetime;

class HitmanTest {
    @Test
    void successorInheritsContractAndProgress() {
        var session = ExpandedRoleTestSupport.session("hitman", "scarlet_woman", "monk", "soldier", "spy", "imp");
        var successor = session.players().get(1);
        var expected = new net.methanium.veiled.game.content.core.roles.state.HitmanContract(List.of("monk", "soldier"), Set.of("monk"));
        session.memory().set(CoreMemoryKeys.HITMAN_CONTRACT, expected);
        session.roles().transform(successor.id(), session.content().role("hitman"));
        assertEquals(expected, session.memory().get(CoreMemoryKeys.HITMAN_CONTRACT).orElseThrow());
    }

    @Test
    void progressNoticeIsSentWhenEnabled() {
        var session = session(true);
        var hitman = session.players().getFirst();
        var victim = session.players().get(1);
        configureEmptyContract(session);

        var result = triggerDeath(session, hitman, victim);

        assertTrue(result.successful());
        assertEquals(1, result.effects().notices().size());
        assertEquals(hitman.id(), result.effects().notices().getFirst().recipient());
        var completed = ((net.methanium.veiled.game.mechanics.action.effect.memory.MatchMemoryEffect.Merge<?>)
            result.effects().matchMemoryEffects().getFirst()).value();
        var contract = (net.methanium.veiled.game.content.core.roles.state.HitmanContract) completed;
        assertTrue(contract.completedRoleIds().contains("monk"));
    }

    @Test
    void progressNoticeIsSuppressedWhenDisabled() {
        var session = session(false);
        var hitman = session.players().getFirst();
        var victim = session.players().get(1);
        configureEmptyContract(session);

        var result = triggerDeath(session, hitman, victim);

        assertTrue(result.effects().notices().isEmpty());
        assertEquals(1, result.effects().matchMemoryEffects().size());
    }

    @Test
    void completedContractRolesAreNotCompletedTwice() {
        var session = session(true);
        var hitman = session.players().getFirst();
        var victim = session.players().get(1);
        session.memory().set(CoreMemoryKeys.HITMAN_CONTRACT,
            new net.methanium.veiled.game.content.core.roles.state.HitmanContract(List.of("monk", "soldier"), Set.of("monk")));

        var result = triggerDeath(session, hitman, victim);

        assertTrue(result.effects().matchMemoryEffects().isEmpty());
    }

    @Test
    void deathBatchesTrackMultipleContractRolesAndKeepUnlimitedUses() {
        var session = session(true);
        var hitman = session.players().getFirst();
        var monk = session.players().get(1);
        var soldier = session.players().get(2);
        configureEmptyContract(session);

        var progress = hitman.abilities().stream()
            .filter(ability -> ability.definition().id().equals("hitman_progress"))
            .findFirst()
            .orElseThrow();
        assertEquals(-1, progress.usesRemaining());

        dispatchDeaths(session, death(session, monk, DeathCause.EXECUTION));
        assertEquals(Set.of("monk"), session.memory().get(CoreMemoryKeys.HITMAN_CONTRACT)
            .orElseThrow().completedRoleIds());

        dispatchDeaths(session, death(session, soldier, DeathCause.ABILITY));
        assertEquals(Set.of("monk", "soldier"), session.memory().get(CoreMemoryKeys.HITMAN_CONTRACT)
            .orElseThrow().completedRoleIds());
        assertEquals(-1, progress.usesRemaining());
    }

    @Test
    void unrelatedDeathDoesNotBlockLaterContractProgress() {
        var session = session(true);
        var hitman = session.players().getFirst();
        var unrelated = session.players().get(3);
        var monk = session.players().get(1);
        configureEmptyContract(session);

        dispatchDeaths(session, death(session, unrelated, DeathCause.ABILITY));
        dispatchDeaths(session, death(session, monk, DeathCause.EXECUTION));

        assertEquals(Set.of("monk"), session.memory().get(CoreMemoryKeys.HITMAN_CONTRACT)
            .orElseThrow().completedRoleIds());
    }

    @Test
    void simultaneousContractDeathsCompleteBothEntries() {
        var session = session(true);
        var monk = session.players().get(1);
        var soldier = session.players().get(2);
        configureEmptyContract(session);

        var deaths = session.deaths().resolve(List.of(
            new DeathRequest(monk.id(), DeathCause.ABILITY, List.of(), false),
            DeathRequest.execution(soldier.id(), new net.methanium.veiled.game.history.life.ExecutionOrigin(0, 0, null), false)
        ));
        dispatchDeaths(session, deaths.toArray(DeathRecord[]::new));

        assertEquals(Set.of("monk", "soldier"), session.memory().get(CoreMemoryKeys.HITMAN_CONTRACT)
            .orElseThrow().completedRoleIds());
    }

    @Test
    void deadHitmanRetainsContractProgress() {
        var session = session(true);
        var hitman = session.players().getFirst();
        var monk = session.players().get(1);
        configureEmptyContract(session);
        var deaths = session.deaths().resolve(List.of(
            new DeathRequest(hitman.id(), DeathCause.ABILITY, List.of(), false),
            new DeathRequest(monk.id(), DeathCause.ABILITY, List.of(), false)
        ));

        dispatchDeaths(session, deaths.toArray(DeathRecord[]::new));

        assertEquals(Set.of("monk"), session.memory().get(CoreMemoryKeys.HITMAN_CONTRACT)
            .orElseThrow().completedRoleIds());
    }

    @Test
    void devouredHitmanProgressesButCannotWin() {
        var session = session(true);
        var hitman = session.players().getFirst();
        var monk = session.players().get(1);
        session.memory().set(CoreMemoryKeys.HITMAN_CONTRACT,
            new net.methanium.veiled.game.content.core.roles.state.HitmanContract(List.of("monk"), Set.of()));
        TestSessionFactory.applyStatus(session, new StatusApplication(
            session.players().getLast().id(), hitman.id(), CoreStatuses.DEVOURED, 0,
            new StatusLifetime.SourceDeath()));

        dispatchDeaths(session, death(session, monk, DeathCause.ABILITY));

        assertEquals(Set.of("monk"), session.memory().get(CoreMemoryKeys.HITMAN_CONTRACT)
            .orElseThrow().completedRoleIds());
        assertTrue(session.winConditions().evaluate().isEmpty());
    }

    @Test
    void completingFinalContractEntryAwardsHitmanVictory() {
        var session = session(true);
        var monk = session.players().get(1);
        session.memory().set(CoreMemoryKeys.HITMAN_CONTRACT,
            new net.methanium.veiled.game.content.core.roles.state.HitmanContract(List.of("monk"), Set.of()));

        dispatchDeaths(session, death(session, monk, DeathCause.ABILITY));

        assertEquals(Team.BAD, session.winConditions().evaluate().orElseThrow().winningTeam());
    }

    private static GameSession session(boolean showProgress) {
        GameConfigBuilder b = TestSessionFactory.fastConfig();
        b.setRoleRule("hitmanTargetListLength", "2");
        b.setRoleRule("hitmanPublicTargetList", "true");
        b.setRoleRule("hitmanShowProgress", Boolean.toString(showProgress));
        GameSession session = TestSessionFactory.createConfiguredRoles(b.build(),
            "hitman", "monk", "soldier", "butler", "poisoner");
        for (GamePlayer player : session.players()) {
            for (String abilityId : player.role().definition().abilityIds()) {
                PlayerTestAccess.addAbility(player, session.newAbilityInstance(player, session.content().ability(abilityId)));
            }
        }
        return session;
    }

    private static net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution triggerDeath(
            GameSession session, GamePlayer hitman, GamePlayer victim) {
        var victimRole = victim.role().definition();
        var death = new DeathRecord(victim.id(), DeathCause.NIGHT_KILL, session.round(),
            net.methanium.veiled.game.session.state.MatchPhase.NIGHT_RESOLUTION,
            List.of(new DeathSource(hitman.id(), "hitman_kill", AttackKind.DEMON_NIGHT_KILL,
                Team.BAD, RoleArchetype.INSTIGATOR)),
            new RoleSnapshot(victimRole.id(), victimRole.team(), victimRole.archetype()), 5, 4);
        return RoleAbilityTestSupport.resolve(session, hitman, "hitman_progress",
            new net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.NoTarget(),
            new GameEvent.DeathsFinalized(List.of(death)));
    }

    private static DeathRecord death(GameSession session, GamePlayer victim, DeathCause cause) {
        return session.deaths().resolve(victim.id(), cause);
    }

    private static void dispatchDeaths(GameSession session, DeathRecord... deaths) {
        session.resolution().enqueueBatch(GameEvents.forDeaths(List.of(deaths)));
        session.resolution().pump();

        assertEquals(ResolutionStatus.STABLE, session.resolution().status());
    }
    private static void configureEmptyContract(GameSession session) {
        session.memory().set(CoreMemoryKeys.HITMAN_CONTRACT,
            new net.methanium.veiled.game.content.core.roles.state.HitmanContract(List.of("monk", "soldier"), Set.of()));
    }

}
