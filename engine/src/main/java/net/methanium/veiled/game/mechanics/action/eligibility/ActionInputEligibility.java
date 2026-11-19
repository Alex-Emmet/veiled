package net.methanium.veiled.game.mechanics.action.eligibility;

import net.methanium.veiled.game.content.core.roles.state.HarbingerCommitments;
import net.methanium.veiled.game.content.role.synergy.RoleCapabilities;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailabilityContext;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityNature;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindowRules;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityUseValidator;
import net.methanium.veiled.game.mechanics.status.StatusFlag;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;

public final class ActionInputEligibility {
    private ActionInputEligibility() {}

    public static InputEligibility evaluate(GameSession session, GamePlayer player, AbilityInstance ability,
            boolean editing, boolean locked) {
        return new InputEligibility(!session.paused() && ability.definition().actionWindow() != ActionWindow.NONE
            && (ability.hasUses() || editing)
            && (ability.nature() == AbilityNature.APPARENT || RoleCapabilities.teamAllows(player, ability))
            && session.selectedRoles().grantAvailable(ability)
            && !HarbingerCommitments.replacedNightAttack(session, player, ability)
            && AbilityUseValidator.lifePolicyAllows(player, ability.definition().ownerLifePolicy())
            && ActionWindowRules.allows(session, ability.definition().actionWindow()) && !locked
            && !session.statuses().hasFlag(player, StatusFlag.BLOCK_ACTIVE_ABILITIES)
            && ability.definition().availabilityRule().available(new AbilityAvailabilityContext(session, player, ability, null)));
    }
}
