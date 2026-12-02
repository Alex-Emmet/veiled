package net.methanium.veiled.game.content.core.abilities.action;

import net.methanium.veiled.game.mechanics.death.life.*;
import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.core.CoreStatuses;

import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.mechanics.status.StatusLifetime;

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

    static void apply(ResolutionAccumulator effects, UUID source, GamePlayer target,
            net.methanium.veiled.game.mechanics.death.life.LifeBoundary sourceLife, GamePlayer sourcePlayer) {
        RoleArchetype archetype = target.role().definition().archetype();
        if (archetype == RoleArchetype.BURDENER || archetype == RoleArchetype.ACCOMPLICE) {
            effects.lethal(new LethalAttempt(source, target.id(), "plague_infection",
                AttackKind.SPECIAL, LethalPolicy.NORMAL));
            return;
        }
        if (!sourceLife.sameLivingLife(sourcePlayer)) return;
        effects.status(new StatusApplication(source, target.id(), CoreStatuses.PLAGUE_INFECTED, 0,
            new StatusLifetime.SourceDeath()));
    }
}
