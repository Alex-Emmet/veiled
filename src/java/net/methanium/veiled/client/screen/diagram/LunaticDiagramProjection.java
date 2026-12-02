package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.game.session.state.*;

import java.util.List;
import java.util.LinkedHashMap;
import java.util.UUID;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;

final class LunaticDiagramProjection {
    private LunaticDiagramProjection() {}
    static List<KnowledgeView> instigatorBeliefsForTarget(PlayerGameView view, UUID target) {
        var latest = new LinkedHashMap<UUID, KnowledgeView>();
        for (var entry : view.knowledge()) {
            if (entry.source().equals("lunatic_succession")) latest.put(entry.subject().players().getFirst(), entry);
        }
        return latest.values().stream().filter(entry -> target.equals(entry.value().player())).toList();
    }

    static List<LunaticDecisionView> choicesForTarget(PlayerGameView view, UUID target) {
        if (view.phase() != MatchPhase.NIGHT_SELECTION && view.phase() != MatchPhase.NIGHT_RESOLUTION) return List.of();
        return view.roleState().observedLunaticDecisions().stream().filter(choice -> choice.round() == view.round()
            && choice.state() == NightDecisionState.SELECTED && choice.killBadgeTargets().contains(target)).toList();
    }
}
