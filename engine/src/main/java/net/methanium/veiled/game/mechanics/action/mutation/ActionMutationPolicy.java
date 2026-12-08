package net.methanium.veiled.game.mechanics.action.mutation;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;

public interface ActionMutationPolicy {
    ActionMutationPolicy NONE = new ActionMutationPolicy() {
        @Override public boolean participates(GameSession session, GamePlayer player) { return false; }
        @Override public int chanceDenominator(GameSession session) { return 1; }
        @Override public boolean allows(AbilityDefinition definition, boolean informationOnly) { return true; }
    };

    boolean participates(GameSession session, GamePlayer player);
    int chanceDenominator(GameSession session);
    boolean allows(AbilityDefinition definition, boolean informationOnly);
}
