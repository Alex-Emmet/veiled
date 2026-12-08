package net.methanium.veiled.game.mechanics.action.eligibility;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator;
import net.methanium.veiled.game.participant.player.GamePlayer;

public interface ActionCommitmentScope {
    ActionCommitmentScope NONE = new ActionCommitmentScope() {
        @Override public ActionCommitmentScope terminalCopy() { return this; }
        @Override public boolean suppress(GamePlayer actor, AbilityInstance ability) { return false; }
        @Override public PreparedRewrite prepareRewrite(AbilityIntent intent, AbilityInstance ability, int round, TargetSpec spec) {
            return null;
        }
    };

    ActionCommitmentScope terminalCopy();
    boolean suppress(GamePlayer actor, AbilityInstance ability);
    PreparedRewrite prepareRewrite(AbilityIntent intent, AbilityInstance ability, int selectedRound, TargetSpec selectionSpec);

    interface PreparedRewrite {
        AbilityTarget target();
        void finish(boolean successful, ResolutionAccumulator output);
    }
}
