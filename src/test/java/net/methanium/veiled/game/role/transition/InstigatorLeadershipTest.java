package net.methanium.veiled.game.role.transition;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import net.methanium.veiled.game.content.core.roles.policies.InstigatorLeadership;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import org.junit.jupiter.api.Test;

class InstigatorLeadershipTest {
    @Test void startingLeaderIsFirstInstigatorBySeatOrder() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
        var session = TestSessionFactory.create(2);
        var first = session.players().get(0);
        var second = session.players().get(1);
        PlayerTestAccess.setRole(first, new RoleInstance(RoleRegistry.get("imp")));
        PlayerTestAccess.setRole(second, new RoleInstance(RoleRegistry.get("greater_imp")));
        assertEquals(first.id(), InstigatorLeadership.startingLeader(session).orElseThrow().id());
        assertTrue(InstigatorLeadership.isStartingLeader(session, first.id()));
        assertFalse(InstigatorLeadership.isStartingLeader(session, second.id()));
    }

    @Test void eachStartingInstigatorReceivesDisjointSafeClaims() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
        var base = TestSessionFactory.createConfiguredRoles(
            "shabaloth", "po", "washerwoman", "monk", "empath", "fortune_teller");
        var configuration = base.rosterConfiguration().withPossibleRoleIds(java.util.Set.of(
            "shabaloth", "po", "washerwoman", "monk", "empath", "fortune_teller", "poisoner", "chef", "soldier", "slayer", "undertaker"));
        var session = TestSessionFactory.create(base.matchId(), base.config(), configuration,
            base.playersBySeat().stream().map(net.methanium.veiled.game.participant.player.GamePlayer::id).toList(), base.map(), base.roster());
        session.start();

        var leader = InstigatorLeadership.startingLeader(session).orElseThrow();
        var otherInstigator = session.players().stream()
            .filter(player -> player.role().definition().archetype()
                == net.methanium.veiled.game.content.role.definition.RoleArchetype.INSTIGATOR)
            .filter(player -> !player.id().equals(leader.id())).findFirst().orElseThrow();
        var firstBundle = claims(leader);
        var secondBundle = claims(otherInstigator);
        assertEquals(2, firstBundle.size());
        assertEquals(2, secondBundle.size());
        assertTrue(java.util.Collections.disjoint(firstBundle, secondBundle));
    }

    private static java.util.List<String> claims(net.methanium.veiled.game.participant.player.GamePlayer player) {
        return player.knowledge().entries().stream().filter(entry -> entry.source().equals("instigator_safe_claims"))
            .findFirst().orElseThrow().value().roleIds();
    }
}
