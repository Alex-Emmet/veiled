package net.methanium.veiled.client.screen;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.action.NightDecisionState;
import net.methanium.veiled.network.view.*;

final class LunaticDiagramProjection {
    private LunaticDiagramProjection() {}
    static List<LunaticDecisionView> choicesForTarget(PlayerGameView view, UUID target) {
        if (view.phase() != MatchPhase.NIGHT_SELECTION && view.phase() != MatchPhase.NIGHT_RESOLUTION) return List.of();
        return view.observedLunaticDecisions().stream().filter(choice -> choice.round() == view.round()
            && choice.state() == NightDecisionState.SELECTED && choice.killBadgeTargets().contains(target)).toList();
    }
}
