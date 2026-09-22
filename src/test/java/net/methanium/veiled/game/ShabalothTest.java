package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.action.ResolutionAccumulator;
import net.methanium.veiled.game.action.ResolutionContext;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.role.RoleRegistry;

class ShabalothTest {
    @BeforeEach
    void setup() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
    }

    @Test
    void killTargetsBothSelectedPlayers() {
        GameSession session = TestSessionFactory.create(3);
        var shabaloth = session.players().getFirst();
        shabaloth.setRole(new RoleInstance(RoleRegistry.get("shabaloth")));
        for (var player : session.players().subList(1, 3)) {
            player.setRole(new RoleInstance(RoleRegistry.get("washerwoman")));
        }
        var ability = new AbilityInstance(AbilityRegistry.get("shabaloth_kill"));
        shabaloth.abilities().add(ability);
        var targets = session.players().subList(1, 3).stream().map(player -> player.id()).toList();
        var intent = new AbilityIntent(shabaloth.id(), ability.instanceId(), new AbilityTarget.PlayerListTarget(targets));
        var effects = new ResolutionAccumulator();

        assertTrue(ability.definition().effect().resolve(new ResolutionContext(session, ability, null), intent, effects));
        assertEquals(2, effects.lethalAttempts().size());
    }
}
