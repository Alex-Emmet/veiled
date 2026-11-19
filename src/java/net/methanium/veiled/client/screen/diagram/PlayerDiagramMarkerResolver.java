package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.mechanics.meeting.MeetingState;
import net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry;
import net.methanium.veiled.network.view.gameplay.participant.AbilityView;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.view.gameplay.publicview.PublicActionKind;

final class PlayerDiagramMarkerResolver {
    private PlayerDiagramMarkerResolver() {}

    static List<DiagramMarker> resolvePublic(net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView view, UUID playerId) {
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
        addActiveInteractionMarker(markers, view, interaction, playerId);
        addPreviewMarker(markers, view, occupant, interaction, hoveredPlayer);
        addPublicActionMarkers(markers, view, playerId);
        addHistoricMarkers(markers, view, occupant.ownActions(), playerId, interaction);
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
            PlayerGameView view, DiagramInteractionSnapshot interaction, UUID playerId) {
        if (!interactionEditable(view, interaction)) return;
        if (interaction.active() && interaction.selected(playerId)) {
            var type = "cartographer".equals(interaction.presentationId())
                ? interaction.orderedPlayers().indexOf(playerId) == 0 ? DiagramMarkerType.CARTOGRAPHER_FIRST : DiagramMarkerType.CARTOGRAPHER_SECOND
                : DiagramMarkerType.fromPresentationId(interaction.presentationId());
            markers.add(new DiagramMarker(type,
                DiagramMarkerSource.ACTIVE_SELECTION, interaction.abilityId()));
        }
    }

    private static void addPreviewMarker(List<DiagramMarker> markers, PlayerGameView view, DiagramPlayer occupant,
            DiagramInteractionSnapshot interaction, UUID hoveredPlayer) {
        if (!interaction.active()) return;
        if (!interactionEditable(view, interaction)) return;
        UUID playerId = occupant.player().id();
        if (!playerId.equals(hoveredPlayer)) return;
        var publicPlayer = view.players().stream().filter(player -> player.id().equals(playerId)).findFirst().orElse(null);
        if (publicPlayer == null || !ClientTargetEligibility.evaluate(view, interaction, publicPlayer).selectable()) return;
        markers.add(new DiagramMarker(DiagramMarkerType.fromPresentationId(interaction.presentationId()),
            DiagramMarkerSource.HOVER_PREVIEW, interaction.abilityId()));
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

    private static boolean interactionEditable(PlayerGameView view, DiagramInteractionSnapshot interaction) {
        if (interaction.nomination() || view.prompts().stream()
                .anyMatch(prompt -> java.util.Objects.equals(prompt.abilityId(), interaction.abilityId()) && prompt.canAnswer())) return true;
        return view.abilities().stream().noneMatch(action -> action.id().equals(interaction.abilityId())
            && (action.selectionLocked() || !action.availableNow()));
    }

    private static void addHistoricMarkers(List<DiagramMarker> markers, PlayerGameView view, List<AbilityView> actions,
            UUID playerId, DiagramInteractionSnapshot interaction) {
        for (AbilityView action : actions) {
            if (interaction.active() && action.id().equals(interaction.abilityId()) && interactionEditable(view, interaction)) continue;
            var target = action.selectedTarget();
            if (target != null && (target.players().contains(playerId)
                    || target.guesses().stream().anyMatch(guess -> guess.player().equals(playerId)))) {
                var type = "cartographer".equals(action.presentationId())
                    ? target.players().indexOf(playerId) == 0 ? DiagramMarkerType.CARTOGRAPHER_FIRST : DiagramMarkerType.CARTOGRAPHER_SECOND
                    : DiagramMarkerType.fromPresentationId(action.presentationId());
                markers.add(new DiagramMarker(type,
                    DiagramBadge.editable(view, action) ? DiagramMarkerSource.ACTIVE_SELECTION : DiagramMarkerSource.HISTORIC_ACTION,
                    action.id()));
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
