package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.role.RoleRuleConfig;
import net.methanium.veiled.game.core.CoreMemoryKeys;
import net.methanium.veiled.game.death.AttackKind;
import net.methanium.veiled.game.DeathCause;
import net.methanium.veiled.game.death.DeathRecord;
import net.methanium.veiled.game.death.DeathSource;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.history.RoleSnapshot;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;

class HitmanTest {
    @Test
    void successorInheritsContractAndProgress() {
        var session = ExpandedRoleTestSupport.session("hitman", "scarlet_woman", "monk", "soldier", "spy", "imp");
        var successor = session.players().get(1);
        var expected = new net.methanium.veiled.game.core.HitmanContract(List.of("monk", "soldier"), Set.of("monk"));
        session.memory().set(CoreMemoryKeys.HITMAN_CONTRACT, expected);
        session.roles().transform(successor.id(), session.content().role("hitman"));
        assertEquals(expected, session.memory().get(CoreMemoryKeys.HITMAN_CONTRACT).orElseThrow());
    }

    @Test
    void progressNoticeIsSentWhenEnabled() {
        var session = session(true);
        var hitman = session.players().getFirst();
        var victim = session.players().get(1);
        session.memory().set(CoreMemoryKeys.HITMAN_CONTRACT,
            new net.methanium.veiled.game.core.HitmanContract(List.of("monk", "soldier"), Set.of()));

        var result = triggerDeath(session, hitman, victim);

        assertTrue(result.successful());
        assertEquals(1, result.effects().notices().size());
        assertEquals(hitman.id(), result.effects().notices().getFirst().recipient());
        var completed = result.effects().matchMemoryEffects().getFirst().value();
        var contract = (net.methanium.veiled.game.core.HitmanContract) completed;
        assertTrue(contract.completedRoleIds().contains("monk"));
    }

    @Test
    void progressNoticeIsSuppressedWhenDisabled() {
        var session = session(false);
        var hitman = session.players().getFirst();
        var victim = session.players().get(1);
        session.memory().set(CoreMemoryKeys.HITMAN_CONTRACT,
            new net.methanium.veiled.game.core.HitmanContract(List.of("monk", "soldier"), Set.of()));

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
            new net.methanium.veiled.game.core.HitmanContract(List.of("monk", "soldier"), Set.of("monk")));

        var result = triggerDeath(session, hitman, victim);

        assertTrue(result.effects().matchMemoryEffects().isEmpty());
    }

    private static GameSession session(boolean showProgress) {
        var rules = new java.util.LinkedHashMap<String, String>();
        rules.put("hitmanTargetListLength", "2");
        rules.put("hitmanPublicTargetList", "true");
        rules.put("hitmanShowProgress", Boolean.toString(showProgress));
        var config = new GameConfig(1, 1, 1, 1, 1, 1, 1, 5, 1, 5, 1, 1, 1.0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
            3, 3, 1, 5, 1.0, new RoleRuleConfig(Map.copyOf(rules)));
        return TestSessionFactory.createConfiguredRoles(config,
            "hitman", "monk", "soldier", "butler", "poisoner");
    }

    private static net.methanium.veiled.game.action.AbilityResolution triggerDeath(
            GameSession session, GamePlayer hitman, GamePlayer victim) {
        var victimRole = victim.role().definition();
        var death = new DeathRecord(victim.id(), DeathCause.NIGHT_KILL, session.round(),
            net.methanium.veiled.game.MatchPhase.NIGHT_RESOLUTION,
            List.of(new DeathSource(hitman.id(), "hitman_kill", AttackKind.DEMON_NIGHT_KILL,
                Team.BAD, RoleArchetype.INSTIGATOR)),
            new RoleSnapshot(victimRole.id(), victimRole.team(), victimRole.archetype()), 5, 4);
        return RoleAbilityTestSupport.resolve(session, hitman, "hitman_progress",
            new net.methanium.veiled.game.ability.AbilityTarget.NoTarget(), new GameEvent.PlayerDied(death));
    }
}
