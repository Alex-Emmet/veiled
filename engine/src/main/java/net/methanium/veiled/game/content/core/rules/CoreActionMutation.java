package net.methanium.veiled.game.content.core.rules;

import net.methanium.veiled.config.role.CoreRoleRuleSettings;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.action.mutation.ActionMutationPolicy;
import net.methanium.veiled.game.mechanics.status.StatusFlag;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;

public final class CoreActionMutation implements ActionMutationPolicy {
    @Override
    public boolean participates(GameSession session, GamePlayer player) {
        return player.role().definition().id().equals("potential_man_burdener")
            && !session.statuses().hasFlag(player, StatusFlag.DUD_ABILITIES);
    }

    @Override
    public int chanceDenominator(GameSession session) {
        return session.matchParameters().roleRules().get(CoreRoleRuleSettings.POTENTIAL_MUTATION_DENOMINATOR);
    }

    @Override
    public boolean allows(AbilityDefinition definition, boolean informationOnly) {
        String id = definition.id();
        if (id.equals("spy_grimoire") || id.equals("heretic_name_role")) return false;
        return !informationOnly || !id.equals("potential_man_info") && !id.equals("provocateur_received_information");
    }
}
