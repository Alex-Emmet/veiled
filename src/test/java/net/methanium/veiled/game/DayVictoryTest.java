package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.Team;

class DayVictoryTest {
    @BeforeEach
    void setup() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
    }

    @Test
    void slayerKillingLastInstigatorDuringFreeDayEndsGame() {
        GameSession session = TestSessionFactory.create(4);
        GamePlayer slayer = assign(session, 0, "slayer");
        GamePlayer imp = assign(session, 1, "imp");
        assign(session, 2, "chef");
        assign(session, 3, "washerwoman");
        AbilityInstance shot = new AbilityInstance(AbilityRegistry.get("slayer_shot"));
        slayer.abilities().add(shot);

        session.beginFreeDayForTesting(100);
        session.selectAbility(slayer.id(), shot.instanceId(), new AbilityTarget.PlayerTarget(imp.id()));

        assertFalse(imp.alive());
        assertNotNull(session.outcome());
        assertEquals(Team.GOOD, session.outcome().winningTeam());
    }

    @Test
    void virginExecutionDuringNominationEndsGame() {
        GameSession session = TestSessionFactory.create(4);
        GamePlayer virgin = assign(session, 0, "virgin");
        GamePlayer nominator = assign(session, 1, "washerwoman");
        assign(session, 2, "imp");
        assign(session, 3, "chef");
        virgin.abilities().add(new AbilityInstance(AbilityRegistry.get("virgin_trigger")));

        session.beginMeetingForTesting(100);
        session.beginMeetingDiscussion();
        session.nominate(nominator.id(), virgin.id());

        assertFalse(nominator.alive());
        assertNotNull(session.outcome());
        assertEquals(Team.BAD, session.outcome().winningTeam());
    }

    private static GamePlayer assign(GameSession session, int index, String roleId) {
        GamePlayer player = session.players().get(index);
        player.setRole(new RoleInstance(RoleRegistry.get(roleId)));
        return player;
    }
}
