package net.methanium.veiled.game.mechanics.action.eligibility;

import net.methanium.veiled.game.content.core.roles.state.HarbingerCommitments;
import net.methanium.veiled.game.content.role.synergy.RoleCapabilities;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailabilityContext;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityNature;
import net.methanium.veiled.game.mechanics.action.intent.NightSelection;
import net.methanium.veiled.game.mechanics.status.StatusFlag;
import net.methanium.veiled.game.session.state.GameSession;

public final class ActionAdmissionEligibility {
    private ActionAdmissionEligibility() {}

    public static boolean allowed(GameSession session, NightSelection selection) {
        var actor = session.player(selection.intent().actorId());
        var ability = selection.ability();
        return selection.nightCycle() == session.round() && actor.roleGeneration() == selection.roleGeneration()
            && actor.lifeRevision() == selection.lifeRevision() && actor.abilities().contains(ability)
            && switch (ability.definition().ownerLifePolicy()) {
                case ALIVE_ONLY -> actor.alive();
                case DEAD_ONLY -> !actor.alive();
                case ALIVE_OR_DEAD -> true;
                case ON_DEATH_ONLY -> false;
            }
            && ability.hasUses() && session.selectedRoles().grantAvailable(ability)
            && !session.statuses().hasFlag(actor, StatusFlag.BLOCK_ACTIVE_ABILITIES)
            && !HarbingerCommitments.replacedNightAttack(session, actor, ability)
            && (ability.nature() == AbilityNature.APPARENT || RoleCapabilities.teamAllows(actor, ability))
            && ability.definition().availabilityRule().available(new AbilityAvailabilityContext(session, actor, ability, null));
    }
}
