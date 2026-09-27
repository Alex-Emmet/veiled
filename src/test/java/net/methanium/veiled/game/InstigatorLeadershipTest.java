package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import net.methanium.veiled.game.core.InstigatorLeadership;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.role.RoleRegistry;
import org.junit.jupiter.api.Test;

class InstigatorLeadershipTest {
    @Test void startingLeaderIsFirstInstigatorBySeatOrder() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
        var session = TestSessionFactory.create(2);
        var first = session.players().get(0);
        var second = session.players().get(1);
        first.setRole(new RoleInstance(RoleRegistry.get("imp")));
        second.setRole(new RoleInstance(RoleRegistry.get("greater_imp")));
        assertEquals(first.id(), InstigatorLeadership.startingLeader(session).orElseThrow().id());
        assertTrue(InstigatorLeadership.isStartingLeader(session, first.id()));
        assertFalse(InstigatorLeadership.isStartingLeader(session, second.id()));
    }
}
