package net.methanium.veiled.game.action;

import java.util.UUID;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ability.*;

/** Provenance captured when input is accepted, before any selection effects. */
public record NightSelection(UUID selectionId, AbilityIntent intent, AbilityInstance ability,
        int nightCycle, int roleGeneration, long lifeRevision, TargetSpec targetSpec) {
    public boolean eligible(GameSession session) {
        var actor = session.player(intent.actorId());
        return nightCycle == session.round() && actor.roleGeneration() == roleGeneration
            && actor.lifeRevision() == lifeRevision && actor.abilities().contains(ability)
            && switch (ability.definition().ownerLifePolicy()) {
                case ALIVE_ONLY -> actor.alive();
                case DEAD_ONLY -> !actor.alive();
                case ALIVE_OR_DEAD -> true;
                case ON_DEATH_ONLY -> false;
            }
            && ability.hasUses() && session.selectedRoles().grantAvailable(ability)
            && !session.statuses().hasFlag(actor, net.methanium.veiled.game.status.StatusFlag.BLOCK_ACTIVE_ABILITIES)
            && !net.methanium.veiled.game.core.CoreProposedCommitments.replacedNightAttack(session, actor, ability)
            && (ability.nature() == AbilityNature.APPARENT
                || net.methanium.veiled.game.role.synergy.RoleCapabilities.teamAllows(actor, ability))
            && ability.definition().availabilityRule().available(new AbilityAvailabilityContext(session, actor, ability, null));
    }

    public LockedNightAction lock(GameSession session) {
        return new LockedNightAction(intent.actorId(), ability, intent, null, nightCycle, nightCycle,
            roleGeneration, session.ledger().latestFactId(), targetSpec, this);
    }
}
