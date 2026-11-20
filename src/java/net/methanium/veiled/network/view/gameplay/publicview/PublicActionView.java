package net.methanium.veiled.network.view.gameplay.publicview;

import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;


import java.util.UUID;
import java.util.List;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.HashSet;
import net.methanium.veiled.game.history.action.PublicActionMarker;
import net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry;

public record PublicActionView(
    int round,
    long tick,
    UUID actorId,
    String presentationId,
    PublicActionKind kind,
    AbilityTargetData target
) {
    public static List<PublicActionMarker> currentMarkers(List<PublicActionView> actions, int round) {
        var targets = new LinkedHashMap<String, Set<UUID>>();
        for (var action : actions) {
            if (action.round() != round || action.kind() != PublicActionKind.PLAYER_ACTION || action.target().players().isEmpty()) continue;
            if (!action.presentationId().equals(ActionPresentationRegistry.MOONCHILD_CHOICE)
                    && ActionPresentationRegistry.byId(action.presentationId()).publicSentenceKey().isBlank()) continue;
            targets.computeIfAbsent(action.presentationId(), ignored -> new HashSet<>()).addAll(action.target().players());
        }
        return targets.entrySet().stream().map(marker -> new PublicActionMarker(marker.getKey(), marker.getValue())).toList();
    }
}
