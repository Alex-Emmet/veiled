package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.action.LethalAttempt;
import net.methanium.veiled.game.action.LethalPolicy;
import net.methanium.veiled.game.death.AttackKind;
import net.methanium.veiled.game.death.LethalAttackScope;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;

class LethalAttackScopeTest {
    @Test
    void scopesDistinguishInstigatorAndOtherEvilNightKills() {
        var badSource = new LethalAttempt.SourceRole("imp", Team.BAD, RoleArchetype.INSTIGATOR);
        var evilSpecial = new LethalAttempt(UUID.randomUUID(), UUID.randomUUID(), "assassin_kill",
            AttackKind.SPECIAL, LethalPolicy.NORMAL, badSource);
        var goodSpecial = new LethalAttempt(UUID.randomUUID(), UUID.randomUUID(), "slayer_shot",
            AttackKind.SPECIAL, LethalPolicy.NORMAL,
            new LethalAttempt.SourceRole("slayer", Team.GOOD, RoleArchetype.VILLAGER));
        var demon = new LethalAttempt(UUID.randomUUID(), UUID.randomUUID(), "imp_kill",
            AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL, badSource);

        assertTrue(LethalAttackScope.EVIL_NIGHT_KILL.matches(DeathCause.NIGHT_KILL, evilSpecial));
        assertFalse(LethalAttackScope.INSTIGATOR_NIGHT_KILL.matches(DeathCause.NIGHT_KILL, evilSpecial));
        assertFalse(LethalAttackScope.EVIL_NIGHT_KILL.matches(DeathCause.NIGHT_KILL, goodSpecial));
        assertTrue(LethalAttackScope.INSTIGATOR_NIGHT_KILL.matches(DeathCause.NIGHT_KILL, demon));
        assertFalse(LethalAttackScope.NIGHT_KILL.matches(DeathCause.ABILITY, demon));
    }
}
