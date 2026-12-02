package net.methanium.veiled.game.win;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.content.role.definition.Team;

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
        PlayerTestAccess.addAbility(slayer, shot);

        SessionTestAccess.beginFreeDay(session, 100);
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
        PlayerTestAccess.addAbility(virgin, new AbilityInstance(AbilityRegistry.get("virgin_trigger")));

        SessionTestAccess.beginMeeting(session, 100);
        session.beginMeetingDiscussion();
        session.nominate(nominator.id(), virgin.id());

        assertFalse(nominator.alive());
        assertNotNull(session.outcome());
        assertEquals(Team.BAD, session.outcome().winningTeam());
    }

    private static GamePlayer assign(GameSession session, int index, String roleId) {
        GamePlayer player = session.players().get(index);
        PlayerTestAccess.setRole(player, new RoleInstance(RoleRegistry.get(roleId)));
        return player;
    }
}
