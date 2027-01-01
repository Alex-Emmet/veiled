package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry;

final class PlayerDiagramMarkerResolver {
    private PlayerDiagramMarkerResolver() {}

    static List<DiagramMarker> resolvePublic(net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView view, UUID playerId) {
        var markers = new ArrayList<DiagramMarker>();
        if (SeatAction.nominated(view.meeting(), playerId)) markers.add(new DiagramMarker(DiagramMarkerType.NOMINATED, DiagramMarkerSource.PUBLIC_NOMINATION));
        for (var marker : view.publicActionMarkers()) {
            if (ActionPresentationRegistry.byId(marker.presentationId()).publicSentenceKey().isBlank()
                    || !marker.players().contains(playerId)) continue;
            markers.add(new DiagramMarker(DiagramMarkerType.fromPresentationId(marker.presentationId()), DiagramMarkerSource.PUBLIC_ACTION));
        }
        return normalize(markers);
    }

    static List<DiagramMarker> normalize(List<DiagramMarker> markers) {
        EnumMap<DiagramMarkerType, DiagramMarker> bestByType = new EnumMap<>(DiagramMarkerType.class);
        for (DiagramMarker marker : markers) {
            bestByType.merge(marker.type(), marker, PlayerDiagramMarkerResolver::higherPriority);
        }
        return bestByType.values().stream()
            .sorted(Comparator
                .comparingInt((DiagramMarker marker) -> marker.source().priority())
                .thenComparingInt(marker -> marker.type().displayPriority()))
            .toList();
    }

    private static DiagramMarker higherPriority(DiagramMarker first, DiagramMarker second) {
        return first.source().priority() <= second.source().priority() ? first : second;
    }
}
