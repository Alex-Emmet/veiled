package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.action.ResolutionAccumulator;
import net.methanium.veiled.game.action.ResolutionContext;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.death.DeathRecord;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.role.RoleRegistry;

class InstigatorSuccessionTest {
    @BeforeEach
    void setup() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
    }

    @Test
    void impSuccessionTransformsLivingAccomplice() {
        GameSession session = TestSessionFactory.create(3);
        var imp = session.players().getFirst();
        var accomplice = session.players().get(1);
        imp.setRole(new RoleInstance(RoleRegistry.get("imp")));
        accomplice.setRole(new RoleInstance(RoleRegistry.get("poisoner")));
        var ability = new AbilityInstance(AbilityRegistry.get("imp_succession"));
        imp.abilities().add(ability);

        var effects = new ResolutionAccumulator();
        var effect = ability.definition().effect().resolve(
            new ResolutionContext(session, ability, new GameEvent.PlayerDied(
                new DeathRecord(imp.id(), DeathCause.NIGHT_KILL, 1, MatchPhase.NIGHT_RESOLUTION, List.of()))),
            new AbilityIntent(imp.id(), ability.instanceId(), new net.methanium.veiled.game.ability.AbilityTarget.NoTarget()),
            effects
        );

        assertEquals(true, effect);
        assertEquals(1, effects.transformations().size());
        assertEquals(accomplice.id(), effects.transformations().getFirst().target());
        assertEquals("imp", effects.transformations().getFirst().newRoleId());
    }
}
