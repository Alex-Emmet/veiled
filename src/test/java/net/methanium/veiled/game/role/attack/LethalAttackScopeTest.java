package net.methanium.veiled.game.role.attack;

import net.methanium.veiled.game.mechanics.death.model.*;
import net.methanium.veiled.game.mechanics.death.rules.*;


import net.methanium.veiled.game.mechanics.death.model.DeathCause;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.mechanics.death.rules.LethalAttackScope;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;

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
