package net.methanium.veiled.game.core;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.DeathCause;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.death.AttackKind;
import net.methanium.veiled.game.death.DeathRecord;
import net.methanium.veiled.game.death.DeathSource;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;

class InstigatorSuccessionRulesTest {
    @Test
    void onlyInstigatorSelfSuccessionAbilitiesAreExcluded() {
        UUID imp = UUID.randomUUID();
        assertTrue(isSelfDeath(imp, imp, "imp_kill"));
        assertTrue(isSelfDeath(imp, imp, "greater_imp_kill"));
        assertFalse(isSelfDeath(UUID.randomUUID(), imp, "imp_kill"));
        assertFalse(isSelfDeath(imp, imp, "ability_kill"));
    }

    private static boolean isSelfDeath(UUID victim, UUID actor, String abilityId) {
        DeathRecord death = new DeathRecord(victim, DeathCause.NIGHT_KILL, 1,
            MatchPhase.NIGHT_RESOLUTION, List.of(new DeathSource(actor, abilityId,
                AttackKind.DEMON_NIGHT_KILL, Team.BAD, RoleArchetype.INSTIGATOR)));
        return InstigatorSuccessionRules.isSelfSuccessionDeath(death);
    }
}
