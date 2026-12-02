package net.methanium.veiled.game.mechanics.ability.target;

import java.util.List;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.participant.player.GamePlayer;

public interface PlayerListAvailabilityRule extends TargetRule {
    ExactWork<Boolean> beginLegalTargetList(TargetValidationContext context, TargetSpec spec, List<GamePlayer> seats);
}
