package net.methanium.veiled.game.core;

import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.action.LethalAttempt;
import net.methanium.veiled.game.action.LethalPolicy;
import net.methanium.veiled.game.action.ResolutionAccumulator;
import net.methanium.veiled.game.action.StatusApplication;
import net.methanium.veiled.game.death.AttackKind;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.status.StatusLifetime;

/**
 * Centralized plague infection semantics.
 *
 * Burdeners and Accomplices die from infection instead of receiving the
 * PLAGUE_INFECTED status. If protection prevents the lethal attempt, they
 * survive and remain uninfected.
 */
final class PlagueInfection {
    private PlagueInfection() {}

    static boolean infectedBy(GameSession session, GamePlayer target, UUID source) {
        return session.statuses().find(target, CoreStatuses.PLAGUE_INFECTED, source).isPresent();
    }

    static void apply(ResolutionAccumulator effects, UUID source, GamePlayer target) {
        RoleArchetype archetype = target.role().definition().archetype();
        if (archetype == RoleArchetype.BURDENER || archetype == RoleArchetype.ACCOMPLICE) {
            effects.lethal(new LethalAttempt(source, target.id(), "plague_infection",
                AttackKind.SPECIAL, LethalPolicy.NORMAL));
            return;
        }
        effects.status(new StatusApplication(source, target.id(), CoreStatuses.PLAGUE_INFECTED, 0,
            new StatusLifetime.SourceDeath()));
    }
}
