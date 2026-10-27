package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.meeting.MeetingState;
import net.methanium.veiled.game.presentation.ActionPresentationRegistry;
import net.methanium.veiled.network.view.AbilityView;
import net.methanium.veiled.network.view.PlayerGameView;
import net.methanium.veiled.network.view.PublicActionKind;

final class PlayerDiagramMarkerResolver {
    private PlayerDiagramMarkerResolver() {}

    static List<DiagramMarker> resolvePublic(net.methanium.veiled.network.view.PublicMatchView view, UUID playerId) {
        var markers = new ArrayList<DiagramMarker>();
        if (playerId.equals(view.meeting().currentNominee()) && switch (view.meeting().state()) {
                case NOMINATION_PENDING, RETURNING_TO_SEATS, VOTING -> true;
                default -> false;
            }) markers.add(new DiagramMarker(DiagramMarkerType.NOMINATED, DiagramMarkerSource.PUBLIC_NOMINATION));
        for (var action : view.publicActions()) {
            if (action.kind() != PublicActionKind.PLAYER_ACTION || action.round() != view.round()
                    || ActionPresentationRegistry.byId(action.presentationId()).publicSentenceKey().isBlank()
                    || !action.target().players().contains(playerId)) continue;
            markers.add(new DiagramMarker(DiagramMarkerType.fromPresentationId(action.presentationId()), DiagramMarkerSource.PUBLIC_ACTION));
        }
        return normalize(markers);
    }

    static List<DiagramMarker> resolve(PlayerGameView view, DiagramPlayer occupant,
            DiagramInteractionSnapshot interaction, UUID hoveredPlayer) {
        UUID playerId = occupant.player().id();
        List<DiagramMarker> markers = new ArrayList<>();
        addNominationMarker(markers, view, playerId);
        addActiveInteractionMarker(markers, interaction, playerId);
        addPreviewMarker(markers, view, occupant, interaction, hoveredPlayer);
        addPublicActionMarkers(markers, view, playerId);
        addHistoricMarkers(markers, occupant.ownActions(), playerId);
        return normalize(markers);
    }

    private static void addNominationMarker(List<DiagramMarker> markers, PlayerGameView view, UUID playerId) {
        var meeting = view.meeting();
        boolean nominated = (meeting.state() == MeetingState.NOMINATION_PENDING
                || meeting.state() == MeetingState.RETURNING_TO_SEATS
                || meeting.state() == MeetingState.VOTING)
            && playerId.equals(meeting.currentNominee());
        if (nominated) markers.add(new DiagramMarker(DiagramMarkerType.NOMINATED,
            DiagramMarkerSource.PUBLIC_NOMINATION));
    }

    private static void addActiveInteractionMarker(List<DiagramMarker> markers,
            DiagramInteractionSnapshot interaction, UUID playerId) {
        if (interaction.active() && interaction.selected(playerId)) {
            var type = "cartographer".equals(interaction.presentationId())
                ? interaction.orderedPlayers().indexOf(playerId) == 0 ? DiagramMarkerType.CARTOGRAPHER_FIRST : DiagramMarkerType.CARTOGRAPHER_SECOND
                : DiagramMarkerType.fromPresentationId(interaction.presentationId());
            markers.add(new DiagramMarker(type,
                DiagramMarkerSource.ACTIVE_SELECTION));
        }
    }

    private static void addPreviewMarker(List<DiagramMarker> markers, PlayerGameView view, DiagramPlayer occupant,
            DiagramInteractionSnapshot interaction, UUID hoveredPlayer) {
        if (!interaction.active()) return;
        UUID playerId = occupant.player().id();
        if (!playerId.equals(hoveredPlayer)) return;
        var publicPlayer = view.players().stream().filter(player -> player.id().equals(playerId)).findFirst().orElse(null);
        if (publicPlayer == null || !ClientTargetEligibility.evaluate(view, interaction, publicPlayer).selectable()) return;
        markers.add(new DiagramMarker(DiagramMarkerType.fromPresentationId(interaction.presentationId()),
            DiagramMarkerSource.HOVER_PREVIEW));
    }

    private static void addPublicActionMarkers(List<DiagramMarker> markers, PlayerGameView view, UUID playerId) {
        for (var action : view.publicActions()) {
            if (action.kind() != PublicActionKind.PLAYER_ACTION || action.round() != view.round()) continue;
            if (!ActionPresentationRegistry.MOONCHILD_CHOICE.equals(action.presentationId())
                    && ActionPresentationRegistry.byId(action.presentationId()).publicSentenceKey().isBlank()) continue;
            if (!action.target().players().contains(playerId)) continue;
            markers.add(new DiagramMarker(DiagramMarkerType.fromPresentationId(action.presentationId()),
                DiagramMarkerSource.PUBLIC_ACTION));
        }
    }

    private static void addHistoricMarkers(List<DiagramMarker> markers, List<AbilityView> actions, UUID playerId) {
        for (AbilityView action : actions) {
            var target = action.selectedTarget();
            if (target != null && target.players().contains(playerId)) {
                var type = "cartographer".equals(action.presentationId())
                    ? target.players().indexOf(playerId) == 0 ? DiagramMarkerType.CARTOGRAPHER_FIRST : DiagramMarkerType.CARTOGRAPHER_SECOND
                    : DiagramMarkerType.fromPresentationId(action.presentationId());
                markers.add(new DiagramMarker(type,
                    DiagramMarkerSource.HISTORIC_ACTION));
            }
        }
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

    static DiagramMarker primary(List<DiagramMarker> markers) {
        return markers.isEmpty() ? null : markers.getFirst();
    }
}
