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
import net.methanium.veiled.game.production.ProductionMemoryKeys;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.role.RoleRegistry;

class PoTest {
    @BeforeEach
    void setup() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
    }

    @Test
    void chargeThenKillThreeTargets() {
        GameSession session = TestSessionFactory.create(4);
        var po = session.players().getFirst();
        po.setRole(new RoleInstance(RoleRegistry.get("po")));
        for (var player : session.players().subList(1, 4)) {
            player.setRole(new RoleInstance(RoleRegistry.get("washerwoman")));
        }
        var ability = new AbilityInstance(AbilityRegistry.get("po_kill"));
        po.abilities().add(ability);
        var intent = new AbilityIntent(po.id(), ability.instanceId(), new AbilityTarget.PlayerListTarget(List.of()));

        var charge = new ResolutionAccumulator();
        assertTrue(ability.definition().effect().resolve(new ResolutionContext(session, ability, null), intent, charge));
        assertTrue(ability.memory().get(ProductionMemoryKeys.PO_CHARGED).orElse(false));

        var targets = session.players().subList(1, 4).stream().map(player -> player.id()).toList();
        intent = new AbilityIntent(po.id(), ability.instanceId(), new AbilityTarget.PlayerListTarget(targets));
        var kill = new ResolutionAccumulator();
        assertTrue(ability.definition().effect().resolve(new ResolutionContext(session, ability, null), intent, kill));

        assertEquals(3, kill.lethalAttempts().size());
        assertEquals(false, ability.memory().get(ProductionMemoryKeys.PO_CHARGED).orElse(true));
    }
}
