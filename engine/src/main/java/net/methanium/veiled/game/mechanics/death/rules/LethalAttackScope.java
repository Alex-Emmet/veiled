package net.methanium.veiled.game.mechanics.death.rules;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.content.role.definition.Team;

public enum LethalAttackScope {
    ANY {
        @Override public boolean matches(DeathCause cause, LethalAttempt attempt) { return true; }
    },
    NIGHT_KILL {
        @Override public boolean matches(DeathCause cause, LethalAttempt attempt) {
            return cause == DeathCause.NIGHT_KILL;
        }
    },
    EVIL_NIGHT_KILL {
        @Override public boolean matches(DeathCause cause, LethalAttempt attempt) {
            return cause == DeathCause.NIGHT_KILL && attempt.sourceRole() != null
                && attempt.sourceRole().team() == Team.BAD;
        }
    },
    INSTIGATOR_NIGHT_KILL {
        @Override public boolean matches(DeathCause cause, LethalAttempt attempt) {
            return cause == DeathCause.NIGHT_KILL && attempt.attackKind() == AttackKind.DEMON_NIGHT_KILL;
        }
    };

    public abstract boolean matches(DeathCause cause, LethalAttempt attempt);
}
