package net.methanium.veiled.game.mechanics.action.mutation;

import java.util.List;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.target.TargetValidationContext;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;

@FunctionalInterface
public interface ReplacementAdmissionRule {
    boolean permits(GameSession session, GamePlayer actor, AbilityDefinition replacement);

    default ExactWork<List<String>> beginGeneratedText(TargetValidationContext context) {
        return ExactWork.completed(List.of());
    }
}
